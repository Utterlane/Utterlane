package io.github.lrq3000.utterlane.service.assistant

import android.Manifest
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.IOException

private const val EVALUATE = 1
private const val TEXT = "text"
private const val RESULT = "result"
private const val MODEL_ASSET = "assistant/needle3.cact"

/** Only this isolated Android UID loads the third-party native library. It has no app permissions. */
class AssistantModelService : Service() {
    private val worker = HandlerThread("AssistantModel")
    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        worker.start()
        messenger = Messenger(Handler(worker.looper) { request ->
            if (request.what != EVALUATE) return@Handler false
            val answer = request.data.getString(TEXT)?.let(::evaluate)
            val reply = Message.obtain(null, EVALUATE).apply {
                data = Bundle().apply { putString(RESULT, answer) }
            }
            try { request.replyTo?.send(reply) } catch (_: android.os.RemoteException) { /* Caller stopped. */ }
            true
        })
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        worker.quitSafely()
        super.onDestroy()
    }

    private fun evaluate(text: String): String? {
        // Fail closed if the service is ever hosted under the main app UID.
        if (checkSelfPermission(Manifest.permission.INTERNET) != PackageManager.PERMISSION_DENIED) return null
        val utf8 = text.toByteArray(Charsets.UTF_8)
        if (utf8.isEmpty() || utf8.size > AssistantDial.TRANSCRIPT_LIMIT || '\u0000' in text) return null
        return try {
            System.loadLibrary("utterlane_assistant")
            assets.openFd(MODEL_ASSET).use { model ->
                complete(model.parcelFileDescriptor.fd, model.startOffset, model.length, utf8,
                    AssistantDial.TOOLS.toByteArray(Charsets.UTF_8))?.toString(Charsets.UTF_8)
            }
        } catch (_: LinkageError) {
            null
        } catch (_: IOException) {
            null
        }
    }

    private external fun complete(fd: Int, offset: Long, length: Long, text: ByteArray, tools: ByteArray): ByteArray?
}

internal object AssistantModel {
    fun isPackaged(context: Context): Boolean =
        try { context.assets.openFd(MODEL_ASSET).use { it.length > 0 } } catch (_: IOException) { false }

    /** One bound request and response; cancel or disconnect never retries a live command. */
    suspend fun evaluate(context: Context, text: String): String? = withTimeout(20_000L) {
        val remote = CompletableDeferred<Messenger?>()
        val result = CompletableDeferred<String?>()
        val incoming = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what != EVALUATE) return@Handler false
            result.complete(message.data.getString(RESULT))
            true
        })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) { remote.complete(Messenger(binder)) }
            override fun onServiceDisconnected(name: ComponentName) { unavailable() }
            override fun onBindingDied(name: ComponentName) { unavailable() }
            override fun onNullBinding(name: ComponentName) { unavailable() }
            private fun unavailable() {
                remote.complete(null)
                result.complete(null)
            }
        }
        val intent = Intent(context, AssistantModelService::class.java)
        if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
            context.unbindService(connection)
            return@withTimeout null
        }
        try {
            val service = remote.await() ?: return@withTimeout null
            service.send(Message.obtain(null, EVALUATE).apply {
                data = Bundle().apply { putString(TEXT, text) }
                replyTo = incoming
            })
            result.await()
        } catch (_: android.os.RemoteException) {
            null
        } finally {
            context.unbindService(connection)
        }
    }
}

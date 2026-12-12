package io.github.lrq3000.utterlane

import android.app.UiAutomation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lrq3000.utterlane.asr.MicrophoneSession
import io.github.lrq3000.utterlane.asr.MicrophoneSessionFactory
import io.github.lrq3000.utterlane.asr.ModelCatalog
import io.github.lrq3000.utterlane.service.FloatingMicService
import io.github.lrq3000.utterlane.service.TextInjectionService
import io.github.lrq3000.utterlane.service.assistant.AssistantContactStore
import io.github.lrq3000.utterlane.service.assistant.AssistantDial
import io.github.lrq3000.utterlane.settings.SettingsActivity
import io.github.lrq3000.utterlane.transcribe.AudioDecoder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs only on the prepared offline .assistantpoc guest. The fixture replaces PCM capture, not recognition or inference. */
@RunWith(AndroidJUnit4::class)
class AssistantSpeechAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as UtterlaneApp
    private val automation get() = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val digits = "12025550101"
    private val clipboardMarker = "utterlane-qa-clipboard-unchanged"

    @Test fun syntheticSpeechOpensDialerWithoutLeakingAndTranscribeStillTypes() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("offlineAssistantSpeech") == "true")
        check(app.packageName.endsWith(".assistantpoc"))
        for ((key, expected) in mapOf("airplane_mode_on" to 1, "wifi_on" to 0, "mobile_data" to 0))
            assertEquals(key, expected, Settings.Global.getInt(app.contentResolver, key))
        val settings = app.settingsRepository
        val originalFactory = app.microphoneSessions
        val store = AssistantContactStore(app)
        val before = app.transcriptHistory.list().map { it.id }.toSet()
        val queueBefore = app.transcriptionQueue.rows.value.map { it.id }.toSet()
        val call = audio("call")
        val dictation = audio("transcribe")
        var source = OnboardingRecognitionAndroidTest.FixtureCapture(call)
        val screen = instrumentation.startActivitySync(Intent(app, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            app.recognizerManager.selectModel(ModelCatalog.ULTRA_Q8)
            assertTrue("The staged, pinned offline speech model failed validation", app.modelManager.ensureVerified())
            settings.setDiarizationEnabled(false)
            settings.setButtonPosition(80, 320)
            settings.setServiceEnabled(true)
            store.save(checkNotNull(AssistantDial.contact("my wife", "+$digits")))
            app.microphoneSessions = MicrophoneSessionFactory { source }
            instrumentation.runOnMainSync {
                app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("QA", clipboardMarker))
                screen.startForegroundService(Intent(app, FloatingMicService::class.java))
            }
            await("normal accessibility service") { TextInjectionService.instance != null }
            screen.startActivity(Intent().setComponent(ComponentName(instrumentation.context.packageName, QAEditorActivity::class.java.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            await("empty focused synthetic editor") { node { it.contentDescription == "QA first editor" && it.isFocused } != null }
            select("Assistant", "assistant-fan")
            assertNull("Mode selection must not start recording", center { it.id == R.id.recording_done })
            assertFalse(MicrophoneSession.isBusy())

            tap(mic())
            assertTrue("No synthetic PCM reached Assistant capture", source.sent.await(20, TimeUnit.SECONDS))
            tap(await("Assistant Done button") { center { it.id == R.id.recording_done } })
            await("populated dialer", 140_000) {
                node {
                    it.packageName?.toString()?.contains("dialer") == true && it.isVisibleToUser &&
                        it.text?.filter(Char::isDigit)?.toString() == digits
                }
            }
            screenshot("assistant-populated-dialer")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("editor after returning from dialer") { node { it.contentDescription == "QA first editor" && it.isFocused } }
            assertEditorAndClipboardUntouched()

            source = OnboardingRecognitionAndroidTest.FixtureCapture(call)
            tap(mic())
            assertTrue(source.sent.await(20, TimeUnit.SECONDS))
            tap(await("Cancel in recording panel") { center { it is android.widget.Button && it.text == app.getString(R.string.overlay_cancel) } })
            await("cancelled capture released") { true.takeIf { !MicrophoneSession.isBusy() && center { it.id == R.id.recording_done } == null } }
            assertNull(node { it.packageName?.toString()?.contains("dialer") == true && it.isVisibleToUser })
            assertEditorAndClipboardUntouched()
            assertEquals(before, app.transcriptHistory.list().map { it.id }.toSet())
            assertEquals(queueBefore, app.transcriptionQueue.rows.value.map { it.id }.toSet())

            source = OnboardingRecognitionAndroidTest.FixtureCapture(dictation)
            select("Transcribe", null)
            assertFalse(MicrophoneSession.isBusy())
            tap(mic())
            assertTrue(source.sent.await(20, TimeUnit.SECONDS))
            tap(await("Transcribe Done button") { center { it.id == R.id.recording_done } })
            await("real ASR text inserted into synthetic editor", 140_000) {
                node { it.contentDescription == "QA first editor" && it.text?.contains("bicycle", ignoreCase = true) == true }
            }
            screenshot("assistant-switch-back-transcribed")
        } finally {
            source.stop()
            app.stopService(Intent(app, FloatingMicService::class.java))
            instrumentation.runOnMainSync { screen.finish() }
            app.microphoneSessions = originalFactory
        }
    }

    private suspend fun audio(name: String): ShortArray {
        val file = File(app.cacheDir, "assistant-$name-fixture.wav")
        val chunks = mutableListOf<ShortArray>()
        AudioDecoder(app).decode(Uri.fromFile(file), { chunks.add(it) })
        val pcm = ShortArray(chunks.sumOf { it.size })
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(pcm, offset)
            offset += chunk.size
        }
        return pcm
    }

    private fun assertEditorAndClipboardUntouched() {
        val first = checkNotNull(node { it.contentDescription == "QA first editor" })
        assertTrue("Assistant wrote into the primary editor: ${first.text}", first.isShowingHintText)
        val second = checkNotNull(node { it.contentDescription == "QA second editor" })
        assertTrue(second.isShowingHintText)
        assertTrue(second.performAction(AccessibilityNodeInfo.ACTION_FOCUS))
        assertTrue(second.performAction(AccessibilityNodeInfo.ACTION_PASTE))
        val pasted = await("clipboard sentinel pasted into the synthetic second editor") {
            node { it.contentDescription == "QA second editor" && it.text?.toString() == clipboardMarker }
        }
        assertTrue(pasted.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        }))
        assertTrue(first.performAction(AccessibilityNodeInfo.ACTION_FOCUS))
    }

    private fun select(mode: String, evidence: String?) {
        val origin = mic()
        val time = SystemClock.uptimeMillis()
        touch(time, MotionEvent.ACTION_DOWN, origin)
        try {
            val option = await("$mode circle") { center { it.contentDescription == mode } }
            // Let the already observed fan finish its 150 ms translation before the deliberate selection.
            SystemClock.sleep(175)
            val target = center { it.contentDescription == mode } ?: option
            touch(time, MotionEvent.ACTION_MOVE, target)
            evidence?.let(::screenshot)
            touch(time, MotionEvent.ACTION_UP, target)
        } finally {
            if (center { it.contentDescription == mode } != null) touch(time, MotionEvent.ACTION_CANCEL, origin)
        }
        await("fan closed after releasing") { true.takeIf { center { it.contentDescription == mode } == null } }
    }

    private fun mic() = await("floating microphone") { center { it.id == R.id.floating_mic_button } }

    private fun center(predicate: (View) -> Boolean): Pair<Float, Float>? {
        var point: Pair<Float, Float>? = null
        instrumentation.runOnMainSync {
            fun locate(view: View): View? {
                if (!view.isShown) return null
                if (predicate(view) && view.width > 0) return view
                if (view is ViewGroup) for (index in 0 until view.childCount) locate(view.getChildAt(index))?.let { return it }
                return null
            }
            val view = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull(::locate)
            if (view != null) {
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                point = (location[0] + view.width / 2f) to (location[1] + view.height / 2f)
            }
        }
        return point
    }

    private fun node(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val queue = ArrayDeque(automation.windows.mapNotNull { it.root })
        while (queue.isNotEmpty()) {
            val item = queue.removeFirst()
            if (predicate(item)) return item
            for (index in 0 until item.childCount) item.getChild(index)?.let(queue::addLast)
        }
        return null
    }

    private fun tap(point: Pair<Float, Float>) {
        val time = SystemClock.uptimeMillis()
        touch(time, MotionEvent.ACTION_DOWN, point)
        touch(time, MotionEvent.ACTION_UP, point)
    }

    private fun touch(time: Long, action: Int, point: Pair<Float, Float>) {
        val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, point.first, point.second, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
    }

    private fun screenshot(name: String) {
        val image = checkNotNull(automation.takeScreenshot())
        val directory = File(app.getExternalFilesDir(null), "assistant-qa").apply { mkdirs() }
        try { File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        finally { image.recycle() }
    }

    private fun <T> await(label: String, timeout: Long = 15_000, probe: () -> T?): T {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            val result = probe()
            if (result != null && result != false) return result
            SystemClock.sleep(100)
        }
        screenshot("assistant-failure")
        throw AssertionError("Timed out waiting for $label")
    }
}

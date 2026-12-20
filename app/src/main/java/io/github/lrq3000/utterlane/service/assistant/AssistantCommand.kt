package io.github.lrq3000.utterlane.service.assistant

import android.content.ActivityNotFoundException
import android.content.Context
import io.github.lrq3000.utterlane.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Returns a user-facing resource ID on failure. This route never delivers the underlying text. */
internal suspend fun runAssistantCommand(
    context: Context,
    transcript: String,
    stillLive: () -> Boolean
): Int? {
    if (!withContext(Dispatchers.IO) { AssistantModel.isPackaged(context) }) return R.string.assistant_model_missing
    val contact = withContext(Dispatchers.IO) { AssistantContactStore(context).read() } ?: return R.string.assistant_alias_missing
    val response = try { AssistantModel.evaluate(context, transcript) }
    catch (_: TimeoutCancellationException) { return R.string.assistant_runtime_failed }
    catch (_: SecurityException) { return R.string.assistant_runtime_failed }
    if (response == null) return R.string.assistant_runtime_failed
    val intent = AssistantDial.proposal(transcript, response, contact) ?: return R.string.assistant_unsupported
    // The local config can be changed while the model runs. Never dial the old number after removal or replacement.
    if (withContext(Dispatchers.IO) { AssistantContactStore(context).read() } != contact) return R.string.assistant_alias_changed
    currentCoroutineContext().ensureActive()
    if (!stillLive()) return R.string.stream_cancelled
    return try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        R.string.assistant_dialer_missing
    } catch (_: SecurityException) {
        R.string.assistant_dialer_missing
    }
}

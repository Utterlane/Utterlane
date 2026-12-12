package io.github.lrq3000.utterlane.asr

import io.github.lrq3000.utterlane.settings.RuntimeOptions
import kotlinx.coroutines.Deferred

/** The session's option-selection and inference-queue boundary, without Android dependencies. */
internal class RecognitionSessionPreparation(
    private val queue: RecognitionCallQueue,
    private val readOptions: suspend () -> RuntimeOptions
) {
    suspend fun <T : Any> prepare(
        provided: RuntimeOptions?, capture: CaptureAdmission.Lease? = null,
        waitForLease: suspend () -> Deferred<Unit>? = { null },
        block: suspend RecognitionCallQueue.Turn.(RuntimeOptions) -> T
    ): T {
        // Select exactly once before the inference wait. An entry point's snapshot is
        // authoritative even if preferences changed before this call or while queued.
        // The manager's outer operation reservation covers this read and the whole wait.
        val snapshot = (provided ?: readOptions()).requireValid()
        while (true) {
            var draining: Deferred<Unit>? = null
            val prepared = queue.withTurn(capture) {
                draining = waitForLease()
                if (draining == null) block(snapshot) else null
            }
            if (prepared != null) return prepared
            // The incompatible session still needs inference turns to reach EOF and release its model.
            checkNotNull(draining).await()
        }
    }
}

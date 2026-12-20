package io.github.lrq3000.utterlane.service

import android.content.Context
import android.util.Log
import io.github.lrq3000.utterlane.R
import io.github.lrq3000.utterlane.UtterlaneApp
import io.github.lrq3000.utterlane.asr.CapturePhase
import io.github.lrq3000.utterlane.asr.MicrophoneSession
import io.github.lrq3000.utterlane.asr.SessionFailure
import io.github.lrq3000.utterlane.asr.TranscriptCompletion
import io.github.lrq3000.utterlane.asr.TranscriptStore
import io.github.lrq3000.utterlane.history.RecordingRecovery
import io.github.lrq3000.utterlane.service.assistant.AssistantDial
import io.github.lrq3000.utterlane.service.assistant.runAssistantCommand
import io.github.lrq3000.utterlane.settings.openSettingsFromDictation
import io.github.lrq3000.utterlane.settings.speakerSettingsAction
import io.github.lrq3000.utterlane.ui.RecordingOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Floating and accessibility microphones are two triggers for the same editor and overlay adapter. */
internal class StreamingDictationOverlay(
    private val context: Context,
    private val scope: CoroutineScope,
    private val target: StreamingTextTarget?,
    private val recordingChanged: (Boolean) -> Unit,
    private val warning: (String) -> Unit,
    private val released: () -> Unit,
    private val finalized: (Boolean) -> Unit = {}
) {
    private var hosting = true
    private var commandRequested = false
    private var commandDiscarded = false
    private var commandJob: Job? = null
    private val commandGeneration = if (target == null) UtterlaneApp.instance.workQuit.generation else null
    private val overlay: RecordingOverlay = RecordingOverlay(context, ::confirmSettings).apply {
        onDoneClick = ::stop
        onCancelClick = { if (!session.ownsNavigation) cancel() }
    }
    private val session: DictationSession = DictationSession(context,
        onText = { delta, store -> if (target != null) { target.accept(store); if (hosting) overlay.setStatus(delta) } },
        onComplete = { capture, store, error ->
            if (target == null) finishAssistant(capture, store, error)
            else {
                val hasHost = hosting
                val speakerSettings = if (hasHost) capture.speakerControl.speakerSettingsAction(context) else null
                if (hasHost) {
                    detach()
                    finalized(error == null && capture.audioFinalized)
                    error?.let { warning(it.message) }
                }
                target.finishDictation(context, capture, store, error, speakerSettings,
                    retireAfterPrivateRecovery = true, showAudioRecovery = hasHost)
            }
        },
        onCaptureEnded = { if (hosting) recordingChanged(false) },
        onWarning = { if (hosting) warning(it) },
        onClosed = { backgrounded ->
            if (!backgrounded) target?.sessionClosed()
            if (commandJob?.isActive != true) detach()
        },
        privateCommand = target == null)

    fun start() {
        overlay.show(privateCommand = target == null)
        overlay.bind(scope, session.metrics.state, session.speakers.takeIf { target != null })
        recordingChanged(true)
        session.start()
    }

    fun stop() {
        if (!hosting || session.metrics.state.value.phase !in listOf(CapturePhase.LOADING, CapturePhase.CAPTURING)) return
        commandRequested = target == null
        recordingChanged(false)
        session.stop()
    }

    fun stopInBackground(queued: () -> Unit) {
        if (!hosting) return
        recordingChanged(false)
        commandRequested = false
        commandJob?.let {
            // Release the visible owner immediately. The cancelled job still owns its private scratch and audio checkpoint.
            detach()
            it.cancel()
            return
        }
        session.stopInBackground {
            // Publication owns the full transcript, including any prefix previously streamed to the editor.
            target?.close()
            overlay.hide()
            queued()
        }
    }

    fun cancel(discard: Boolean = true) {
        if (!hosting) return
        commandRequested = false
        commandDiscarded = discard
        commandJob?.cancel()
        detach()
        target?.close()
        if (commandJob == null) session.cancel(discard)
    }

    private fun confirmSettings(phase: CapturePhase) {
        session.confirmSettings(phase) {
            commandRequested = false
            target?.close()
            if (hosting) {
                detach()
                openSettingsFromDictation(context)
            }
        }
    }

    private fun finishAssistant(capture: MicrophoneSession, store: TranscriptStore?, error: SessionFailure?) {
        // Only Done on this still-visible take creates an action. Cancel, overlay dismissal and generic recovery retain audio only.
        val mayAct = commandRequested && hosting && error == null && capture.audioFinalized &&
            store != null && store.source.completion == TranscriptCompletion.COMPLETE && !store.source.discarded
        commandRequested = false
        if (mayAct) overlay.setStatus(context.getString(R.string.assistant_processing))
        commandJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var failure = error?.message ?: context.getString(R.string.stream_cancelled)
            var delivered = false
            try {
                if (mayAct) {
                    val transcript = withContext(Dispatchers.IO) { store?.readForTransfer(AssistantDial.TRANSCRIPT_LIMIT) }
                    val result = if (transcript.isNullOrBlank()) R.string.assistant_unsupported
                    else runAssistantCommand(context, transcript) {
                        val quit = UtterlaneApp.instance.workQuit
                        hosting && !quit.inProgress.value && quit.generation == commandGeneration
                    }
                    delivered = result == null
                    failure = result?.let(context::getString).orEmpty()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = context.getString(R.string.assistant_runtime_failed)
            } finally {
                try {
                    // Keep the Main continuation alive too: returning straight from IO to a cancelled job can skip the notification.
                    withContext(NonCancellable) {
                        val audio = capture.audioId
                        val keepAudio = !delivered && !commandDiscarded && error?.kind != SessionFailure.Kind.NO_SPEECH
                        val recovery = withContext(Dispatchers.IO) {
                            // Private command scratch is never clipboard, archive, or transcript recovery material.
                            try { store?.dispose() }
                            catch (_: Exception) { Log.w("Assistant", "Could not retire private command scratch") }
                            try {
                                if (audio == null) false
                                else if (keepAudio && capture.audioFinalized) {
                                    val recordings = UtterlaneApp.instance.recordingHistory
                                    recordings.recordFailure(audio, failure, "ASSISTANT")
                                    recordings.get(audio).needsRecovery
                                } else {
                                    if (!keepAudio) UtterlaneApp.instance.recordingHistory.dismiss(audio)
                                    false
                                }
                            } catch (_: Exception) {
                                Log.w("Assistant", "Could not update audio recovery")
                                false
                            }
                        }
                        if (recovery) RecordingRecovery.show(context, audio)
                        if (hosting && !delivered && !commandDiscarded && failure.isNotBlank())
                            warning(if (recovery) "$failure\n${context.getString(R.string.recording_recovery_saved)}" else failure)
                    }
                } finally {
                    detach()
                }
            }
        }
    }

    private fun detach() {
        if (!hosting) return
        hosting = false
        overlay.hide()
        recordingChanged(false)
        released()
    }
}

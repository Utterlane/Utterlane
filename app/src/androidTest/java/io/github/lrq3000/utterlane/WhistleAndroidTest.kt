package io.github.lrq3000.utterlane

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lrq3000.utterlane.asr.ModelCatalog
import io.github.lrq3000.utterlane.asr.SpeakerWarning
import io.github.lrq3000.utterlane.asr.TranscriptCompletion
import io.github.lrq3000.utterlane.history.HistoryRetention
import io.github.lrq3000.utterlane.transcribe.AudioDecoder
import io.github.lrq3000.utterlane.transcribe.DialogInput
import io.github.lrq3000.utterlane.transcribe.FileTranscriptionOptions
import io.github.lrq3000.utterlane.transcribe.TranscriptionDialogModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class WhistleAndroidTest {
    @Test fun savedWhistleJobRecoversThenTranscribesOfflineWithoutChangingTheGlobalModel(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as UtterlaneApp
        app.modelManager.initializeSelection()
        val previous = app.modelManager.selected.value
        val previousCount = app.settingsRepository.speakerCount.first()
        val fixture = File(context.filesDir, "whistle-qa/multilingual.wav")
        val whistle = ModelCatalog.WHISTLE
        assertTrue("The QA fixture must be staged inside the isolated app", fixture.isFile)
        assertTrue("The QA model must match the pinned artifact", app.modelManager.verifyInstalled(whistle))
        val weights = File(app.modelManager.directory(whistle), whistle.primaryFile)
        val withheld = File(weights.parentFile, "whistle-qa-withheld.cact")
        val recording = app.recordingHistory.begin(HistoryRetention.NONE, keepUntilDismissed = true)
        AudioDecoder(context).decode(fixture.path, { recording.append(it) })
        recording.finish(false)
        val audio = app.recordingHistory.get(recording.entry.id)
        assertTrue(audio.samples > 30 * 16000)
        val originalBytes = audio.part(0).readBytes()
        val viewModels = ViewModelStore()
        app.recognizerManager.selectModel(ModelCatalog.DEFAULT)
        try {
            app.settingsRepository.setSpeakerCount(0)
            check(!withheld.exists() && weights.renameTo(withheld))
            lateinit var dialog: TranscriptionDialogModel
            instrumentation.runOnMainSync {
                dialog = TranscriptionDialogModel(app, DialogInput(audioId = audio.id, modelId = whistle.id,
                    fileOptions = FileTranscriptionOptions(speakerLabels = true)))
                viewModels.put("whistle-test", dialog)
            }
            withTimeout(10000) { dialog.awaitOperation() }
            instrumentation.runOnMainSync { dialog.retry() }
            withTimeout(10000) { dialog.awaitOperation() }
            assertEquals("MODEL", app.recordingHistory.get(audio.id).failureKind)
            assertTrue(app.recordingHistory.get(audio.id).needsRecovery)
            assertArrayEquals(originalBytes, audio.part(0).readBytes())
            assertEquals(TranscriptCompletion.UNKNOWN, dialog.state.value.completion)
            assertEquals(ModelCatalog.DEFAULT.id, app.settingsRepository.selectedModelId.first())

            check(withheld.renameTo(weights))
            instrumentation.runOnMainSync { dialog.retry() }
            withTimeout(180000) { dialog.awaitOperation() }
            val result = dialog.state.value
            assertEquals(result.message, TranscriptCompletion.COMPLETE, result.completion)
            assertEquals(audio.samples, dialog.metrics.state.value.processedSamples)
            assertEquals(whistle.id, result.store?.source?.modelId)
            val transcript = result.store?.readForTransfer().orEmpty()
            assertTrue(transcript, transcript.contains("Alice", ignoreCase = true))
            assertTrue(transcript, transcript.contains("bicycle", ignoreCase = true))
            assertTrue(transcript, transcript.contains("café", ignoreCase = true))
            assertTrue(transcript, Regex("""next to the window[.!]?\s*$""", RegexOption.IGNORE_CASE).containsMatchIn(transcript))
            assertEquals(SpeakerWarning.UNSUPPORTED_MODEL, result.speakerWarning)
            assertFalse(dialog.metadata.speakerLabels)
            assertEquals(ModelCatalog.DEFAULT.id, app.settingsRepository.selectedModelId.first())
            assertEquals(ModelCatalog.DEFAULT, app.modelManager.selected.value)
            assertFalse(app.recognizerManager.isReady.value)
            assertArrayEquals(originalBytes, audio.part(0).readBytes())
            android.util.Log.i("WhistleAndroidTest", "Recovered identical audio and completed ${audio.samples} samples; transcript: $transcript")
        } finally {
            instrumentation.runOnMainSync { viewModels.clear() }
            if (withheld.exists()) check(withheld.renameTo(weights))
            app.recognizerManager.selectModel(previous)
            app.settingsRepository.setSpeakerCount(previousCount)
            app.transcriptHistory.forAudio(audio.id).forEach { app.transcriptHistory.delete(it.id) }
            app.recordingHistory.delete(audio.id)
        }
    }
}

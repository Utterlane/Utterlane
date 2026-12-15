package io.github.lrq3000.utterlane.transcribe

import android.os.Looper
import androidx.lifecycle.ViewModelStore
import io.github.lrq3000.utterlane.UtterlaneApp
import io.github.lrq3000.utterlane.asr.*
import io.github.lrq3000.utterlane.history.HistoryRetention
import io.github.lrq3000.utterlane.settings.MemoryStore
import io.github.lrq3000.utterlane.settings.RuntimeOptions
import io.github.lrq3000.utterlane.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(application = UtterlaneApp::class, sdk = [36])
class WhistleQueueRegressionTest {
    private val app = RuntimeEnvironment.getApplication() as UtterlaneApp
    private val queue get() = app.transcriptionQueue
    private val selected = ModelCatalog.PARAKEET_V3
    private val whistle = ModelCatalog.WHISTLE
    private val live = CaptureAdmission.Lease(reset = {})
    private val viewModels = ViewModelStore()
    private val loaded = AtomicReference<String?>()
    private val whistleCalls = AtomicInteger()
    private val whistleSamples = AtomicInteger()
    private val releaseDecode = CountDownLatch(1)
    private val liveLoadStarted = CountDownLatch(1)
    private val releaseLiveLoad = CountDownLatch(1)
    private var gateDecode = 0
    private var gateLiveLoad = false
    private var whistleInstalled = true
    private var onWhistleSessionEnd: () -> Unit = {}
    private lateinit var recognizer: RecognizerManager
    private var liveSession: Deferred<TranscriptionSession>? = null

    @Before fun setup(): Unit = runBlocking {
        val settings = SettingsRepository(MemoryStore())
        settings.setDictionaryEnabled(false)
        val models = ModelManager(app, settings = settings)
        models.select(selected)
        installAppField("settingsRepository", settings)
        installAppField("modelManager", models)
        // Use the real selection, queue and session arbiter with an in-memory preference store and synthetic native replies.
        val artifacts = mockk<ModelManager>()
        every { artifacts.selected } returns app.modelManager.selected
        coEvery { artifacts.initializeSelection() } coAnswers { app.modelManager.initializeSelection() }
        coEvery { artifacts.ensureVerified() } answers { app.modelManager.selected.value != whistle || whistleInstalled }
        coEvery { artifacts.verifyInstalled(whistle) } answers { whistleInstalled }
        every { artifacts.directory(any()) } answers { app.modelManager.directory(firstArg()) }
        recognizer = RecognizerManager(app, artifacts, backendFactory = { model, _ ->
            check(loaded.compareAndSet(null, model.id)) { "Incompatible native models overlap" }
            object : RecognitionBackend {
                override fun prepare() {
                    if (model == selected && gateLiveLoad) {
                        liveLoadStarted.countDown()
                        check(releaseLiveLoad.await(15, TimeUnit.SECONDS))
                    }
                }

                override fun transcribeWindow(samples: ShortArray): WindowResult {
                    if (model != whistle) return WindowResult(emptyArray(), floatArrayOf(), "live text")
                    val call = whistleCalls.incrementAndGet()
                    if (call == gateDecode) check(releaseDecode.await(15, TimeUnit.SECONDS))
                    whistleSamples.addAndGet(samples.size)
                    return WindowResult(emptyArray(), floatArrayOf(), "segment$call")
                }

                override fun endSession(sessionId: Long) {
                    if (model == whistle) onWhistleSessionEnd()
                }

                override fun close() { loaded.compareAndSet(model.id, null) }
            }
        })
        installAppField("recognizerManager", recognizer)
    }

    @After fun teardown() {
        releaseDecode.countDown()
        releaseLiveLoad.countDown()
        closeLive()
        viewModels.clear()
        app.applicationScope.cancel()
        if (::recognizer.isInitialized) recognizer.forceUnload()
    }

    @Test fun liveTakesTheModelBeforeFileEofAndTheCheckpointResumes() {
        gateDecode = 2
        val file = enqueue(seconds = 44, model = whistle.id)
        startQueue()
        await("Whistle did not reach its second window") { whistleCalls.get() == 2 }
        val prefix = queue.target(file.id).readText()
        assertTrue(prefix.contains("segment1"))

        startLive()
        releaseDecode.countDown()
        val session = awaitLive()
        await("The yielded file was not published back to the queue") { record(file.id).stage != QueueStage.PROCESSING }
        val checkpoint = record(file.id)
        assertEquals("Live must get its model before the saved file finishes", QueueStage.WAITING, checkpoint.stage)
        assertTrue(checkpoint.checkpointed)
        assertTrue(checkpoint.resumeSamples in 1 until 44L * 16000)
        assertEquals(file.audio, checkpoint.audio)
        assertEquals(whistle.id, checkpoint.modelId)
        runBlocking {
            session.accept(ShortArray(16000) { 2000 })
            session.finish()
        }
        assertEquals("live text", session.store.readForTransfer()?.trim())
        await("Checkpoint did not resume automatically") { record(file.id).stage.reviewable }
        assertEquals(QueueStage.READY, record(file.id).stage)
        val text = queue.target(file.id).readText()
        assertTrue(text.startsWith(prefix))
        assertEquals(1, Regex("\\bsegment1\\b").findAll(text).count())
        assertEquals(44 * 16000, whistleSamples.get())
        assertEquals(selected.id, app.modelManager.selected.value.id)
    }

    @Test fun serviceCancellationBeforeDispatcherReadbackPreservesSealedLiveYield() {
        gateDecode = 2
        val file = enqueue(seconds = 44, model = whistle.id)
        val serviceJob = SupervisorJob()
        val serviceScope = CoroutineScope(serviceJob + Dispatchers.Main.immediate)
        val atCancellation = AtomicReference<Pair<QueueStage, Long?>>()
        var idle = false
        onWhistleSessionEnd = {
            // The producer has synced its text and published pausedAt, but cannot yet finish for the dispatcher's join.
            atCancellation.set(record(file.id).stage to queue.active.value?.second?.pausedAt)
            serviceScope.cancel()
        }
        try {
            queue.run(serviceScope) { idle = true }
            await("Whistle did not reach its second window") { whistleCalls.get() == 2 }
            startLive()
            releaseDecode.countDown()
            await("Canceled queue service did not finish its journal write") { serviceJob.isCompleted }
            onWhistleSessionEnd = {}

            val (stage, offset) = checkNotNull(atCancellation.get())
            assertEquals(QueueStage.PROCESSING, stage)
            assertTrue("The producer must already have sealed a non-empty prefix", offset != null && offset in 1 until 44L * 16000)
            assertFalse("A canceled runner must not execute its normal idle callback", idle)
            val target = queue.target(file.id)
            val prefix = target.readText()
            assertTrue(prefix.contains("segment1"))
            assertEquals(TranscriptCompletion.INCOMPLETE, TranscriptSource.read(target).completion)
            val reopened = QueueJournal(queue.resultsDirectory.parentFile!!).find(file.id)!!
            assertEquals("Service cancellation must park the sealed checkpoint", QueueStage.PAUSED, reopened.stage)
            assertTrue(reopened.checkpointed)
            assertEquals(offset, reopened.resumeSamples)
            assertEquals(file.audio, reopened.audio)
            assertEquals(whistle.id, reopened.modelId)
            assertEquals(offset, runBlocking { queue.input(file.id) }?.pausedSamples)

            awaitLive()
            closeLive()
            assertEquals(QueueStage.PAUSED, record(file.id).stage)
            queue.resume(file.id)
            await("Explicit Continue did not requeue the checkpoint") { record(file.id).stage == QueueStage.WAITING }
            startQueue()
            await("Replacement runner did not finish the checkpoint") { record(file.id).stage.reviewable }
            assertEquals(QueueStage.READY, record(file.id).stage)
            val result = target.readText()
            assertTrue(result.startsWith(prefix))
            assertEquals(1, Regex("\\bsegment1\\b").findAll(result).count())
            assertEquals(44 * 16000, whistleSamples.get())
        } finally {
            serviceScope.cancel()
        }
    }

    @Test fun conflictingRetryWaitsForExternalLiveLeaseAndSameModelStillRuns() {
        startLive()
        awaitLive()
        val conflicting = enqueue(seconds = 1, model = whistle.id)
        val stopped = enqueue(seconds = 1, model = whistle.id)
        val compatible = enqueue(seconds = 1, model = selected.id)
        gateDecode = 1
        startQueue()
        await("Compatible file did not run") { record(compatible.id).stage.reviewable }
        assertEquals(QueueStage.READY, record(compatible.id).stage)
        assertTrue(queue.rows.value.none { it.stage == QueueStage.CAPTURING || it.stage == QueueStage.DRAINING })
        assertEquals("The external live lease must defer this retry", QueueStage.WAITING, record(conflicting.id).stage)
        queue.stop(stopped.id)
        await("Stop did not retire the deferred file") { record(stopped.id).stage == QueueStage.STOPPED }
        closeLive()
        await("Releasing live ownership did not start Whistle") { whistleCalls.get() == 1 }
        assertEquals(QueueStage.PROCESSING, record(conflicting.id).stage)
        releaseDecode.countDown()
        await("Whistle retry did not finish") { record(conflicting.id).stage.reviewable }
        assertEquals(QueueStage.READY, record(conflicting.id).stage)
        assertEquals(QueueStage.STOPPED, record(stopped.id).stage)
    }

    @Test fun missingInitialModelIsRememberedWhenReopeningAndRetrying() {
        whistleInstalled = false
        runBlocking { app.modelManager.select(whistle) }
        val attempt = enqueue(seconds = 1)
        startQueue()
        await("Missing model did not fail the file attempt") { record(attempt.id).stage.reviewable }
        val failed = QueueJournal(queue.resultsDirectory.parentFile!!).find(attempt.id)!!
        assertEquals(QueueStage.FAILED, failed.stage)
        assertEquals("MODEL", app.recordingHistory.get(failed.audio).failureKind)
        runBlocking { app.modelManager.select(selected) }

        val input = runBlocking { queue.input(attempt.id) }!!
        assertEquals("Reopening must retain the model that failed before any transcript", whistle.id, input.modelId)
        val dialog = TranscriptionDialogModel(app, input)
        viewModels.put("failed", dialog)
        await("Failed attempt did not reopen") { !dialog.state.value.importing }
        assertTrue(dialog.canRetryWithSameModel())
        assertTrue(dialog.canRetryWithCurrentModel(selected.id))
        var same: String? = null
        dialog.enqueueRetry { same = it }
        await("Same-model retry was not admitted") { same != null }
        assertEquals(whistle.id, record(checkNotNull(same)).modelId)
        var current: String? = null
        dialog.enqueueRetry(useCurrentModel = true) { current = it }
        await("Current-model retry was not admitted") { current != null }
        assertEquals(selected.id, record(checkNotNull(current)).modelId)
        assertEquals(selected.id, runBlocking { app.settingsRepository.selectedModelId.first() })

        val legacy = queue.journal.add(failed.audio, "Older failed job", false, QueueStage.FAILED)
        val legacyInput = runBlocking { queue.input(legacy.id) }!!
        assertNull(legacyInput.modelId)
        val legacyDialog = TranscriptionDialogModel(app, legacyInput)
        viewModels.put("legacy", legacyDialog)
        await("Legacy attempt did not reopen") { !legacyDialog.state.value.importing }
        assertFalse(legacyDialog.canRetryWithSameModel())
        assertTrue(legacyDialog.canRetryWithCurrentModel(selected.id))
    }

    @Test fun cancelledLivePreparationStillOwnsItsOutstandingNativeLoad() {
        gateLiveLoad = true
        startLive()
        await("Live loading did not start") { liveLoadStarted.count == 0L }
        val file = enqueue(seconds = 1, model = whistle.id)
        startQueue()
        val pending = checkNotNull(liveSession)
        pending.cancel()
        await("Live caller did not exit") { pending.isCompleted }
        assertTrue(recognizer.liveNeedsDifferentModel(whistle.id))
        assertEquals(QueueStage.WAITING, record(file.id).stage)
        releaseLiveLoad.countDown()
        await("Native release did not redispatch the file") { record(file.id).stage.reviewable }
        assertEquals(QueueStage.READY, record(file.id).stage)
    }

    private fun enqueue(seconds: Int, model: String? = null): QueueRecord {
        val capture = app.recordingHistory.begin(HistoryRetention.NONE, keepUntilDismissed = true)
        repeat(seconds) { capture.append(ShortArray(16000) { 2000 }) }
        capture.finish(false)
        var id: String? = null
        queue.retry(capture.entry.id, speakers = false, modelId = model) { id = it }
        await("Synthetic file did not enter the queue") { id != null }
        return record(checkNotNull(id))
    }

    private fun startQueue() = queue.run(app.applicationScope) {}

    private fun installAppField(name: String, value: Any) {
        UtterlaneApp::class.java.getDeclaredField(name).apply {
            isAccessible = true
            set(app, value)
        }
    }

    private fun startLive() {
        liveSession = app.applicationScope.async(start = CoroutineStart.UNDISPATCHED) {
            recognizer.createLiveSession(RuntimeOptions(), LiveSpeakerControl().apply { set(false) }, live, { _, _ -> }, {}, {})
        }
    }

    private fun awaitLive(): TranscriptionSession {
        val pending = checkNotNull(liveSession)
        await("Live recognition did not obtain its model") { pending.isCompleted }
        return runBlocking { pending.await() }
    }

    private fun closeLive() {
        val pending = liveSession ?: return
        if (pending.isCompleted && !pending.isCancelled) {
            runBlocking { pending.await() }.let { it.close(); it.store.dispose() }
        }
        pending.cancel()
        liveSession = null
    }

    private fun record(id: String) = checkNotNull(queue.journal.find(id))

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5)
        } while (System.nanoTime() < deadline)
        fail(message)
    }
}

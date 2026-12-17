package io.github.lrq3000.utterlane.service

import android.animation.ValueAnimator
import android.app.Application
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lrq3000.utterlane.R
import io.github.lrq3000.utterlane.UtterlaneApp
import io.github.lrq3000.utterlane.asr.CaptureMetrics
import io.github.lrq3000.utterlane.asr.MicrophoneSession
import io.github.lrq3000.utterlane.asr.MicrophoneSessionFactory
import io.github.lrq3000.utterlane.settings.MemoryStore
import io.github.lrq3000.utterlane.settings.SettingsRepository
import io.github.lrq3000.utterlane.transcribe.TranscriptionQueue
import io.github.lrq3000.utterlane.transcribe.TranscriptionQueueService
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit

/** Exercise the actual service's View and preference collector without native recognition. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 31, 36])
class FloatingMicServiceTest {
    private val repository = SettingsRepository(MemoryStore())
    private val session = mockk<StreamingDictationOverlay>(relaxed = true)
    private val queueForeground = MutableStateFlow<TranscriptionQueueService?>(null)
    private lateinit var controller: ServiceController<FloatingMicService>
    private lateinit var service: FloatingMicService
    private lateinit var button: View

    @Before fun create() {
        val app = mockk<UtterlaneApp>()
        every { app.settingsRepository } returns repository
        every { app.transcriptionQueue } returns mockk<TranscriptionQueue> {
            every { foreground } returns queueForeground
        }
        ReflectionHelpers.setStaticField(UtterlaneApp::class.java, "instance", app)
        ShadowSettings.setCanDrawOverlays(true)
        controller = Robolectric.buildService(FloatingMicService::class.java).create()
        service = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        button = ReflectionHelpers.getField(service, "micButton")
        ReflectionHelpers.setField(service, "microphoneSession", session)
        ReflectionHelpers.getField<AtomicBoolean>(service, "isRecording").set(true)
    }

    @After fun destroy() { controller.destroy() }

    @Test fun persistedDiameterUpdatesExistingViewWithoutClosingSession() = runBlocking {
        repository.setFloatingButtonSizeDp(72)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals((72 * service.resources.displayMetrics.density).toInt(), button.layoutParams.width)
        assertSame(button, ReflectionHelpers.getField<View>(service, "micButton"))
        assertSame(session, ReflectionHelpers.getField<StreamingDictationOverlay>(service, "microphoneSession"))
        verify(exactly = 0) { session.stop() }
        verify(exactly = 0) { session.cancel(any()) }
    }

    @Test fun dragReturningToStartMustNotStopRecording() {
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_MOVE, 100f, 100f)
        touch(MotionEvent.ACTION_MOVE, 20f, 20f)
        touch(MotionEvent.ACTION_UP, 20f, 20f)
        verify(exactly = 0) { session.stop() }
    }

    @Test fun cancelledGestureCannotBecomeARecordingTapOnLaterUp() {
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_CANCEL, 20f, 20f)
        touch(MotionEvent.ACTION_UP, 20f, 20f)
        verify(exactly = 0) { session.stop() }
    }

    @Test fun deliberateTapStillStopsRecording() {
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_UP, 20f, 20f)
        verify(exactly = 1) { session.stop() }
    }

    @Test fun stationaryHoldReleasedOnTheMicDoesNotStartCapture() {
        ReflectionHelpers.setField(service, "microphoneSession", null)
        ReflectionHelpers.getField<AtomicBoolean>(service, "isRecording").set(false)
        var taps = 0
        button.setOnClickListener { taps++ }

        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        shadowOf(Looper.getMainLooper()).idleFor(ViewConfiguration.getLongPressTimeout().toLong() + 50, TimeUnit.MILLISECONDS)
        touch(MotionEvent.ACTION_UP, 20f, 20f)
        assertEquals(0, taps)

        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_UP, 20f, 20f)
        assertEquals(1, taps)
    }

    @Test fun heldSlideSelectsOnlyOnReleaseAndTheNextTapIsStillSeparate() {
        ReflectionHelpers.setField(service, "microphoneSession", null)
        ReflectionHelpers.getField<AtomicBoolean>(service, "isRecording").set(false)
        var taps = 0
        button.setOnClickListener { taps++ }
        val geometry = ReflectionHelpers.callInstanceMethod<FloatingControlGeometry>(service, "displayGeometry")
        val params = ReflectionHelpers.getField<WindowManager.LayoutParams>(service, "layoutParams")
        val x = params.x + params.width / 2
        val y = params.y + params.height / 2
        val targets = geometry.modeTargets(x, y, button.layoutParams.width / 2, service.resources.displayMetrics.density)
        fun hold() {
            touch(MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat())
            shadowOf(Looper.getMainLooper()).idleFor(ViewConfiguration.getLongPressTimeout().toLong() + 250, TimeUnit.MILLISECONDS)
        }
        val (transcribe, assistant) = targets
        assertEquals("Transcribe", button.contentDescription)

        hold()
        touch(MotionEvent.ACTION_MOVE, assistant.x.toFloat(), assistant.y.toFloat())
        assertEquals("Transcribe", button.contentDescription)
        touch(MotionEvent.ACTION_UP, assistant.x.toFloat(), assistant.y.toFloat())
        assertEquals("Assistant", button.contentDescription)
        assertEquals(0, taps)

        hold()
        touch(MotionEvent.ACTION_MOVE, transcribe.x.toFloat(), transcribe.y.toFloat())
        touch(MotionEvent.ACTION_CANCEL, transcribe.x.toFloat(), transcribe.y.toFloat())
        assertEquals("Assistant", button.contentDescription)
        assertEquals(0, taps)

        touch(MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat())
        touch(MotionEvent.ACTION_UP, x.toFloat(), y.toFloat())
        assertEquals(1, taps)

        hold()
        touch(MotionEvent.ACTION_MOVE, transcribe.x.toFloat(), transcribe.y.toFloat())
        touch(MotionEvent.ACTION_UP, transcribe.x.toFloat(), transcribe.y.toFloat())
        assertEquals("Transcribe", button.contentDescription)
        assertEquals(1, taps)
        assertEquals(x, params.x + params.width / 2)
        assertEquals(y, params.y + params.height / 2)
    }

    @Test @Config(sdk = [36]) fun droppingPendingAssistantHidesTheMicBeforeCheckpointAndIgnoresTheLateResult() {
        val (assistant, scope) = assistantOverlay(mockk(relaxed = true))
        val reply = CompletableDeferred<Unit>()
        val finishCheckpoint = CompletableDeferred<Unit>()
        var delivered = false
        var checkpointed = false
        val pending = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                reply.await()
                delivered = true
            } finally {
                withContext(NonCancellable) {
                    finishCheckpoint.await()
                    checkpointed = true
                }
            }
        }
        ReflectionHelpers.setField(assistant, "commandJob", pending)
        try {
            dragToDismiss(MotionEvent.ACTION_UP)
            reply.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Hide must release even with the command's audio checkpoint suspended", shadowOf(service).isStoppedBySelf)
            assertFalse(delivered)
            assertFalse(checkpointed)
        } finally {
            finishCheckpoint.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(checkpointed)
    }

    @Test @Config(sdk = [36]) fun assistantSettingsAfterStopExplainsCancellationAndKeepsAudio() {
        val metrics = CaptureMetrics()
        val capture = mockk<MicrophoneSession>(relaxed = true) { every { this@mockk.metrics } returns metrics }
        val (assistant, _) = assistantOverlay(capture)
        assistant.start()
        metrics.captureEnded()
        shadowOf(Looper.getMainLooper()).idle()
        val overlay = ReflectionHelpers.getField<Any>(assistant, "overlay")
        val panel = ReflectionHelpers.getField<View>(overlay, "panel")
        panel.findViewById<View>(R.id.recording_settings_gear).performClick()
        val confirm = panel.findViewById<Button>(R.id.recording_settings_confirm)
        val prompt = ReflectionHelpers.getField<LinearLayout>(panel, "settingsPrompt")
        assertEquals("Cancel command and open Settings", confirm.text.toString())
        assertTrue((prompt.getChildAt(0) as TextView).text.contains("audio"))
        confirm.performClick()
        verify(exactly = 1) { capture.cancel(discard = false) }
    }

    @Test @Config(sdk = [36]) fun highlightAndReleaseFollowTheMovingCircleWithoutSelectingTheMicCenter() {
        val menu = FloatingModeMenu(service, service.getSystemService(WindowManager::class.java))
        val geometry = FloatingControlGeometry(400, 800)
        val (x, y, micRadius) = Triple(200, 200, 28)
        menu.show(geometry, x, y, micRadius)
        val targets = geometry.modeTargets(x, y, micRadius, service.resources.displayMetrics.density)
        val button = ReflectionHelpers.getField<List<ImageView>>(menu, "buttons").last()
        val target = targets.last()
        try {
            button.animate().cancel()
            button.alpha = .6f
            button.translationX = 0f
            button.translationY = -(target.radius + 6f)
            val visibleY = target.y + button.translationY
            menu.highlight(x.toFloat(), y.toFloat())
            assertFalse(button.isSelected)
            menu.highlight(target.x.toFloat(), visibleY)
            assertTrue("Highlight the drawn position, which is outside the final circle", button.isSelected)
            assertEquals(FloatingMode.ASSISTANT, menu.finish(target.x.toFloat(), visibleY))
        } finally {
            menu.finish(null, null)
        }
    }

    private fun assistantOverlay(capture: MicrophoneSession): Pair<StreamingDictationOverlay, CoroutineScope> {
        val scope = ReflectionHelpers.getField<CoroutineScope>(service, "serviceScope")
        val app = UtterlaneApp.instance
        every { app.applicationScope } returns scope
        every { app.workQuit } returns WorkQuit(app)
        every { app.microphoneSessions } returns mockk<MicrophoneSessionFactory> {
            every { create(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns capture
        }
        val assistant = StreamingDictationOverlay(service, scope, null, recordingChanged = {}, warning = {},
            released = { ReflectionHelpers.callInstanceMethod<Unit>(service, "onDictationReleased") })
        ReflectionHelpers.setField(service, "microphoneSession", assistant)
        ReflectionHelpers.getField<AtomicBoolean>(service, "isRecording").set(false)
        return assistant to scope
    }

    @Test fun recordingRecolorsTheOvalWithoutReplacingTheMicGlyph() {
        val image = button as ImageView
        val glyph = image.drawable
        val idle = gradientColors().toList()
        ReflectionHelpers.callInstanceMethod<Unit>(service, "updateMicButtonState")
        assertSame("The inner mic glyph must remain unchanged", glyph, image.drawable)
        val red = gradientColors()
        assertTrue(red.distinct().size > 1)
        assertTrue(red.all { Color.red(it) > Color.green(it) && Color.red(it) > Color.blue(it) })
        assertNotEquals(idle, red.toList())
    }

    @Test @Config(sdk = [36]) fun savingAfterATapShowsRainbowThenRestoresIdleGradient() {
        val idle = gradientColors().toList()
        tapAndConfirmFinalization(success = true)
        val animation = checkNotNull(saveAnimation()) { "Successful tap-stop must start feedback" }
        animation.setCurrentFraction(.25f)
        assertNotEquals("An intermediate save frame must not be idle", idle, gradientColors().toList())
        animation.setCurrentFraction(.66f)
        assertTrue(Color.blue(gradientColors().first()) > Color.green(gradientColors().first()))
        animation.end()
        assertEquals(idle, gradientColors().toList())
    }

    @Test @Config(sdk = [36]) fun failedFinalizationDoesNotPlaySuccessFeedback() {
        val idle = gradientColors().toList()
        tapAndConfirmFinalization(success = false)
        assertNull(saveAnimation())
        assertEquals(idle, gradientColors().toList())
    }

    @Test @Config(sdk = [36]) fun earlierSaveAnimationCannotRecolorANewTake() {
        tapAndConfirmFinalization(success = true)
        val animation = checkNotNull(saveAnimation())
        animation.setCurrentFraction(.15f)
        ReflectionHelpers.getField<AtomicBoolean>(service, "isRecording").set(true)
        ReflectionHelpers.callInstanceMethod<Unit>(service, "updateMicButtonState")
        val recording = gradientColors().toList()
        assertNull(saveAnimation())
        animation.end()
        assertEquals(recording, gradientColors().toList())
    }

    @Test @Config(sdk = [36]) fun idleFloatingNotificationDoesNotOfferStopAllJobs() {
        fun labels() = ReflectionHelpers.callInstanceMethod<android.app.Notification>(service, "createNotification")
            .actions.map { it.title.toString() }
        val quit = service.getString(io.github.lrq3000.utterlane.R.string.quit_stop_all)
        assertTrue(quit in labels())
        ReflectionHelpers.setField(service, "microphoneSession", null)
        assertFalse(quit in labels())
    }

    private fun gradientColors(): IntArray = ((button.background as RippleDrawable).getDrawable(0) as GradientDrawable).colors!!

    private fun saveAnimation(): ValueAnimator? =
        ReflectionHelpers.getField(ReflectionHelpers.getField<Any>(service, "appearance"), "feedback")

    private fun tapAndConfirmFinalization(success: Boolean) {
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_UP, 20f, 20f)
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onDictationFinalized", ReflectionHelpers.ClassParameter.from(Boolean::class.java, success))
    }

    @Test fun droppingIdleMicOnBottomTargetStopsOnlyItsServiceAndKeepsPreferenceAndPosition() = runBlocking {
        repository.setServiceEnabled(true)
        repository.setButtonPosition(100, 300)
        ReflectionHelpers.setField(service, "microphoneSession", null)
        ReflectionHelpers.getField<AtomicBoolean>(service, "isRecording").set(false)
        dragToDismiss(MotionEvent.ACTION_UP)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("A drop should stop the floating service", shadowOf(service).isStoppedBySelf)
        assertTrue(repository.serviceEnabled.first())
        assertEquals(100 to 300, repository.buttonPosition.first())
    }

    @Test fun cancellingDragOnBottomTargetDoesNotHideTheMic() {
        dragToDismiss(MotionEvent.ACTION_CANCEL)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(shadowOf(service).isStoppedBySelf)
        verify(exactly = 0) { session.stop() }
    }

    @Test fun aSecondFingerAfterEnteringTheTargetMakesTheRestOfTheGestureIneligibleForDrop() {
        val (x, y) = dismissPoint()
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_MOVE, x, y)
        multiTouch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), x, x + 20f)
        multiTouch(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), x, x + 20f)
        touch(MotionEvent.ACTION_UP, x, y)
        assertTrue(button.isEnabled)
        verify(exactly = 0) { session.stopInBackground(any()) }
    }

    @Test fun droppingDuringDictationStopsAcceptingTapsWithoutTearingDownItsOwner() {
        val accepted = slot<() -> Unit>()
        every { session.stopInBackground(capture(accepted)) } returns Unit
        dragToDismiss(MotionEvent.ACTION_UP)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("No new taps while transferring the active take", button.isEnabled)
        assertFalse("Keep the foreground owner until handoff or completion", shadowOf(service).isStoppedBySelf)
        accepted.captured()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("A durable row alone is not a foreground owner", shadowOf(service).isStoppedBySelf)
        queueForeground.value = mockk()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Release only the floating service after the queue attaches", shadowOf(service).isStoppedBySelf)
        verify(exactly = 0) { session.cancel(any()) }
    }

    @Test @Config(sdk = [36]) fun failedMicReattachmentKeepsCaptureButStopsTheDetachedServiceAfterRelease() = runBlocking {
        repository.setServiceEnabled(true)
        val realWindows = ReflectionHelpers.getField<WindowManager>(service, "windowManager")
        ReflectionHelpers.setField(service, "windowManager", mockk<WindowManager> {
            every { removeViewImmediate(any()) } answers { realWindows.removeViewImmediate(firstArg()) }
            every { addView(any(), any()) } throws WindowManager.BadTokenException("Display is changing")
        })
        ReflectionHelpers.callInstanceMethod<Unit>(service, "raiseMicAboveRecordingPanel")
        assertFalse("Do not tear down the owner during capture", shadowOf(service).isStoppedBySelf)
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onDictationReleased")
        assertTrue("Do not leave an invisible foreground service", shadowOf(service).isStoppedBySelf)
        assertTrue("A later app entry can restore the mic", repository.serviceEnabled.first())
        verify(exactly = 0) { session.cancel(any()) }
    }

    @Test fun pinchResizesWithoutTogglingAndRestoresCustomDpAfterServiceRecreation() = runBlocking {
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        multiTouch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 20f, 60f)
        multiTouch(MotionEvent.ACTION_MOVE, 10f, 70f)
        multiTouch(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 10f, 70f)
        touch(MotionEvent.ACTION_MOVE, 20f, 20f)
        touch(MotionEvent.ACTION_UP, 20f, 20f)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals((84 * service.resources.displayMetrics.density).toInt(), button.layoutParams.width)
        assertEquals(84, repository.floatingButtonSizeDp.first())
        verify(exactly = 0) { session.stop() }
        controller.destroy()
        controller = Robolectric.buildService(FloatingMicService::class.java).create()
        service = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        val restored = ReflectionHelpers.getField<View>(service, "micButton")
        assertEquals((84 * service.resources.displayMetrics.density).toInt(), restored.layoutParams.width)
    }

    @Test fun coincidentSecondPointerStillSuppressesTap() {
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        multiTouch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 20f, 20f)
        multiTouch(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 20f, 20f)
        touch(MotionEvent.ACTION_UP, 20f, 20f)
        verify(exactly = 0) { session.stop() }
    }

    @Test fun rtlUsesRightAnchoredCoordinatesAndFollowsTheFinger() {
        val root = ReflectionHelpers.getField<View>(service, "floatingView")
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val params = ReflectionHelpers.getField<WindowManager.LayoutParams>(service, "layoutParams")
        params.x = 150
        ReflectionHelpers.callInstanceMethod<Unit>(service, "updateFloatingLayout")
        assertEquals(Gravity.RIGHT, params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)
        val start = params.x
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_MOVE, 60f, 20f)
        assertEquals(start - 40, params.x)
        touch(MotionEvent.ACTION_UP, 60f, 20f)
        verify(exactly = 0) { session.stop() }
    }

    @Test fun motionWithinSlopDoesNotMoveTheWindowAndRemainsATap() {
        val params = ReflectionHelpers.getField<WindowManager.LayoutParams>(service, "layoutParams")
        val start = params.x to params.y
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_MOVE, 21f, 21f)
        assertEquals(start, params.x to params.y)
        touch(MotionEvent.ACTION_UP, 21f, 21f)
        verify(exactly = 1) { session.stop() }
    }

    @Test fun replacingAPinchPointerRebasesInsteadOfJumpingAndNeverStartsADrag() = runBlocking {
        val params = ReflectionHelpers.getField<WindowManager.LayoutParams>(service, "layoutParams")
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        multiTouch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 20f, 60f)
        multiTouch(MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(0 to 20f, 1 to 60f, 2 to 80f))
        multiTouch(MotionEvent.ACTION_POINTER_UP, listOf(0 to 20f, 1 to 60f, 2 to 80f))
        multiTouch(MotionEvent.ACTION_MOVE, listOf(1 to 60f, 2 to 90f)) // Replacement pair grows 20 -> 30px.
        multiTouch(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(1 to 60f, 2 to 90f))
        val start = params.x to params.y
        touch(MotionEvent.ACTION_MOVE, 120f, 120f)
        touch(MotionEvent.ACTION_UP, 120f, 120f)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(start, params.x to params.y)
        assertEquals(84, repository.floatingButtonSizeDp.first())
        verify(exactly = 0) { session.stop() }
    }

    @Test fun restoredPositionAndResizedWindowFitInsideTheDisplay() = runBlocking {
        controller.destroy()
        repository.setButtonPosition(Int.MAX_VALUE, Int.MAX_VALUE)
        repository.setFloatingButtonSizeDp(72)
        controller = Robolectric.buildService(FloatingMicService::class.java).create()
        service = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        val params = ReflectionHelpers.getField<WindowManager.LayoutParams>(service, "layoutParams")
        val manager = service.getSystemService(WindowManager::class.java)
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") manager.defaultDisplay.getRealMetrics(metrics)
        assertTrue(params.x >= 0 && params.y >= 0)
        assertTrue(params.x + params.width <= metrics.widthPixels)
        assertTrue(params.y + params.height <= metrics.heightPixels)
        repository.setFloatingButtonSizeDp(144)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(params.x + params.width <= metrics.widthPixels)
        assertTrue(params.y + params.height <= metrics.heightPixels)
    }

    @Test fun dragCannotLeaveTheUsableDisplay() {
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_MOVE, 20000f, 20000f)
        touch(MotionEvent.ACTION_UP, 20000f, 20000f)
        val params = ReflectionHelpers.getField<WindowManager.LayoutParams>(service, "layoutParams")
        assertTrue(params.x < service.resources.displayMetrics.widthPixels)
        assertTrue(params.y < service.resources.displayMetrics.heightPixels)
    }

    private fun touch(action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(0, 10, action, x, y, 0)
        try { button.dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun dragToDismiss(end: Int) {
        val (x, y) = dismissPoint()
        touch(MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(MotionEvent.ACTION_MOVE, x, y)
        touch(end, x, y)
    }

    private fun dismissPoint(): Pair<Float, Float> {
        val params = ReflectionHelpers.getField<WindowManager.LayoutParams>(service, "layoutParams")
        val manager = service.getSystemService(WindowManager::class.java)
        @Suppress("DEPRECATION") val metrics = android.util.DisplayMetrics().also { manager.defaultDisplay.getRealMetrics(it) }
        val density = service.resources.displayMetrics.density
        val x = 20f + metrics.widthPixels / 2f - params.x - params.width / 2f
        val y = 20f + metrics.heightPixels - 48 * density - params.y - params.height / 2f
        return x to y
    }

    private fun multiTouch(action: Int, x0: Float, x1: Float) {
        multiTouch(action, listOf(0 to x0, 1 to x1))
    }

    private fun multiTouch(action: Int, pointers: List<Pair<Int, Float>>) {
        val properties = pointers.map { (id, _) -> MotionEvent.PointerProperties().apply { this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER } }.toTypedArray()
        val coordinates = pointers.map { (_, x) -> MotionEvent.PointerCoords().apply { this.x = x; y = 20f; pressure = 1f; size = 1f } }.toTypedArray()
        val event = MotionEvent.obtain(0, 20, action, pointers.size, properties, coordinates, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { button.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}

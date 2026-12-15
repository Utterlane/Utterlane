package io.github.lrq3000.utterlane

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import androidx.core.widget.doAfterTextChanged
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.view.inspector.WindowInspectorCompat
import io.github.lrq3000.utterlane.asr.MicrophoneSession
import io.github.lrq3000.utterlane.asr.MicrophoneSessionFactory
import io.github.lrq3000.utterlane.asr.ModelCatalog
import io.github.lrq3000.utterlane.service.FloatingMicService
import io.github.lrq3000.utterlane.service.TextInjectionService
import io.github.lrq3000.utterlane.service.assistant.AssistantContactStore
import io.github.lrq3000.utterlane.service.assistant.AssistantDial
import io.github.lrq3000.utterlane.settings.SettingsActivity
import io.github.lrq3000.utterlane.transcribe.AudioDecoder
import io.github.lrq3000.utterlane.ui.RecordingPanel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Runs only on the prepared offline .assistantpoc guest. The fixture replaces PCM capture, not recognition or inference. */
@RunWith(AndroidJUnit4::class)
class AssistantSpeechAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as UtterlaneApp
    private val automation get() = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val digits = "12025550101"
    private val clipboardMarker = "utterlane-qa-clipboard-unchanged"
    private val assistant get() = app.getString(R.string.floating_mode_assistant)
    private val transcribe get() = app.getString(R.string.floating_mode_transcribe)
    private val captures = AtomicInteger()
    private val launches = ConcurrentLinkedQueue<Intent>()
    private val allowDial = AtomicBoolean()
    private val changes = ConcurrentLinkedQueue<String>()
    private val monitor = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            launches.add(Intent(intent))
            // Observe the actual service dispatch. Only the single expected dial intent can proceed to Android.
            if (allowDial.compareAndSet(true, false) && exactDial(intent)) return null
            return Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
        }
    }

    private fun exactDial(intent: Intent) = intent.action == Intent.ACTION_DIAL &&
        intent.data?.scheme == "tel" && intent.data?.schemeSpecificPart == "+$digits" && intent.data?.fragment == null &&
        intent.component == null && intent.`package` == null && intent.selector == null && intent.clipData == null &&
        intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0

    private fun receipt(message: String) { Log.i("AssistantSpeechQA", message) }

    private suspend fun requireOfflineGuest(bindEditorService: Boolean = false) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("offlineAssistantSpeech") == "true")
        check(app.packageName.endsWith(".assistantpoc"))
        for ((key, expected) in mapOf("airplane_mode_on" to 1, "wifi_on" to 0, "mobile_data" to 0))
            assertEquals(key, expected, Settings.Global.getInt(app.contentResolver, key))
        if (bindEditorService) {
            // Starting instrumentation stops a pre-bound service on API 28. Ask for binding in this process; Assistant itself must work even without editor access.
            receipt("Ready for accessibility binding")
            receipt("Accessibility bound before automation: ${findWithin(3_000) { TextInjectionService.instance } != null}")
        }
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        app.transcriptionQueue.initialized()
    }

    @Test fun syntheticSpeechOpensDialerWithoutLeakingAndTranscribeStillTypes() = exerciseSpeech(dispatch = true)

    /** Independent cancellation witness for targets where returning from a real external dialer is blocked. Never authorizes a launch. */
    @Test fun cancelThenTranscribeWithoutDispatch() = exerciseSpeech(dispatch = false)

    private fun exerciseSpeech(dispatch: Boolean) = runBlocking {
        requireOfflineGuest(bindEditorService = true)
        val settings = app.settingsRepository
        val originalFactory = app.microphoneSessions
        val store = AssistantContactStore(app)
        val previous = store.read()
        val clipboard = app.getSystemService(ClipboardManager::class.java)
        val changed = ClipboardManager.OnPrimaryClipChangedListener { changes.add("clipboard") }
        val handler = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", "+$digits", null)).resolveActivity(app.packageManager)
        val baseline = textDestinations()
        val call = audio("call")
        val dictation = audio("transcribe")
        var source = OnboardingRecognitionAndroidTest.FixtureCapture(call)
        val screen = instrumentation.startActivitySync(Intent(app, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var monitoring = false
        try {
            app.recognizerManager.selectModel(ModelCatalog.ULTRA_Q8)
            assertTrue("The staged, pinned offline speech model failed validation", app.modelManager.ensureVerified())
            receipt("Verified speech model; PCM samples=${call.size},${dictation.size}; handler=$handler")
            settings.setDiarizationEnabled(false)
            settings.setTranscriptHistoryEnabled(true)
            settings.setButtonPosition(80, 320)
            settings.setServiceEnabled(true)
            store.save(checkNotNull(AssistantDial.contact("my wife", "+$digits")))
            app.microphoneSessions = MicrophoneSessionFactory { captures.incrementAndGet(); source }
            instrumentation.runOnMainSync {
                clipboard.setPrimaryClip(ClipData.newPlainText("QA", clipboardMarker))
                screen.startForegroundService(Intent(app, FloatingMicService::class.java))
            }
            receipt("Accessibility bound during automation: ${TextInjectionService.instance != null}")
            screen.startActivity(Intent().setComponent(ComponentName(instrumentation.context.packageName, QAEditorActivity::class.java.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            await("empty focused synthetic editor") { node { it.contentDescription == "QA first editor" && it.isFocused && it.isShowingHintText } }
            instrumentation.addMonitor(monitor)
            monitoring = true
            instrumentation.runOnMainSync { clipboard.addPrimaryClipChangedListener(changed) }
            mic(transcribe)
            screenshot("assistant-default")
            drag(dismiss = false)
            select(assistant, Release.OFF_TARGET)
            select(assistant, Release.CANCEL)
            select(assistant, Release.SELECT)
            assertEquals(0, captures.get())
            screenshot("assistant-selected")
            receipt("Default, drag, two circles, highlight, off-target, cancellation and Assistant release verified without capture")

            val expectedLaunches = if (dispatch) 1 else 0
            var populated = false
            if (dispatch) {
                begin(assistant, source)
                assertTrue(launches.isEmpty())
                screenshot("assistant-recording")
                allowDial.set(true)
                tap(done())
                await("finished Assistant command", 140_000) { idle() }
                allowDial.set(false)
                val sent = launches.single()
                assertTrue("Unexpected Assistant activity: $sent", exactDial(sent))
                receipt("Production dispatch action=${sent.action} uri=${sent.data} handler=$handler")
                if (handler != null) {
                    val visible = findWithin(15_000) {
                        node {
                            it.packageName?.toString() == handler.packageName && it.isVisibleToUser &&
                                it.text?.filter(Char::isDigit)?.toString() == digits
                        }
                    }
                    populated = visible != null
                    screenshot(if (populated) "assistant-populated-dialer" else "assistant-dialer-blocked")
                    receipt(if (populated) "Populated dialer visible" else "TARGET_BLOCKED: populated dialer not observed")
                    // Back may close the dial pad first. Never send input to an unidentified activity or press a call control.
                    for (attempt in 1..3) {
                        if (node { it.contentDescription == "QA first editor" && it.isFocused } != null) break
                        if (node { it.packageName?.toString() == handler.packageName && it.isVisibleToUser } == null) break
                        assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                        automation.waitForIdle(300, 3_000)
                    }
                    await("editor after returning from dialer") { node { it.contentDescription == "QA first editor" && it.isFocused } }
                } else {
                    val audio = app.recordingHistory.list().single { it.failureKind == "ASSISTANT" }
                    assertTrue(audio.needsRecovery && audio.samples > 0 && audio.part(0).isFile)
                    assertEquals(app.getString(R.string.assistant_dialer_missing), audio.failureMessage)
                    receipt("TARGET_BLOCKED: no dialer; recoverable audio only, samples=${audio.samples}")
                }
                assertPrivate(baseline, 1)
                source = OnboardingRecognitionAndroidTest.FixtureCapture(call)
            }
            val retained = app.recordingHistory.list().filter { it.needsRecovery }.map { it.id }

            begin(assistant, source)
            tap(await("Cancel in recording panel") { center { it is android.widget.Button && it.text == app.getString(R.string.overlay_cancel) } })
            await("cancelled capture released", 60_000) { idle() }
            assertNull(node { it.packageName?.toString()?.contains("dialer") == true && it.isVisibleToUser })
            assertPrivate(baseline, expectedLaunches)
            assertEquals(retained, app.recordingHistory.list().filter { it.needsRecovery }.map { it.id })
            receipt("Cancellation verified; no further dispatch or new recovery")
            instrumentation.runOnMainSync { clipboard.removePrimaryClipChangedListener(changed) }

            source = OnboardingRecognitionAndroidTest.FixtureCapture(dictation)
            select(transcribe, Release.SELECT)
            assertEquals(expectedLaunches + 1, captures.get())
            receipt("Accessibility bound before Transcribe: ${TextInjectionService.instance != null}")
            begin(transcribe, source)
            tap(done())
            await("ordinary dictation closed", 140_000) { idle() }
            val typed = await("real ASR text inserted into synthetic editor") {
                node { it.contentDescription == "QA first editor" && it.text?.contains("bicycle", ignoreCase = true) == true }
            }
            assertFalse(typed.text.toString().contains("wife", ignoreCase = true))
            screenshot("assistant-switch-back-transcribed")
            receipt("Transcribe delivered: ${typed.text}")
            drag(dismiss = true)
            assertEquals(expectedLaunches + 2, captures.get())
            assertEquals(expectedLaunches, launches.size)
            receipt("Drop dismissed the microphone; no replay through switch-back and dismissal")
            settings.setServiceEnabled(false)
            if (dispatch) assertTrue("TARGET_BLOCKED: populated dialer cannot be witnessed on this target", populated)
        } finally {
            if (monitoring) instrumentation.removeMonitor(monitor)
            instrumentation.runOnMainSync { clipboard.removePrimaryClipChangedListener(changed) }
            source.stop()
            app.stopService(Intent(app, FloatingMicService::class.java))
            instrumentation.runOnMainSync { screen.finish() }
            app.microphoneSessions = originalFactory
            store.save(previous)
        }
    }

    /** Run as a second instrumentation invocation, after the speech witness, with the original app data intact. */
    @Test fun coldReopenDoesNotReplayAssistant() = runBlocking {
        requireOfflineGuest()
        val screen = instrumentation.startActivitySync(Intent(app, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.addMonitor(monitor)
        try {
            instrumentation.waitForIdleSync()
            val saved = app.transcriptHistory.list()
            assertTrue("Ordinary dictation history did not survive", saved.any { it.file.readText().contains("bicycle", true) })
            assertFalse(saved.any { it.file.readText().contains("wife", true) })
            assertTrue(File(app.cacheDir, "assistant-working-text").listFiles().isNullOrEmpty())
            assertTrue(app.getSharedPreferences("transcript_recovery", 0).all.isEmpty())
            assertTrue(app.transcriptionQueue.recoverableUnclaimedText().isEmpty())
            assertTrue(app.transcriptionQueue.rows.value.isEmpty())
            assertTrue(idle())
            assertTrue(launches.isEmpty())
            receipt("Cold reopen: ordinary history present, no command text, queue work or activity replay")
        } finally {
            instrumentation.removeMonitor(monitor)
            instrumentation.runOnMainSync { screen.finish() }
        }
    }

    private fun idle() = !MicrophoneSession.hasSessions() && center { it is RecordingPanel } == null

    private fun begin(mode: String, source: OnboardingRecognitionAndroidTest.FixtureCapture) {
        tap(mic(mode))
        await("shared recording panel") { center { it is RecordingPanel } }
        if (mode == assistant) instrumentation.runOnMainSync {
            val status = WindowInspectorCompat.getGlobalWindowViews().filterIsInstance<RecordingPanel>().single().statusText
            fun checkPreview(value: CharSequence?) {
                if (value?.contains("wife", ignoreCase = true) == true) changes.add("preview")
            }
            checkPreview(status.text)
            status.doAfterTextChanged { checkPreview(it) }
        }
        assertTrue("No synthetic PCM reached $mode capture", source.sent.await(30, TimeUnit.SECONDS))
        receipt("Next tap opened shared panel: $mode, capture=${captures.get()}")
    }

    private fun done() = await("enabled Done button") { center { it.id == R.id.recording_done && it.isEnabled } }

    private fun textDestinations(): List<Any> {
        fun files(directory: File) = directory.walkTopDown().filter { it.isFile }.map { it.relativeTo(directory).path to it.length() }.toSet()
        return listOf(app.transcriptHistory.list().map { it.id }.toSet(), app.transcriptionQueue.rows.value.map { it.id }.toSet(),
            app.getSharedPreferences("transcript_recovery", 0).all, files(File(app.cacheDir, "transcripts")),
            files(app.transcriptionQueue.resultsDirectory), files(File(app.noBackupFilesDir, "managed-artifacts/work")))
    }

    private fun assertPrivate(baseline: List<Any>, expectedLaunches: Int) {
        assertEquals(expectedLaunches, launches.size)
        assertEquals(baseline, textDestinations())
        assertTrue("Command scratch remains", File(app.cacheDir, "assistant-working-text").listFiles().isNullOrEmpty())
        assertEditorAndClipboardUntouched()
        assertTrue("Unexpected changes: $changes", changes.isEmpty())
        receipt("Editor, clipboard, preview, history, archive, queue and transcript recovery unchanged; command scratch empty")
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

    private fun drag(dismiss: Boolean) {
        val origin = mic(transcribe)
        val time = SystemClock.uptimeMillis()
        val move = origin.first + 48 * app.resources.displayMetrics.density to origin.second
        touch(time, MotionEvent.ACTION_DOWN, origin)
        touch(time, MotionEvent.ACTION_MOVE, move)
        val drop = await("drag dismissal target") { center { it.contentDescription == app.getString(R.string.floating_hide) } }
        if (dismiss) touch(time, MotionEvent.ACTION_MOVE, drop)
        touch(time, MotionEvent.ACTION_UP, if (dismiss) drop else move)
        if (dismiss) await("dismissed microphone") { center { it.id == R.id.floating_mic_button } == null }
        else await("repositioned microphone") { mic(transcribe) != origin }
        assertTrue(idle())
    }

    private enum class Release { SELECT, OFF_TARGET, CANCEL }

    private fun circle(mode: String, selected: Boolean? = null) = center {
        it is ImageView && it.id != R.id.floating_mic_button && it.contentDescription == mode &&
            it.drawable != null && it.width == it.height && (it.background as? GradientDrawable)?.shape == GradientDrawable.OVAL &&
            it.alpha == 1f && it.translationX == 0f && it.translationY == 0f && (selected == null || it.isSelected == selected)
    }

    private fun select(mode: String, release: Release) {
        val other = if (mode == assistant) transcribe else assistant
        val origin = mic(other)
        val time = SystemClock.uptimeMillis()
        touch(time, MotionEvent.ACTION_DOWN, origin)
        var ended = false
        try {
            val target = await("$mode circle") { circle(mode, false) }
            assertNotEquals(target, await("$other circle") { circle(other, false) })
            touch(time, MotionEvent.ACTION_MOVE, target)
            await("only $mode highlighted") { circle(mode, true) != null && circle(other, false) != null }
            if (release == Release.SELECT) screenshot("assistant-fan-${captures.get()}")
            if (release == Release.OFF_TARGET) {
                touch(time, MotionEvent.ACTION_MOVE, origin)
                await("highlight cleared") { circle(mode, false) != null }
            }
            touch(time, if (release == Release.CANCEL) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,
                if (release == Release.OFF_TARGET) origin else target)
            ended = true
        } finally {
            if (!ended) touch(time, MotionEvent.ACTION_CANCEL, origin)
        }
        await("fan closed after releasing") { circle(mode) == null && circle(other) == null }
        assertEquals(origin, mic(if (release == Release.SELECT) mode else other))
        assertTrue(idle())
    }

    private fun mic(mode: String) = await("floating microphone: $mode") {
        center { it is ImageView && it.id == R.id.floating_mic_button && it.isEnabled && it.contentDescription == mode && it.drawable != null }
    }

    private fun center(predicate: (View) -> Boolean): Pair<Float, Float>? {
        var point: Pair<Float, Float>? = null
        instrumentation.runOnMainSync {
            fun locate(view: View): View? {
                if (!view.isShown) return null
                if (predicate(view) && view.width > 0) return view
                if (view is ViewGroup) for (index in 0 until view.childCount) locate(view.getChildAt(index))?.let { return it }
                return null
            }
            val view = WindowInspectorCompat.getGlobalWindowViews().firstNotNullOfOrNull(::locate)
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
        findWithin(timeout, probe)?.let { return it }
        screenshot("assistant-failure")
        throw AssertionError("Timed out waiting for $label")
    }

    private fun <T> findWithin(timeout: Long, probe: () -> T?): T? {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            val result = probe()
            if (result != null && result != false) return result
            SystemClock.sleep(100)
        }
        return null
    }
}

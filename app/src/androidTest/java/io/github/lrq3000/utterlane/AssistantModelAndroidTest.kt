package io.github.lrq3000.utterlane

import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lrq3000.utterlane.service.assistant.AssistantDial
import io.github.lrq3000.utterlane.service.assistant.AssistantModel
import io.github.lrq3000.utterlane.service.assistant.AssistantContactStore
import io.github.lrq3000.utterlane.service.assistant.runAssistantCommand
import io.github.lrq3000.utterlane.home.HomeActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit opt-in witness for the APK containing the runtime and weights, on a disconnected synthetic guest. */
@RunWith(AndroidJUnit4::class)
class AssistantModelAndroidTest {
    @Test fun offlineRuntimeCanGroundOneDialProposalAndRefuseAnUnrelatedUtterance() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue("Run explicitly on the offline test guest", args.getString("offlineAssistant") == "true")
        val app = instrumentation.targetContext
        assertTrue("Use the disposable prototype identity", app.packageName.endsWith(".assistantpoc"))
        assertEquals(1, Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0))
        assertEquals(0, Settings.Global.getInt(app.contentResolver, Settings.Global.WIFI_ON, 0))
        assertTrue("The exact candidate must contain the local model", AssistantModel.isPackaged(app))
        val contact = checkNotNull(AssistantDial.contact("my wife", "+12025550101"))
        val command = "Call my wife."
        val output = checkNotNull(AssistantModel.evaluate(app, command)) { "Android model load/bind/completion failure" }
        Log.i("AssistantModelQA", "affirmative: $output")
        val intent = checkNotNull(AssistantDial.proposal(command, output, contact)) { "Model did not return a grounded tool call" }
        assertEquals(Intent.ACTION_DIAL, intent.action)
        assertEquals("tel", intent.data?.scheme)
        assertEquals("+12025550101", intent.data?.schemeSpecificPart)
        Log.i("AssistantModelQA", "Verified ACTION_DIAL with exact synthetic tel destination; not dispatched")

        for (utterance in listOf("Tell me about Mars.", "Do not call my wife.")) {
            val refusal = checkNotNull(AssistantModel.evaluate(app, utterance)) { "Native refusal did not return a response" }
            Log.i("AssistantModelQA", "$utterance: $refusal")
            assertNull(AssistantDial.proposal(utterance, refusal, contact))
            Log.i("AssistantModelQA", "Verified no dial intent for: $utterance")
        }
    }

    @Test fun finalizedTextCanPopulateTheSystemDialer() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("offlineAssistantDial") == "true")
        val app = instrumentation.targetContext
        assertTrue("Use the disposable prototype identity", app.packageName.endsWith(".assistantpoc"))
        assertEquals(1, Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON))
        assertEquals(0, Settings.Global.getInt(app.contentResolver, Settings.Global.WIFI_ON))
        val store = AssistantContactStore(app)
        val previous = store.read()
        val activity = instrumentation.startActivitySync(HomeActivity.intent(app))
        try {
            store.save(checkNotNull(AssistantDial.contact("my wife", "+12025550101")))
            val result = withContext(Dispatchers.Main) { runAssistantCommand(activity, "Call my wife.") { true } }
            assertNull("The live Assistant handler rejected the synthetic finalized text", result)
            withTimeout(20_000) {
                while (true) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    if (root?.packageName?.toString()?.contains("dialer") == true) {
                        val queue = ArrayDeque(listOf(root))
                        var populated = false
                        while (queue.isNotEmpty()) {
                            val node = queue.removeFirst()
                            if (node.isVisibleToUser && node.text?.toString()?.filter(Char::isDigit) == "12025550101") populated = true
                            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
                        }
                        if (populated) break
                    }
                    delay(100)
                }
            }
            OnboardingTestUi().screenshot("assistant-finalized-text-dialer")
        } finally {
            store.save(previous)
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}

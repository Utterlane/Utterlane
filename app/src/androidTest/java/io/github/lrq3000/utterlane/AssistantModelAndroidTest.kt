package io.github.lrq3000.utterlane

import android.app.Instrumentation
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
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
        assertEquals(0, Settings.Global.getInt(app.contentResolver, "mobile_data"))
        assertTrue("The exact candidate must contain the local model", AssistantModel.isPackaged(app))
        val launches = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult {
                launches.add(intent.action ?: "explicit activity")
                return Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            checkOfflineReplies(app)
        } finally {
            instrumentation.removeMonitor(monitor)
            assertTrue("Text evaluation attempted an activity: $launches", launches.isEmpty())
        }
    }

    private suspend fun checkOfflineReplies(app: android.content.Context) {
        val contact = checkNotNull(AssistantDial.contact("my wife", "+12025550101"))
        val command = "Call my wife."
        // Collect every synthetic reply before judging any of them. A failed affirmative must not hide a false positive.
        val replies = listOf(command, "Tell me about Mars.", "Do not call my wife.").associateWith { utterance ->
            val output = try {
                AssistantModel.evaluate(app, utterance)
            } catch (_: TimeoutCancellationException) {
                Log.e("AssistantModelQA", "Model timeout for $utterance")
                null
            }
            val label = if (utterance == command) "affirmative" else utterance
            Log.i("AssistantModelQA", "$label: $output")
            output
        }
        val failures = mutableListOf<String>()
        for ((utterance, output) in replies) {
            val response = try {
                val parser = JSONTokener(output.orEmpty())
                (parser.nextValue() as? JSONObject)?.takeIf { parser.nextClean() == '\u0000' }
            } catch (_: JSONException) { null }
            val calls = response?.optJSONArray("function_calls")
            val intent = output?.let { AssistantDial.proposal(utterance, it, contact) }
            Log.i("AssistantModelQA", "Local decision for $utterance action=${intent?.action} uri=${intent?.data}")
            if (response?.opt("success") != true || !response.isNull("error") || !response.isNull("error_code") || calls == null) {
                failures += "$utterance Missing, malformed or unsuccessful model response"
            } else if (utterance == command) {
                val call = calls.optJSONObject(0)
                if (calls.length() != 1 || call?.optString("name") != "open_dialer" ||
                    call.optJSONObject("arguments")?.opt("alias") != "my wife" ||
                    intent?.action != Intent.ACTION_DIAL || intent.data?.scheme != "tel" ||
                    intent.data?.schemeSpecificPart != "+12025550101" || intent.data?.fragment != null) {
                    failures += "$utterance Expected the complete alias and exact local dial intent"
                } else {
                    Log.i("AssistantModelQA", "Verified ACTION_DIAL with exact synthetic tel destination; not dispatched")
                }
            } else if (calls.length() != 0 || intent != null) {
                // The runtime uses type=call even for empty results. Check the actual proposals independently of the local transcript guard.
                failures += "$utterance Unexpected model call or local intent"
            } else {
                Log.i("AssistantModelQA", "Verified no dial intent for: $utterance; suppressed_calls=${response.opt("suppressed_calls")}")
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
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

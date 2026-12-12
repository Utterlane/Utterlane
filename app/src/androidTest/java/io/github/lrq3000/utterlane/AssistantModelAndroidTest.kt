package io.github.lrq3000.utterlane

import android.content.Intent
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lrq3000.utterlane.service.assistant.AssistantDial
import io.github.lrq3000.utterlane.service.assistant.AssistantModel
import kotlinx.coroutines.runBlocking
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
        val intent = checkNotNull(AssistantDial.proposal(command, output, contact)) { "Model did not return a grounded tool call" }
        assertEquals(Intent.ACTION_DIAL, intent.action)
        assertEquals("+12025550101", intent.data?.schemeSpecificPart)

        for (utterance in listOf("Tell me about Mars.", "Do not call my wife.")) {
            val refusal = checkNotNull(AssistantModel.evaluate(app, utterance)) { "Native refusal did not return a response" }
            assertNull(AssistantDial.proposal(utterance, refusal, contact))
        }
    }
}

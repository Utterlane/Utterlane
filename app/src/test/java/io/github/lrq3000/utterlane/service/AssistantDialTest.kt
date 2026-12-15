package io.github.lrq3000.utterlane.service

import android.app.Application
import android.content.Intent
import io.github.lrq3000.utterlane.R
import io.github.lrq3000.utterlane.service.assistant.AssistantDial
import io.github.lrq3000.utterlane.service.assistant.AssistantModel
import io.github.lrq3000.utterlane.service.assistant.runAssistantCommand
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class AssistantDialTest {
    private val contact = checkNotNull(AssistantDial.contact("My Wife", "+1 (202) 555-0101"))
    private val proposal = """{"type":"call","success":true,"error":null,"error_code":null,"suppressed_calls":[],"function_calls":[{"name":"open_dialer","arguments":{"alias":"my wife"}}]}"""

    @Test fun groundedProposalOnlyOpensDialerWithTheLocallyConfiguredNumber() {
        val action = checkNotNull(AssistantDial.proposal("Call my wife.", proposal, contact))
        assertEquals(Intent.ACTION_DIAL, action.action)
        assertEquals("tel", action.data?.scheme)
        assertEquals("+12025550101", action.data?.schemeSpecificPart)
        assertTrue(action.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun droppingTheSpokenPossessiveDoesNotMatchEitherAlias() {
        val shortened = proposal.replace("\"my wife\"", "\"wife\"")
        val bare = checkNotNull(AssistantDial.contact("wife", "+12025550102"))
        assertNull(AssistantDial.proposal("Call my wife.", shortened, contact))
        assertNull(AssistantDial.proposal("Call my wife.", shortened, bare))
        assertNull(AssistantDial.proposal("Call my wife.", proposal.replace("\"my wife\"", "\"my\""), contact))
    }

    @Test fun onlyOneActiveCallWithNoSuppressedCallsCanYieldAnIntent() {
        // Use an affirmative transcript so its independent negation guard cannot mask a broken proposal check.
        val call = """{"name":"open_dialer","arguments":{"alias":"my wife"}}"""
        for ((active, suppressed) in listOf("[]" to "[]", "[]" to "[$call]", "[$call]" to "[$call]", "[$call,$call]" to "[]")) {
            val result = """{"type":"call","success":true,"function_calls":$active,"suppressed_calls":$suppressed}"""
            assertNull(result, AssistantDial.proposal("Call my wife.", result, contact))
        }
    }

    @Test fun failedSuppressedOrUngroundedProposalsNeverProduceAnIntent() {
        val refused = listOf(
            """{"type":"respond","success":true,"function_calls":[]}""",
            proposal.replace("\"success\":true", "\"success\":false"),
            proposal.replace("\"suppressed_calls\":[]", "\"suppressed_calls\":[{}]"),
            proposal.replace("\"success\":true", "\"success\":true,\"validation\":{\"ungrounded\":[\"open_dialer.alias\"]}"),
            proposal.replace("\"alias\":\"my wife\"", "\"alias\":\"my husband\""),
            proposal.replace("\"alias\":\"my wife\"", "\"alias\":\"my wife\",\"number\":\"+12025550123\""),
            proposal.replace("open_dialer", "place_call"),
            proposal + " extra content"
        )
        for (result in refused) assertNull(AssistantDial.proposal("Call my wife.", result, contact))
    }

    @Test fun negationAndOtherUtterancesDoNotActEvenWithAPositiveModelProposal() {
        for (input in listOf("Do not call my wife.", "Call my wife?", "Call my wife and my doctor.", "Write 'call my wife'.", "What time is it?"))
            assertNull(AssistantDial.proposal(input, proposal, contact))
        assertNull(AssistantDial.contact("my wife", "+12025550101;123"))
        assertNull(AssistantDial.contact("my wife", "*123#"))
    }

    @Test fun missingOfflineAssetsDoNotStartAnActivity() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        org.junit.Assume.assumeFalse(AssistantModel.isPackaged(app))
        assertEquals(R.string.assistant_model_missing, runAssistantCommand(app, "Call my wife.") { true })
        assertNull(shadowOf(app).nextStartedActivity)
    }
}

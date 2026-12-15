package io.github.lrq3000.utterlane.service.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

/** A model proposal is usable only when the live utterance and the local alias independently agree. */
internal object AssistantDial {
    const val TRANSCRIPT_LIMIT = 1024
    const val TOOL = "open_dialer"
    const val TOOLS = """[{"name":"open_dialer","description":"Open the dialer only for an explicit affirmative request to call someone. Never place a call. Do not use for negated or unrelated requests.","parameters":{"type":"object","properties":{"alias":{"type":"string","description":"Copy the entire phrase after 'call' verbatim, including leading possessives and determiners such as 'my', 'our' or 'the'. Omit only final punctuation. Example: 'Call my sister.' gives 'my sister'."}},"required":["alias"],"additionalProperties":false}}]"""

    data class Contact(val alias: String, val number: String)

    private val words = Regex("""[\p{L}\p{M}]+(?: [\p{L}\p{M}]+){0,5}""")
    private val spaces = Regex("""\s+""")
    private val number = Regex("""\+?[1-9][0-9]{6,14}""")

    private fun normalizedAlias(value: String) = value.trim().replace(spaces, " ").lowercase(Locale.ROOT)

    fun contact(alias: String, phone: String): Contact? {
        val name = normalizedAlias(alias)
        val digits = phone.trim().filterNot { it in " -()" }
        return if (name.length <= 60 && words.matches(name) && number.matches(digits)) Contact(name, digits) else null
    }

    fun proposal(transcript: String, output: String, configured: Contact): Intent? {
        // Require simple affirmative language as a second check; do not salvage an alias from a longer request.
        val spoken = normalizedAlias(transcript.trim().trimEnd('.', '!'))
        val contact = contact(configured.alias, configured.number) ?: return null
        if (spoken != "call ${contact.alias}" && spoken != "please call ${contact.alias}") return null
        val response = try {
            val parser = JSONTokener(output)
            (parser.nextValue() as? JSONObject)?.takeIf { parser.nextClean() == '\u0000' }
        } catch (_: org.json.JSONException) { null } ?: return null
        if (response.opt("success") != true || response.optString("type") != "call" ||
            !response.isNull("error") || !response.isNull("error_code")) return null
        if (response.has("suppressed_calls") && (response.opt("suppressed_calls") as? JSONArray)?.length() != 0) return null
        val validation = response.optJSONObject("validation")
        if (validation?.has("ungrounded") == true && validation.optJSONArray("ungrounded")?.length() != 0) return null
        val calls = response.optJSONArray("function_calls")?.takeIf { it.length() == 1 } ?: return null
        val call = calls.optJSONObject(0) ?: return null
        if (call.optString("name") != TOOL) return null
        val args = call.optJSONObject("arguments") ?: return null
        val alias = args.opt("alias") as? String ?: return null
        if (args.length() != 1 || normalizedAlias(alias) != contact.alias) return null
        return Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", contact.number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** The number remains in the app's non-backed-up storage and never enters the model process. */
internal class AssistantContactStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "assistant-contact.json"))

    fun read(): AssistantDial.Contact? = try {
        val saved = JSONObject(file.readFully().toString(Charsets.UTF_8))
        AssistantDial.contact(saved.getString("alias"), saved.getString("number"))
    } catch (_: FileNotFoundException) {
        null
    } catch (_: org.json.JSONException) {
        null
    }

    fun save(contact: AssistantDial.Contact?) {
        val stream = file.startWrite()
        try {
            val json = JSONObject()
            contact?.let { json.put("alias", it.alias).put("number", it.number) }
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }
}

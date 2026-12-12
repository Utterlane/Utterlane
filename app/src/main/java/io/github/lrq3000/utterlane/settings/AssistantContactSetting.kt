package io.github.lrq3000.utterlane.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import io.github.lrq3000.utterlane.R
import io.github.lrq3000.utterlane.service.assistant.AssistantContactStore
import io.github.lrq3000.utterlane.service.assistant.AssistantDial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@Composable
internal fun AssistantContactSetting() {
    val context = LocalContext.current
    val store = remember(context) { AssistantContactStore(context) }
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var alias by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    TextButton(onClick = { error = null; ready = false; editing = true }) { Text(stringResource(R.string.assistant_settings)) }
    if (!editing) return

    LaunchedEffect(store) {
        try {
            val saved = withContext(Dispatchers.IO) { store.read() }
            alias = saved?.alias ?: "my wife"
            number = saved?.number.orEmpty()
            ready = true
        } catch (_: IOException) {
            error = R.string.assistant_alias_save_failed
        }
    }

    fun save(contact: AssistantDial.Contact?) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.save(contact) }
                editing = false
            } catch (_: IOException) {
                error = R.string.assistant_alias_save_failed
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) editing = false },
        title = { Text(stringResource(R.string.assistant_settings)) },
        text = {
            Column {
                Text(stringResource(R.string.assistant_settings_description))
                OutlinedTextField(alias, { alias = it.take(60) }, enabled = ready && !busy, singleLine = true,
                    label = { Text(stringResource(R.string.assistant_alias_label)) })
                OutlinedTextField(number, { number = it.take(30) }, enabled = ready && !busy, singleLine = true,
                    label = { Text(stringResource(R.string.assistant_number_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                error?.let { Text(stringResource(it)) }
                TextButton(enabled = ready && !busy, onClick = { save(null) }) { Text(stringResource(R.string.assistant_remove_alias)) }
            }
        },
        confirmButton = {
            TextButton(enabled = ready && !busy, onClick = {
                val contact = AssistantDial.contact(alias, number)
                if (contact == null) error = R.string.assistant_alias_invalid else save(contact)
            }) { Text(stringResource(R.string.assistant_save_alias)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { editing = false }) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

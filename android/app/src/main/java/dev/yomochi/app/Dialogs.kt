package dev.yomochi.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Asks for a PIN. [submit] returns an error message, or null on success. */
@Composable
fun PINDialog(title: String, message: String, button: String, submit: suspend (String) -> String?, close: () -> Unit) =
    SecretDialog(title, "PIN", message, button, isNumber = true, isValid = { it.length >= 4 }, submit = submit, close = close)

/** Asks for a PIN, key or token. [remove] is there if it can be taken away. */
@Composable
fun SecretDialog(
    title: String,
    label: String,
    message: String?,
    button: String,
    isNumber: Boolean,
    isValid: (String) -> Boolean,
    submit: suspend (String) -> String?,
    remove: Boolean = false,
    close: () -> Unit,
) {
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    fun run(new: String) {
        if (working) return
        working = true
        scope.launch {
            error = submit(new)
            working = false
            if (error == null) close()
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (message != null) Text(message)
                OutlinedTextField(
                    value, { value = if (isNumber) it.filter(Char::isDigit).take(8) else it },
                    Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text(label) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (isNumber) KeyboardType.NumberPassword else KeyboardType.Password, imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (isValid(value)) run(value) }),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        },
        confirmButton = { TextButton({ run(value) }, enabled = isValid(value) && !working) { Text(button) } },
        dismissButton = {
            if (remove) DestructiveButton("Remove") { run("") }
            TextButton(close) { Text("Cancel") }
        },
    )
}

/** Asks before something that can't be undone easily. */
@Composable
fun ConfirmDialog(title: String, message: String, button: String, confirm: () -> Unit, close: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text(title) },
    text = { Text(message) },
    confirmButton = {
        DestructiveButton(button) {
            close()
            confirm()
        }
    },
    dismissButton = { TextButton(close) { Text("Cancel") } },
)

@Composable
private fun DestructiveButton(label: String, onClick: () -> Unit) =
    TextButton(onClick, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(label) }

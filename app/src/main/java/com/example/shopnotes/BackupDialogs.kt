package com.example.shopnotes

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Asks for a new password (typed twice), then saves the backup to a folder or sends it to an app. */
@Composable
fun ExportDialog(onSave: (CharArray) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val hideKb = rememberHideKeyboard()
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val ok = pw.length >= BackupCrypto.MIN_PASSWORD && pw == pw2
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Export all") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Saves every shop, note, saved photo, quick button and timing rule in one file, " +
                    "encrypted with a password. Photos are saved in the app when a shop is completed.\n\n" +
                    "Keep the password somewhere safe: without it the backup can't be restored.\n\n" +
                    "Save to a folder: choose a location such as Downloads or a cloud drive.\n" +
                    "Send to an app: for apps that only appear in the share menu.")
                OutlinedTextField(
                    pw, { pw = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text("Password (${BackupCrypto.MIN_PASSWORD}+ characters)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { hideKb() })
                )
                OutlinedTextField(
                    pw2, { pw2 = it }, Modifier.fillMaxWidth().padding(top = 4.dp),
                    label = { Text("Repeat password") }, singleLine = true,
                    isError = pw2.isNotEmpty() && pw2 != pw,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { hideKb() })
                )
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = { onClose(); onSave(pw.toCharArray()) }) { Text("Save to a folder") }
        },
        dismissButton = {
            TextButton(enabled = ok, onClick = { onClose(); Backup.share(ctx, pw.toCharArray()) }) { Text("Send to an app") }
        }
    )
}

/**
 * Reads the chosen backup file (asking for its password if it has one), then replaces everything on the phone.
 * scope: App()'s, so the restore runs as long as the app is on screen. onRestored: refresh what App() shows.
 */
@Composable
fun RestoreDialog(uri: Uri, db: Db, scope: CoroutineScope, onRestored: suspend () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val hideKb = rememberHideKeyboard()
    var restoring by remember(uri) { mutableStateOf(false) }
    var restorePw by remember(uri) { mutableStateOf("") }
    // The password last submitted with Unlock; changing it re-reads the file.
    var tried by remember(uri) { mutableStateOf<String?>(null) }
    // Reading a large export takes a moment, so it is done off the main thread.
    val backup by produceState<Result<Backup.Contents>?>(null, uri, tried) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { Backup.read(ctx, uri, tried?.toCharArray()) } }
    }
    val err = backup?.exceptionOrNull()
    val needsPw = err is BackupCrypto.NeedsPassword || err is BackupCrypto.WrongPassword
    AlertDialog(
        onDismissRequest = { if (!restoring) onClose() },
        title = { Text("Restore") },
        text = {
            Column {
                Text(when {
                    restoring -> "Restoring…"
                    backup == null -> if (tried != null) "Checking password…" else "Reading file…"
                    else -> backup!!.fold(
                        { "Backup from ${fmt(it.created)}: ${it.shops} shops, ${it.notes} notes, ${it.photos} photos.\n\n" +
                            "This replaces ALL shops, notes, saved photos, quick buttons and timings on this phone." },
                        { it.message ?: "Could not read this file" }
                    )
                })
                if (needsPw) OutlinedTextField(
                    restorePw, { restorePw = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text("Backup password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { hideKb() })
                )
            }
        },
        confirmButton = {
            if (needsPw) TextButton(enabled = restorePw.isNotEmpty(), onClick = { tried = restorePw }) { Text("Unlock") }
            backup?.getOrNull()?.takeIf { !restoring }?.let { b ->
                TextButton(onClick = {
                    restoring = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { Backup.restore(ctx, db, b) } }
                        r.onSuccess {
                            onRestored()
                            Toast.makeText(ctx, "Restored ${b.shops} shops and ${b.photos} photos", Toast.LENGTH_SHORT).show()
                        }.onFailure { Toast.makeText(ctx, "Restore failed: ${it.message}", Toast.LENGTH_LONG).show() }
                        onClose()
                    }
                }) { Text("Replace everything") }
            }
        },
        dismissButton = { if (!restoring) TextButton(onClick = onClose) { Text("Cancel") } }
    )
}

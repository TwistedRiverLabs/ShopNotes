package com.example.shopnotes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/**
 * Things set once in a while, kept off the main screen. It only shows the controls: the values, and the
 * dialogs its buttons open (export, restore, quick buttons, timings), live in App().
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onExport: () -> Unit, onRestore: () -> Unit,
    onEditButtons: () -> Unit, onEditTimings: () -> Unit,
    label: String, onLabel: (String) -> Unit,
    missing: List<HomeWidget>, photoReady: Boolean, onSetUpPhoto: () -> Unit,
    lockOn: Boolean, onLockOn: (Boolean) -> Unit,
    allowScreenshots: Boolean, onAllowScreenshots: (Boolean) -> Unit
) {
    val hideKeyboard = rememberHideKeyboard()
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }

        Heading("Backup")
        FlowRow {
            TextButton(onClick = onExport) { Text("Export all") }
            TextButton(onClick = onRestore) { Text("Restore") }
        }

        Heading("Quick notes")
        FlowRow {
            TextButton(onClick = onEditButtons) { Text("Edit quick buttons") }
            TextButton(onClick = onEditTimings) { Text("Edit timings") }
        }

        Heading("Widgets")
        if (missing.isNotEmpty()) WidgetSetupCard(missing)
        OutlinedTextField(
            label, onLabel, Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text("Quick note widget label") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { hideKeyboard() })
        )
        if (!photoReady) TextButton(onClick = onSetUpPhoto) { Text("Set up Shop Photo") }

        Heading("Privacy")
        SwitchRow("Lock with fingerprint or PIN", lockOn, onLockOn)
        // Turned off again whenever the app leaves the screen (onStop), whether or not the lock is on.
        SwitchRow("Allow screenshots until you leave the app", allowScreenshots, onAllowScreenshots)
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleMedium)

@Composable
private fun SwitchRow(text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange)
    }
}

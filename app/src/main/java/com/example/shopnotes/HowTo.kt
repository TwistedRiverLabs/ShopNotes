package com.example.shopnotes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// The words in quotes are button names. If a button is renamed, change it here too.
private val LOG_A_VISIT = listOf(
    "1. Add a shop and pick its category. That's your template.",
    "2. Open the shop and tap \"Quick buttons\".",
    "3. Tap each step as it happens. The time is saved for you.",
    "4. When you're done, tap \"Complete shop\", then \"Report\" to copy your notes.",
)
private val OPTIONAL = listOf(
    "• Have the shop's guidelines? Open the shop and tap \"Add guidelines\" for a checklist and time targets.",
    "• To log without opening the app, add the Quick note button to your home screen. It saves to the active shop.",
    "• To change a category's buttons, go to Settings and tap \"Edit quick buttons\".",
)

/** One screen of instructions, opened from the main screen. The welcome shows only once, so this is always there. */
@Composable
fun HowToScreen(onBack: () -> Unit) {
    BackHandler { onBack() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("How to use", style = MaterialTheme.typography.titleLarge)
        }
        Text("Log a visit", style = MaterialTheme.typography.titleMedium)
        LOG_A_VISIT.forEach { Text(it) }
        Text("Optional", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        OPTIONAL.forEach { Text(it) }
    }
}

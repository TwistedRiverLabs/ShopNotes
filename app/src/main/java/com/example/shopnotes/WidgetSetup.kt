package com.example.shopnotes

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Goes up when the first widget of a kind is added or the last one removed, so the buttons below re-check. */
val widgetChanges = mutableIntStateOf(0)

/** The two home-screen widgets and the button that adds each one. */
enum class HomeWidget(val button: String, val receiver: Class<*>) {
    Note("Add Quick note", NoteWidgetReceiver::class.java),
    Photo("Add Shop Photo", ShopPhotoWidgetReceiver::class.java)
}

/** The widgets that aren't on the home screen yet. */
@Composable
fun missingWidgets(): List<HomeWidget> {
    val ctx = LocalContext.current
    return remember(widgetChanges.intValue, appResumes.intValue) {
        val m = AppWidgetManager.getInstance(ctx)
        HomeWidget.entries.filter { m.getAppWidgetIds(ComponentName(ctx, it.receiver)).isEmpty() }
    }
}

/** Opens Android's own "Add to home screen?" box. Home screens that don't support it get told how to do it by hand. */
private fun addToHome(c: Context, w: HomeWidget) {
    val m = AppWidgetManager.getInstance(c)
    val asked = m.isRequestPinAppWidgetSupported && m.requestPinAppWidget(ComponentName(c, w.receiver), null, null)
    if (!asked) Toast.makeText(c, "Press and hold your home screen, tap Widgets, then find Notes", Toast.LENGTH_LONG).show()
}

/** Explains the widgets, with an Add button for each missing one. onHide adds a Hide button (main screen only). */
@Composable
fun WidgetSetupCard(missing: List<HomeWidget>, onHide: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Home screen buttons", style = MaterialTheme.typography.titleMedium)
            Text("Add a note or photo to your active shop without opening the app.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                missing.forEach { w -> OutlinedButton(onClick = { addToHome(ctx, w) }) { Text(w.button) } }
                if (onHide != null) TextButton(onClick = onHide) { Text("Hide") }
            }
        }
    }
}

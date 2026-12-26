package com.example.shopnotes

import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** True once the Shop Photo widget can take a photo (the camera is allowed). Location is optional. */
fun shopPhotoReady(c: Context) =
    c.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/**
 * Explains why Shop Photo needs the camera and location before Android asks, so the popup isn't the
 * first thing a new user sees. Shown once on a fresh install (firstRun), and again from the main
 * screen's "Set up Shop Photo" while the camera isn't allowed. A widget can't show a permission popup
 * itself, so this is where it's asked. The first run also explains the app lock and lets it be turned off.
 */
@Composable
fun WelcomeScreen(firstRun: Boolean, lockOn: Boolean, onLockOn: (Boolean) -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // After two "Don't allow"s Android stops showing the popup, so say where it can still be changed.
        if (!shopPhotoReady(ctx)) Toast.makeText(ctx,
            "You can allow it later in Settings > Apps > Notes > Permissions", Toast.LENGTH_LONG).show()
        onDone()
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (firstRun) {
            Text("Welcome to ShopNotes", style = MaterialTheme.typography.headlineSmall)
            Text("Timestamped notes, photos and wait times for mystery shops. Your notes and photos stay on your phone.")
            Text("• Add a shop, then use the Quick note button on your home screen to log each step with one tap.\n" +
                "• Paste a shop's guidelines to get a checklist and timing targets.")
            val missing = missingWidgets()
            if (missing.isNotEmpty()) WidgetSetupCard(missing)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Lock with fingerprint or PIN", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Switch(checked = lockOn, onCheckedChange = onLockOn)
                    }
                    Text("Keeps your notes private if someone else has your phone. Android does the check; " +
                        "ShopNotes never sees or stores your fingerprint or PIN. You can change this later on the main screen.")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Shop Photo (optional)", style = MaterialTheme.typography.titleMedium)
                Text("The Shop Photo widget takes one photo each time you tap it, stamped with the date, time " +
                    "and address, as many shops require. For that it needs the camera and your location.")
                Text("Location is only used on photos you take. To turn it into a street address, Android " +
                    "looks it up with its location service.")
                Text("Android will ask on behalf of \"Notes\", this app's name on your home screen.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        Button(onClick = { ask.launch(SHOP_PHOTO_PERMISSIONS) }, Modifier.fillMaxWidth()) { Text("Set up Shop Photo") }
        TextButton(onClick = onDone, Modifier.fillMaxWidth()) { Text("Not now") }
    }
}

package com.example.shopnotes

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Goes up by one each time the app comes back on screen. Open screens watch it and reload, so notes
 * from the widget and Timestamp Camera photos taken while the app was in the background show up.
 */
val appResumes = mutableIntStateOf(0)

/** How long the app can sit in the background before it asks for the fingerprint again. */
private const val LOCK_AFTER_MS = 3 * 60_000L

class MainActivity : FragmentActivity() {
    private var unlocked by mutableStateOf(false)
    // The "Lock with fingerprint or PIN" switch, read from Prefs in onCreate.
    private var lockOn by mutableStateOf(true)
    // When the app last left the screen, on a clock that keeps counting while the phone sleeps.
    private var stoppedAt = 0L
    // Screenshots stay blocked unless turned on, and are blocked again every time the app leaves the screen.
    private var allowScreenshots by mutableStateOf(false)
    private var prompting = false
    // The file picker sends the app to the background, which locks it and removes App() from the screen.
    // So the picker is registered here on the activity, and the chosen file waits until the app is unlocked again.
    private var restoreUri by mutableStateOf<Uri?>(null)
    // Guidelines text shared from the browser. Like restoreUri, it waits until the app is unlocked.
    private var sharedText by mutableStateOf<String?>(null)
    private val pickBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { restoreUri = it }
    // The export is written as soon as a location is chosen, so it does not depend on the app being unlocked.
    // The password typed in the Export dialog waits here while the "Save to" screen is open.
    private var exportPassword: CharArray? = null
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument(Backup.MIME)) { uri ->
        val pw = exportPassword
        exportPassword = null
        when {
            uri == null -> pw?.fill('\u0000') // user backed out of the "Save to" screen
            // Android may restart the app while "Save to" is open, which forgets the password.
            pw == null -> Toast.makeText(this, "Export cancelled. Please try again.", Toast.LENGTH_LONG).show()
            else -> Backup.save(this, uri, pw)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        lockOn = Prefs.lockOn(this)
        // Only on a fresh start, so turning the phone doesn't offer the same shared text again.
        if (savedInstanceState == null && intent?.action == Intent.ACTION_SEND) {
            sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
        }
        // Blanks the recent-apps preview and blocks screenshots of this app.
        setScreenshots(false)
        setContent {
            // Keeps App()'s saved screen (open shop, search, scroll position) while the lock screen
            // is showing, so unlocking returns to the same place instead of the shop list.
            val saved = rememberSaveableStateHolder()
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (unlocked) saved.SaveableStateProvider("app") { App(
                        restoreUri = restoreUri,
                        onSaveBackup = { pw -> exportPassword = pw; saveBackup.launch(Backup.fileName()) },
                        onPickBackup = { pickBackup.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "*/*")) },
                        onRestoreHandled = { restoreUri = null },
                        sharedText = sharedText,
                        onSharedHandled = { sharedText = null },
                        allowScreenshots = allowScreenshots,
                        onAllowScreenshots = { setScreenshots(it) },
                        lockOn = lockOn,
                        onLockOn = { lockOn = it; Prefs.setLockOn(this@MainActivity, it) }
                    ) } else Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.Center) {
                        Button(onClick = { authenticate() }) { Text("Unlock") }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appResumes.intValue++
        // Back within the grace period: carry on without asking. Longer away: lock first.
        if (unlocked && lockOn && SystemClock.elapsedRealtime() - stoppedAt > LOCK_AFTER_MS) unlocked = false
        // A fresh install has nothing to protect yet, so the welcome explains the lock before it is ever asked for.
        if (!unlocked && !Prefs.welcomed(this) && Db(this).shops().isEmpty()) unlocked = true
        if (!unlocked) authenticate()
    }

    override fun onStop() {
        super.onStop()
        stoppedAt = SystemClock.elapsedRealtime()
        setScreenshots(false)
    }

    private fun setScreenshots(allow: Boolean) {
        allowScreenshots = allow
        if (allow) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun authenticate() {
        if (prompting) return
        if (!lockOn) { unlocked = true; return }
        val auth = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
            unlocked = true // phone has no screen lock set; nothing to check against
            return
        }
        prompting = true
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock")
            .setDescription("Android checks this. ShopNotes never sees your fingerprint or PIN.")
            .setAllowedAuthenticators(auth)
            .build()
        BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prompting = false; unlocked = true
                }
                override fun onAuthenticationError(code: Int, msg: CharSequence) { prompting = false }
            }).authenticate(info)
    }
}

package com.example.shopnotes

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

@Composable
fun App(
    restoreUri: Uri?, onSaveBackup: (CharArray) -> Unit, onPickBackup: () -> Unit, onRestoreHandled: () -> Unit,
    sharedText: String?, onSharedHandled: () -> Unit,
    allowScreenshots: Boolean, onAllowScreenshots: (Boolean) -> Unit,
    lockOn: Boolean, onLockOn: (Boolean) -> Unit
) {
    val ctx = LocalContext.current
    val hideKb = rememberHideKeyboard() // for the password boxes
    val db = remember { Db(ctx) }
    var tick by remember { mutableIntStateOf(0) }
    // The open shop is saved by id (a Shop can't be saved directly) so it survives the lock screen.
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    var open by remember { mutableStateOf(openId?.let { db.shop(it) }) }
    SideEffect { openId = open?.id }
    var active by remember { mutableLongStateOf(Prefs.activeId(ctx)) }
    val scope = rememberCoroutineScope()
    // Deleting shops, by hand or by the 90-day cleanup (see Retention). Their Shop Photo Gallery copies are
    // deleted first; if Android wants the user's OK for some, the shops wait here until the answer comes back.
    var awaiting by remember { mutableStateOf<Pair<List<Long>, Boolean>?>(null) } // shop ids, auto cleanup?
    fun finishDelete(ids: List<Long>, auto: Boolean) {
        Retention.deleteShops(ctx, db, ids)
        active = Prefs.activeId(ctx)
        open?.let { if (it.id in ids) open = null }
        tick++
        scope.launch { NoteWidget().updateAll(ctx) }
        if (auto) Toast.makeText(ctx, "Deleted ${ids.size} shop${if (ids.size == 1) "" else "s"} completed over " +
            "${Retention.KEEP_DAYS} days ago", Toast.LENGTH_LONG).show()
    }
    val askDelete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val (ids, auto) = awaiting ?: return@rememberLauncherForActivityResult
        awaiting = null
        if (r.resultCode == android.app.Activity.RESULT_OK) finishDelete(ids, auto)
        else Toast.makeText(ctx, "Shop not deleted, because its Gallery photos weren't allowed to be deleted",
            Toast.LENGTH_LONG).show()
    }
    fun deleteShops(ids: List<Long>, auto: Boolean) {
        if (ids.isEmpty() || awaiting != null) return
        scope.launch {
            val needOk = withContext(Dispatchers.IO) { deleteGalleryCopies(ctx, db, ids) }
            if (needOk.isEmpty()) finishDelete(ids, auto)
            else {
                awaiting = ids to auto
                val pi = MediaStore.createDeleteRequest(ctx.contentResolver, needOk)
                askDelete.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            }
        }
    }
    // Each time the app comes on screen, delete shops completed over 90 days ago.
    LaunchedEffect(appResumes.intValue) {
        if (awaiting == null) deleteShops(withContext(Dispatchers.IO) { Retention.expired(db) }, auto = true)
    }
    var label by remember { mutableStateOf(Prefs.label(ctx)) }
    var query by rememberSaveable { mutableStateOf("") }
    // A fresh install opens on the welcome, which explains Shop Photo's camera and location before asking
    // (see Welcome.kt). Installs that already have shops skip it. "Set up Shop Photo" in Settings opens it again.
    var welcomeFirstRun by rememberSaveable { mutableStateOf(!Prefs.welcomed(ctx) && db.shops().isEmpty()) }
    var welcoming by rememberSaveable { mutableStateOf(welcomeFirstRun) }
    // Checked again each time the app comes back, in case the camera was allowed in the phone's settings meanwhile.
    val photoReady = remember(tick, appResumes.intValue, welcoming) { shopPhotoReady(ctx) }
    // Widgets not on the home screen yet: offered in a card above the shops until added or hidden, and in Settings.
    val missing = missingWidgets()
    var widgetCardHidden by remember { mutableStateOf(Prefs.widgetCardHidden(ctx)) }
    var editingPresets by remember { mutableStateOf(false) }
    var editingTimings by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    // Saveable so the Mileage, Settings or How to use screen is still open after unlocking.
    var mileage by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var howTo by rememberSaveable { mutableStateOf(false) }
    val shop = open

    // Guidelines opened from it are handed to that shop's screen, which shows the review.
    var incoming by remember { mutableStateOf<String?>(null) }
    if (sharedText != null) {
        val choices = remember(sharedText, tick) { db.shops().sortedBy { it.done } }
        AlertDialog(
            onDismissRequest = onSharedHandled,
            title = { Text("Add these guidelines to") },
            text = {
                LazyColumn {
                    item {
                        TextButton(onClick = {
                            // A new shop named after the restaurant or venue on the page.
                            val p = Guidelines.parse(sharedText, Category.Restaurant, { Prefs.presets(ctx, it) }, { Prefs.timingRules(ctx, it) })
                            val id = db.addShop(p.name ?: "New shop", p.category ?: Category.Restaurant)
                            if (active == -1L) { Prefs.setActive(ctx, id); active = id }
                            incoming = sharedText; open = db.shop(id); tick++; onSharedHandled()
                        }) { Text("New shop") }
                    }
                    items(choices) { s ->
                        TextButton(onClick = { incoming = sharedText; open = s; onSharedHandled() }) {
                            Text(s.name + if (s.done) " (completed)" else "")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onSharedHandled) { Text("Cancel") } }
        )
    }

    BackHandler(shop != null) { open = null }
    BackHandler(shop == null && query.isNotEmpty()) { query = "" }

    if (welcoming) {
        WelcomeScreen(welcomeFirstRun, lockOn, onLockOn, onDone = { Prefs.setWelcomed(ctx); welcoming = false; welcomeFirstRun = false })
    } else if (mileage && shop == null) {
        MileageScreen(db, onBack = { mileage = false; tick++ })
    } else if (howTo && shop == null) {
        HowToScreen(onBack = { howTo = false })
    } else if (shop == null) {
        val q = query.trim()
        val shops = remember(tick) { db.shops() }
        val shopHits = remember(q, tick) { if (q.isEmpty()) emptyList() else db.searchShops(q) }
        val noteHits = remember(q, tick) { if (q.isEmpty()) emptyList() else db.searchNotes(q) }
        var newName by remember { mutableStateOf("") }
        var newCategory by remember { mutableStateOf(Category.Restaurant) }
        val setActive = { id: Long -> Prefs.setActive(ctx, id); active = id }
        val hideKeyboard = rememberHideKeyboard()
        fun addNewShop() {
            if (newName.isNotBlank()) {
                val id = db.addShop(newName.trim(), newCategory)
                if (active == -1L) setActive(id)
                newName = ""; tick++
            }
            hideKeyboard()
        }
        // The dialogs further down (export, restore, quick buttons, timings) open over either of these.
        if (settings) SettingsScreen(
            onBack = { settings = false },
            onExport = { exporting = true }, onRestore = onPickBackup,
            onEditButtons = { editingPresets = true }, onEditTimings = { editingTimings = true },
            label = label, onLabel = {
                label = it; Prefs.setLabel(ctx, it.ifBlank { "Notes" })
                scope.launch { NoteWidget().updateAll(ctx) }
            },
            missing = missing, photoReady = photoReady, onSetUpPhoto = { welcoming = true },
            lockOn = lockOn, onLockOn = onLockOn,
            allowScreenshots = allowScreenshots, onAllowScreenshots = onAllowScreenshots
        ) else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
            Text("Shops", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
                placeholder = { Text("Search shops and notes") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { hideKeyboard() }),
                trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("Clear") } }
            )
            if (q.isEmpty()) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        newName, { newName = it }, Modifier.weight(1f), placeholder = { Text("New shop, e.g. Hotel A, Nov 24") },
                        singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { addNewShop() })
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { addNewShop() }) { Text("Add") }
                }
                CategoryPicker(newCategory, { newCategory = it })
                LazyColumn(Modifier.weight(1f)) {
                    if (missing.isNotEmpty() && !widgetCardHidden) item {
                        WidgetSetupCard(missing, onHide = { widgetCardHidden = true; Prefs.setWidgetCardHidden(ctx) })
                    }
                    items(shops) { s -> ShopCard(s, s.id == active, { open = s }, { setActive(s.id) }) }
                }
            } else {
                LazyColumn(Modifier.weight(1f).padding(top = 8.dp)) {
                    if (shopHits.isEmpty() && noteHits.isEmpty()) item { Text("No matches", Modifier.padding(8.dp)) }
                    if (shopHits.isNotEmpty()) item {
                        Text("Shops (${shopHits.size})", Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge)
                    }
                    items(shopHits) { s -> ShopCard(s, s.id == active, { open = s }, { setActive(s.id) }) }
                    if (noteHits.isNotEmpty()) item {
                        Text("Notes (${noteHits.size})", Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                    }
                    items(noteHits) { h ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { open = h.shop }) {
                            Column(Modifier.padding(12.dp)) {
                                Text("${h.shop.name} · ${fmt(h.note.ts)}", style = MaterialTheme.typography.labelSmall)
                                Text(h.note.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            Row {
                TextButton(onClick = { mileage = true }) { Text("Mileage") }
                TextButton(onClick = { settings = true }) { Text("Settings") }
                TextButton(onClick = { howTo = true }) { Text("How to use") }
            }
        }
        val startCat = db.shop(active)?.category ?: Category.Restaurant
        if (exporting) {
            var pw by remember { mutableStateOf("") }
            var pw2 by remember { mutableStateOf("") }
            val ok = pw.length >= BackupCrypto.MIN_PASSWORD && pw == pw2
            AlertDialog(
                onDismissRequest = { exporting = false },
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
                    TextButton(enabled = ok, onClick = { exporting = false; onSaveBackup(pw.toCharArray()) }) { Text("Save to a folder") }
                },
                dismissButton = {
                    TextButton(enabled = ok, onClick = { exporting = false; Backup.share(ctx, pw.toCharArray()) }) { Text("Send to an app") }
                }
            )
        }
        if (restoreUri != null) {
            var restoring by remember(restoreUri) { mutableStateOf(false) }
            var restorePw by remember(restoreUri) { mutableStateOf("") }
            // The password last submitted with Unlock; changing it re-reads the file.
            var tried by remember(restoreUri) { mutableStateOf<String?>(null) }
            // Reading a large export takes a moment, so it is done off the main thread.
            val backup by produceState<Result<Backup.Contents>?>(null, restoreUri, tried) {
                value = null
                value = withContext(Dispatchers.IO) { runCatching { Backup.read(ctx, restoreUri, tried?.toCharArray()) } }
            }
            val err = backup?.exceptionOrNull()
            val needsPw = err is BackupCrypto.NeedsPassword || err is BackupCrypto.WrongPassword
            AlertDialog(
                onDismissRequest = { if (!restoring) onRestoreHandled() },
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
                                    if (db.shop(active) == null) { Prefs.setActive(ctx, -1L); active = -1L }
                                    label = Prefs.label(ctx)
                                    NoteWidget().updateAll(ctx)
                                    tick++
                                    Toast.makeText(ctx, "Restored ${b.shops} shops and ${b.photos} photos", Toast.LENGTH_SHORT).show()
                                }.onFailure { Toast.makeText(ctx, "Restore failed: ${it.message}", Toast.LENGTH_LONG).show() }
                                onRestoreHandled()
                            }
                        }) { Text("Replace everything") }
                    }
                },
                dismissButton = { if (!restoring) TextButton(onClick = onRestoreHandled) { Text("Cancel") } }
            )
        }
        if (editingPresets) CategoryTextEditor(
            title = "Quick buttons (one per line)", startCat = startCat,
            help = "A button named Server or Bartender asks for a name, then descriptors " +
                "(hair, age, glasses…), then extra notes before saving.\n" +
                "Not seeing it? Add a line: Server (or Bartender), or tap Reset.",
            load ={ Prefs.presets(ctx, it).joinToString("\n") },
            save = { cat, text -> Prefs.setPresets(ctx, cat, text) },
            defaults = { DEFAULT_PRESETS.getValue(it).joinToString("\n") },
            sort = { text -> inVisitOrder(text.lines().map { it.trim() }.filter { it.isNotEmpty() }).joinToString("\n") },
            onClose = { editingPresets = false }
        )
        if (editingTimings) CategoryTextEditor(
            title = "Timings", startCat = startCat,
            help = "One per line:  Label: start -> end\n" +
                "Matches the start of a note, any capitals.\n" +
                "*  matches anything,  |  separates options.",
            load = { Prefs.timingRules(ctx, it) },
            save = { cat, text -> Prefs.setTimingRules(ctx, cat, text) },
            defaults = { DEFAULT_TIMINGS.getValue(it) },
            onClose = { editingTimings = false }
        )
    } else key(shop.id) {
        // key(): a different shop gets a fresh screen, so nothing from the previous one is remembered.
        NotesScreen(shop, db, shop.id == active,
            onSetActive = { Prefs.setActive(ctx, shop.id); active = shop.id },
            onBack = { open = null },
            onRenamed = { open = shop.copy(name = it); tick++ },
            onCategoryChanged = { db.setCategory(shop.id, it); open = shop.copy(category = it); tick++ },
            onDoneChanged = { done ->
                db.setDone(shop.id, done); open = db.shop(shop.id) ?: shop.copy(done = done); tick++
                // A finished shop should not keep catching widget notes.
                if (done && active == shop.id) { Prefs.setActive(ctx, -1L); active = -1L }
            },
            onDelete = { deleteShops(listOf(shop.id), auto = false) },
            incomingGuidelines = incoming,
            onGuidelinesTaken = { incoming = null },
            onReload = { open = db.shop(shop.id); tick++ })
    }
}

@Composable
fun ShopCard(s: Shop, isActive: Boolean, onOpen: () -> Unit, onSetActive: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onOpen() }) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.name)
                Text(
                    listOfNotNull(s.category.name, "Active".takeIf { isActive }, "Completed".takeIf { s.done })
                        .joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (!isActive) TextButton(onClick = onSetActive) { Text("Set active") }
        }
    }
}

/** Buttons that move a note's time earlier or later. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimeNudges(onNudge: (Long) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("-5m" to -300_000L, "-1m" to -60_000L, "-10s" to -10_000L,
            "+10s" to 10_000L, "+1m" to 60_000L, "+5m" to 300_000L).forEach { (label, ms) ->
            OutlinedButton(onClick = { onNudge(ms) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text(label) }
        }
    }
}

/** Dialog for editing one block of text per category, keeping unsaved edits while switching categories. */
@Composable
fun CategoryTextEditor(
    title: String, startCat: Category, load: (Category) -> String, save: (Category, String) -> Unit,
    defaults: (Category) -> String, onClose: () -> Unit, help: String? = null,
    sort: ((String) -> String)? = null,
) {
    var cat by remember { mutableStateOf(startCat) }
    val drafts = remember { mutableStateMapOf<Category, String>() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column {
                CategoryPicker(cat, { cat = it })
                if (help != null) Text(help, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    drafts[cat] ?: load(cat), { drafts[cat] = it },
                    Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 6, maxLines = 14
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { drafts.forEach { (c, t) -> save(c, t) }; onClose() }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (sort != null) TextButton(onClick = { drafts[cat] = sort(drafts[cat] ?: load(cat)) }) { Text("Sort") }
                TextButton(onClick = { drafts[cat] = defaults(cat) }) { Text("Reset") }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryPicker(selected: Category, onSelect: (Category) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Category.entries.forEach { c ->
            FilterChip(selected = c == selected, onClick = { onSelect(c) }, label = { Text(c.name) })
        }
    }
}

@Composable
fun NotesScreen(shop: Shop, db: Db, active: Boolean, onSetActive: () -> Unit, onBack: () -> Unit, onRenamed: (String) -> Unit,
                onCategoryChanged: (Category) -> Unit, onDoneChanged: (Boolean) -> Unit, onDelete: () -> Unit,
                incomingGuidelines: String?, onGuidelinesTaken: () -> Unit, onReload: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val notes = remember(tick) { db.notes(shop.id) }
    var editing by remember { mutableStateOf<Note?>(null) }
    var editText by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    // Saveable so a half-typed note is still there after unlocking.
    var draft by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var showTimings by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    val hideKeyboard = rememberHideKeyboard()
    fun addDraft() {
        if (draft.isNotBlank()) { db.addNote(shop.id, draft.trim()); draft = ""; tick++ }
        hideKeyboard()
    }
    // Guidelines: the checklist from the shop's guidelines page, and the screens to add or change it.
    val guideItems = remember(tick) { db.items(shop.id) }
    var guidesOpen by rememberSaveable { mutableStateOf(true) }
    var questionsOpen by rememberSaveable { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<ParsedGuidelines?>(null) }
    var editingSetup by remember { mutableStateOf(false) }
    var editingVisit by remember { mutableStateOf(false) }
    fun readGuidelines(text: String) =
        Guidelines.parse(text, shop.category, { Prefs.presets(ctx, it) }, { Prefs.timingRules(ctx, it) })
    LaunchedEffect(incomingGuidelines) {
        if (incomingGuidelines != null) { review = readGuidelines(incomingGuidelines); onGuidelinesTaken() }
    }
    var editTs by remember { mutableLongStateOf(0L) }
    var deletingPhoto by remember { mutableStateOf<Photo?>(null) }
    var photoAccess by remember { mutableStateOf(hasPhotoAccess(ctx)) }
    val askPhotos = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        photoAccess = hasPhotoAccess(ctx); tick++
    }
    // Back from the camera, the widget or Settings: re-check photo permission and reload notes and photos.
    val resumes = appResumes.intValue
    LaunchedEffect(resumes) { photoAccess = hasPhotoAccess(ctx); tick++ }
    val photos = remember(tick, photoAccess) { shopPhotos(ctx, shop.id, notes) }
    // "Quick buttons" opens the same pop-up as the Quick note widget. The pop-up is see-through, so this screen never
    // leaves (appResumes doesn't change); the notes and ticks are reloaded when the pop-up closes instead.
    val quickButtons = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { tick++ }
    // Wait alerts need permission to notify (Android 13+). Ask when opening an unfinished shop whose timings
    // have targets, so it's clear why. Android stops showing the popup after two "Don't allow"s; then it's
    // Settings > Apps > Notes > Notifications.
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(shop.id) {
        if (!shop.done && !WaitAlerts.canNotify(ctx) && WaitAlerts.hasTargets(ctx, shop))
            askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    // A completed shop should own all its photos; catch any that appeared or became readable after completing.
    LaunchedEffect(shop.done, photos) {
        if (shop.done && photos.any { it.file == null }) PhotoStore.saveShop(ctx, shop.id, notes) { tick++ }
    }
    // Notes and photos together, in time order.
    val timeline: List<Any> = remember(notes, photos) {
        (notes.map { it.ts to it } + photos.map { it.ts to it }).sortedBy { it.first }.map { it.second }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Text(shop.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { renameText = shop.name; renaming = true }) { Text("Rename") }
        }
        CategoryPicker(shop.category, onCategoryChanged)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onSetActive, enabled = !active) { Text(if (active) "Active" else "Make active") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { share(ctx, "Export", db.exportText(shop), photos) }) { Text("Export") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { showTimings = true }, Modifier.weight(1f)) {
                Text(if (shop.done) "Completed · view timings" else "Complete shop")
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { showReport = true }) { Text("Report") }
        }
        reportDue(shop, notes)?.let {
            Text("Report due by $it", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)
        }
        Retention.deleteDate(shop)?.let {
            Text("Deletes automatically on $it", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall)
        }
        // Visit date and address put the shop on a day's route in Mileage.
        TextButton(onClick = { editingVisit = true }, contentPadding = PaddingValues(0.dp)) {
            Text(visitLine(shop) ?: "Set visit date & address (for mileage)", style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // The pop-up saves to the active shop, so this shop becomes the active one first.
        if (!shop.done) Button(onClick = {
            hideKeyboard()
            if (!active) onSetActive()
            quickButtons.launch(Intent(ctx, QuickNoteActivity::class.java))
        }, Modifier.fillMaxWidth()) { Text("Quick buttons") }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // The keyboard's Enter key adds the note (and closes the keyboard), same as the Add button.
            OutlinedTextField(
                draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Add note") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { addDraft() })
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { addDraft() }) { Text("Add") }
        }
        if (!photoAccess) {
            TextButton(onClick = { askPhotos.launch(photoPermissions()) }) { Text("Show Timestamp Camera photos") }
        }
        LazyColumn {
            guidelinesItems(
                guideItems, guidesOpen, questionsOpen,
                onExpand = { guidesOpen = !guidesOpen }, onQuestions = { questionsOpen = !questionsOpen },
                onTick = { i, done -> db.setItemDone(i.id, done); tick++ },
                onAnswer = { i, a -> db.setItemAnswer(i.id, a); tick++ },
                onPaste = { pasting = true }, onSetup = { editingSetup = true }
            )
            items(timeline) { item ->
                when (item) {
                    is Note -> Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {
                        editing = item; editText = item.text; editTs = item.ts
                    }) {
                        Column(Modifier.padding(12.dp)) {
                            Text(fmt(item.ts), style = MaterialTheme.typography.labelSmall)
                            Text(item.text)
                        }
                    }
                    is Photo -> Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { viewPhoto(ctx, item) }) {
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Thumb(item)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(fmt(item.ts), style = MaterialTheme.typography.labelSmall)
                                Text("Photo", style = MaterialTheme.typography.bodyMedium)
                                // Tells the user whether the camera copy can be deleted yet.
                                Text(if (item.file != null) "Saved in app" else "In camera folder (saved when completed)",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = { deletingPhoto = item }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }

    fun shopTimings() = computeTimings(notes, parseRules(rulesFor(ctx, shop))) + foodItemTimings(notes)
    if (pasting) PasteGuidelinesDialog(ctx, onRead = { review = readGuidelines(it); pasting = false }, onDismiss = { pasting = false })
    review?.let { p ->
        ReviewGuidelinesDialog(p, shop, replacing = guideItems.isNotEmpty(), onDismiss = { review = null }, onSave = { r ->
            db.replaceItems(shop.id, r.items)
            db.setSetup(shop.id, r.buttons.ifBlank { null }, r.timings.ifBlank { null }, r.dueHours)
            r.rename?.let { db.renameShop(shop.id, it) }
            r.category?.let { db.setCategory(shop.id, it) }
            review = null; tick++; onReload()
        })
    }
    if (editingVisit) VisitDialog(shop, guideItems, db, onDone = { editingVisit = false; onReload() })
    if (editingSetup) ShopSetupDialog(ctx, shop, onDismiss = { editingSetup = false }, onSave = { b, t ->
        db.setSetup(shop.id, b?.ifBlank { null }, t?.ifBlank { null }, shop.dueHours)
        editingSetup = false; onReload()
    })
    if (showReport) {
        val report = remember(notes, photos, shop, guideItems) { reportText(shop, notes, shopTimings(), photos.size, guideItems) }
        AlertDialog(
            onDismissRequest = { showReport = false },
            title = { Text("Report") },
            text = {
                // Long-press to select part of it, or Copy for all of it.
                SelectionContainer {
                    Text(report, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        ctx.getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Report", report))
                        Toast.makeText(ctx, "Report copied", Toast.LENGTH_SHORT).show()
                    }) { Text("Copy") }
                    TextButton(onClick = { share(ctx, "Report", report, photos) }) { Text("Share") }
                }
            },
            dismissButton = { TextButton(onClick = { showReport = false }) { Text("Close") } }
        )
    }
    if (showTimings) {
        val timings = remember(tick, shop.category) { shopTimings() }
        AlertDialog(
            onDismissRequest = { showTimings = false },
            title = { Text(if (shop.done) "Timings" else "Complete shop?") },
            text = {
                LazyColumn {
                    // Before you go: what's still unticked and how many photos are missing, while you can still fix it.
                    val checks = guideItems.filter { it.kind == "check" }
                    val left = checks.filter { !it.done }
                    val required = photosRequired(guideItems)
                    if (!shop.done && (checks.isNotEmpty() || required != null)) {
                        item { Text("Before you go", style = MaterialTheme.typography.titleSmall) }
                        if (checks.isNotEmpty()) item {
                            Text(if (left.isEmpty()) "✓ Checklist done" else "Not ticked yet (${left.size}):",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (left.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        }
                        items(left, key = { "left${it.id}" }) { i -> TickRow(i) { item, d -> db.setItemDone(item.id, d); tick++ } }
                        if (required != null) item {
                            val ok = photos.size >= required
                            Text((if (ok) "✓ " else "") + "Photos: ${photos.size} of $required required",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        }
                        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    }
                    item {
                        Text(
                            when (val date = Retention.deleteDate(shop)) {
                                null -> "Completing starts a ${Retention.KEEP_DAYS}-day timer. After that, this shop, " +
                                    "its notes and its photos (Shop Photo Gallery copies too) are deleted automatically. " +
                                    "Timestamp Camera photos are not touched."
                                else -> "This shop is deleted automatically on $date. Reopening doesn't change that."
                            },
                            Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (timings.isEmpty()) item { Text("No timing rules for ${shop.category.name}. Add some with Edit timings in Settings.") }
                    items(timings) { t ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(t.label, style = MaterialTheme.typography.labelLarge)
                            Text(describe(t), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                if (shop.done) TextButton(onClick = { onDoneChanged(false); showTimings = false }) { Text("Reopen") }
                else TextButton(onClick = {
                    onDoneChanged(true); showTimings = false
                    PhotoStore.saveShop(ctx, shop.id, notes) { tick++ }
                }) { Text("Complete") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        share(ctx, "Share", db.exportText(shop) + "\n\n" + timingsText(timings), photos)
                    }) { Text("Share") }
                    TextButton(onClick = { showTimings = false }) { Text("Close") }
                }
            }
        )
    }
    editing?.let { n ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit note") },
            text = {
                Column {
                    OutlinedTextField(
                        editText, { editText = it }, Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { hideKeyboard() })
                    )
                    Text(
                        "Time: ${fmt(editTs)}" + if (editTs != n.ts) "  (was ${fmt(n.ts)})" else "",
                        Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge
                    )
                    TimeNudges { editTs += it }
                }
            },
            confirmButton = { TextButton(onClick = { db.updateNote(n.id, editText.trim(), editTs); editing = null; tick++ }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { db.deleteNote(n.id); editing = null; tick++ }) { Text("Delete note") } }
        )
    }
    // Approval for deleting a Shop Photo picture's Gallery copy the app no longer owns (after a reinstall).
    val askDeleteGallery = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode != android.app.Activity.RESULT_OK)
            Toast.makeText(ctx, "Removed from the shop; the copy in your photo album was kept", Toast.LENGTH_LONG).show()
    }
    deletingPhoto?.let { p ->
        val inGallery = remember(p) { PhotoStore.hasGalleryCopy(ctx, p) }
        AlertDialog(
            onDismissRequest = { deletingPhoto = null },
            title = { Text("Delete this photo from the shop?") },
            text = {
                Text(
                    if (inGallery) "It won't show here or be exported, and it's also deleted from your photo album."
                    else "It won't show here or be exported. The original in your camera folder is not touched."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val needOk = PhotoStore.remove(ctx, shop.id, p)
                    deletingPhoto = null; tick++
                    if (needOk != null) askDeleteGallery.launch(
                        IntentSenderRequest.Builder(MediaStore.createDeleteRequest(ctx.contentResolver, listOf(needOk)).intentSender).build()
                    )
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deletingPhoto = null }) { Text("Cancel") } }
        )
    }
    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename shop") },
            text = {
                OutlinedTextField(renameText, { renameText = it }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { hideKeyboard() }))
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = renameText.trim()
                    if (n.isNotEmpty()) { db.renameShop(shop.id, n); onRenamed(n) }
                    renaming = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } }
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this shop, all its notes and its photos?") },
            text = { Text("Shop Photo pictures are deleted from the app and the Gallery. " +
                "Timestamp Camera photos in your camera folder are not touched.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

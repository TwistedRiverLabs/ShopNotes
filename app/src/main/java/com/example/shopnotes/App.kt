package com.example.shopnotes

import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The unlocked app: the shop list, and which screen or dialog is open. Everything the screens share
 * (open shop, active shop, tick) lives here.
 */
@Composable
fun App(
    restoreUri: Uri?, onSaveBackup: (CharArray) -> Unit, onPickBackup: () -> Unit, onRestoreHandled: () -> Unit,
    sharedText: String?, onSharedHandled: () -> Unit,
    allowScreenshots: Boolean, onAllowScreenshots: (Boolean) -> Unit,
    lockOn: Boolean, onLockOn: (Boolean) -> Unit
) {
    val ctx = LocalContext.current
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
        if (exporting) ExportDialog(onSave = onSaveBackup, onClose = { exporting = false })
        if (restoreUri != null) RestoreDialog(restoreUri, db, scope, onClose = onRestoreHandled, onRestored = {
            if (db.shop(active) == null) { Prefs.setActive(ctx, -1L); active = -1L }
            label = Prefs.label(ctx)
            NoteWidget().updateAll(ctx)
            tick++
        })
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

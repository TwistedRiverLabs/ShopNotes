package com.example.shopnotes

import android.content.Intent
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** One shop: its notes and photos in time order, guidelines, report and the Complete shop check. */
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

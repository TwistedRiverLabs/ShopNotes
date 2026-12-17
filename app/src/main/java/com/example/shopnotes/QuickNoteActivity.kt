package com.example.shopnotes

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// Choices for logging something that happened a little earlier.
private val AGO = listOf("Now" to 0L, "1m ago" to 60_000L, "2m ago" to 120_000L, "5m ago" to 300_000L)

// How long after saving the pop-up offers Undo.
private const val UNDO_MS = 60_000L

class QuickNoteActivity : ComponentActivity() {
    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val db = Db(this)
        val activeShop = db.shop(Prefs.activeId(this))
        // The shop's own buttons from its guidelines, else its category's.
        val presets = activeShop?.let { buttonsFor(this, it) } ?: Prefs.presets(this, Category.Restaurant)
        val notes = activeShop?.let { db.notes(it.id) }.orEmpty()
        val rules = activeShop?.let { parseRules(rulesFor(this, it)) }.orEmpty()
        // Used one-time buttons are hidden, arrival buttons show only while something is on order,
        // and the next step comes first (see QuickButtons.kt).
        val (buttons, next) = visibleButtons(presets, notes, rules)
        // Waits that have started but not finished, e.g. drinks ordered but not yet arrived.
        val open = computeTimings(notes, rules).filter { it.start != null && it.end == null }
        val last = notes.maxByOrNull { it.ts }
        // The note saved from this pop-up in the last minute, if it's still there, so it can be undone.
        val undo = Prefs.lastSaved(this)?.takeIf { (id, at) ->
            System.currentTimeMillis() - at < UNDO_MS && notes.any { it.id == id }
        }?.let { (id, _) -> notes.first { it.id == id } }
        // The shop's checklist from its guidelines, ticked right from the pop-up.
        val checklist = activeShop?.let { s -> db.items(s.id).filter { it.kind == "check" } }.orEmpty()
        // Food Arrived offers the shop's required items (from its guidelines) when it has any.
        val foodItems = Guidelines.foodItems(checklist.map { it.text }).all.ifEmpty { FOOD_ITEMS }
        setContent {
            AppTheme {
                var text by remember { mutableStateOf("") }
                var ago by remember { mutableLongStateOf(0L) }
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                val focus = remember { FocusRequester() }
                // No auto-focus: the keyboard stays down so the quick buttons are visible. Tap Note to type.
                LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }

                // A staff button (Server, Bartender) opens a few steps to describe the person instead of saving at once.
                var staffRole by remember { mutableStateOf<String?>(null) }
                var staffTs by remember { mutableLongStateOf(0L) }
                // "Food Arrived" opens a list of items (Main, Salad...) to pick from.
                var foodLabel by remember { mutableStateOf<String?>(null) }
                var foodTs by remember { mutableLongStateOf(0L) }

                fun save(note: String, ts: Long = System.currentTimeMillis() - ago) {
                    val t = note.trim()
                    if (t.isEmpty()) { finish(); return }
                    if (activeShop == null || db.shopName(activeShop.id) == null) {
                        Toast.makeText(this, "No active shop", Toast.LENGTH_SHORT).show()
                    } else {
                        val id = db.addNote(activeShop.id, t, ts)
                        // Tick checklist lines this note completes ("Ordered Dessert" -> "Must order a dessert").
                        val ticked = checklistTicks(t, presets, checklist)
                        ticked.forEach { db.setItemDone(it.id, true) }
                        if (ticked.isNotEmpty()) Toast.makeText(this,
                            "Ticked: " + ticked.joinToString("; ") { it.text }, Toast.LENGTH_SHORT).show()
                        Prefs.setLastSaved(this, id, ticked.map { it.id })
                    }
                    finish()
                }

                // Deletes the note just saved, unticks what it ticked, and reopens the pop-up so its button is back.
                fun undoLast(n: Note) {
                    db.deleteNote(n.id)
                    Prefs.lastTicked(this@QuickNoteActivity).forEach { db.setItemDone(it, false) }
                    Prefs.clearLastSaved(this@QuickNoteActivity)
                    Toast.makeText(this@QuickNoteActivity, "Removed: ${n.text}", Toast.LENGTH_SHORT).show()
                    recreate()
                }

                Box(
                    Modifier.fillMaxSize().background(Color(0x66000000))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finish() },
                    contentAlignment = Alignment.TopCenter
                ) {
                    Surface(
                        Modifier.safeDrawingPadding().padding(16.dp).fillMaxWidth()
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                        shape = MaterialTheme.shapes.large, tonalElevation = 6.dp
                    ) {
                        val role = staffRole
                        val food = foodLabel
                        if (role != null) StaffSteps(
                            role = role, initialName = text.trim(),
                            onSave = { save(it, staffTs) }, onCancel = { staffRole = null }
                        ) else if (food != null) FoodPicker(
                            label = food, items = foodItems, initialOther = text.trim(),
                            onSave = { save(it, foodTs) }, onCancel = { foodLabel = null }
                        ) else Column(Modifier.padding(12.dp)) {
                            Text(activeShop?.name ?: "No active shop", style = MaterialTheme.typography.titleSmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (undo != null) {
                                // Just saved: offer Undo instead of the plain "Last:" line.
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Saved: ${undo.text}", Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    TextButton(onClick = { undoLast(undo) }) { Text("Undo") }
                                }
                            } else if (last != null) {
                                Text("Last: ${last.text} · ${duration(now - last.ts)} ago",
                                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            open.forEach { t ->
                                // With a target: "Entree: 9m 12s of 14m", in red once it's over a "within" target.
                                val waited = now - t.start!!.ts
                                val tg = t.target
                                val over = tg != null && tg.op == "<=" && !tg.met(waited)
                                Text(
                                    when {
                                        tg == null -> "${t.label}: waiting ${duration(waited)}"
                                        tg.op == "<=" -> "${t.label}: ${duration(waited)} of ${tg.short}" + if (over) " · over" else ""
                                        else -> "${t.label}: ${duration(waited)} of ${tg.short} minimum" + if (tg.met(waited)) " ✓" else ""
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                )
                            }
                            if (checklist.isNotEmpty()) Checklist(db, checklist)
                            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = text, onValueChange = { text = it },
                                    modifier = Modifier.weight(1f).focusRequester(focus),
                                    placeholder = { Text("Note") },
                                    // Enter saves, like the Save button.
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { save(text) })
                                )
                                Spacer(Modifier.width(8.dp))
                                Button(onClick = { save(text) }) { Text("Save") }
                            }
                            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AGO.forEach { (label, ms) ->
                                    FilterChip(selected = ago == ms, onClick = { ago = ms }, label = { Text(label) })
                                }
                            }
                            if (buttons.isNotEmpty()) {
                                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    buttons.forEach { p ->
                                        // One tap saves the button text; anything typed is added after it.
                                        SuggestionChip(
                                            onClick = {
                                                if (p.trim().lowercase() in STAFF_ROLES) {
                                                    // The note keeps the time the button was tapped, not when the steps finish.
                                                    staffTs = System.currentTimeMillis() - ago; staffRole = p.trim()
                                                } else if (p.trim().equals("food arrived", ignoreCase = true)) {
                                                    // Same idea: the time is when Food Arrived was tapped.
                                                    foodTs = System.currentTimeMillis() - ago; foodLabel = p.trim()
                                                } else save(if (text.isBlank()) p else "$p: ${text.trim()}")
                                            },
                                            label = { Text(p) },
                                            // The next step stands out.
                                            colors = if (p == next) SuggestionChipDefaults.suggestionChipColors(
                                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                labelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                            ) else SuggestionChipDefaults.suggestionChipColors()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Pick one or more items that just arrived, and optionally type one that isn't a button.
 * Saves e.g. "Food Arrived: Main, Salad, Soup", or just "Food Arrived" if nothing is picked.
 * Anything typed before tapping Food Arrived starts out in the "Other item" box.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoodPicker(label: String, items: List<String>, initialOther: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var picked by remember { mutableStateOf(listOf<String>()) }
    var other by remember { mutableStateOf(initialOther) }
    Column(Modifier.padding(12.dp)) {
        Text("$label · what came out?", style = MaterialTheme.typography.titleSmall)
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { f ->
                FilterChip(
                    selected = f in picked,
                    onClick = { picked = if (f in picked) picked - f else picked + f },
                    label = { Text(f) }
                )
            }
        }
        val hideKeyboard = rememberHideKeyboard()
        OutlinedTextField(
            other, { other = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text("Other item (optional)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { hideKeyboard() })
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Spacer(Modifier.weight(1f))
            Button(onClick = {
                // Buttons in menu order (whatever order they were tapped in), then the typed item.
                val chosen = items.filter { it in picked } + listOf(other.trim()).filter { it.isNotEmpty() }
                onSave(if (chosen.isEmpty()) label else "$label: ${chosen.joinToString(", ")}")
            }) { Text("Save") }
        }
    }
}

/**
 * The checklist, folded to one line ("Checklist: 3 left") until tapped. Ticks are saved at once, so they show
 * in the app too. Undone items come first.
 */
@Composable
private fun Checklist(db: Db, items: List<ShopItem>) {
    var open by remember { mutableStateOf(false) }
    val done = remember { mutableStateMapOf<Long, Boolean>().apply { items.forEach { put(it.id, it.done) } } }
    val left = items.count { done[it.id] != true }
    TextButton(onClick = { open = !open }, contentPadding = PaddingValues(0.dp)) {
        Text(if (left == 0) "Checklist: all done ✓" else "Checklist: $left left" + if (open) "" else " (tap)")
    }
    if (open) Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
        items.sortedBy { done[it.id] == true }.forEach { i ->
            Row(Modifier.fillMaxWidth().clickable {
                val v = done[i.id] != true; done[i.id] = v; db.setItemDone(i.id, v)
            }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = done[i.id] == true, onCheckedChange = { v -> done[i.id] = v; db.setItemDone(i.id, v) })
                Text(i.text, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}


private val NAME_SOURCES = listOf("name tag", "introduced", "on check", "overheard")

// Descriptor choices. Within a single-choice group, picking one clears the others.
private class DescGroup(val options: List<String>, val single: Boolean)
private val DESCRIPTORS = listOf(
    DescGroup(listOf("Male", "Female"), single = true),
    DescGroup(listOf("Teens", "20s", "30s", "40s", "50s+"), single = true),
    DescGroup(listOf("Under 5'4\"", "5'4\"-5'8\"", "5'8\"-6'0\"", "Over 6'0\""), single = true),
    DescGroup(listOf("Blonde", "Brown hair", "Black hair", "Red hair", "Gray hair"), single = true),
    DescGroup(listOf("Short hair", "Long hair", "Bald"), single = true),
    DescGroup(listOf("Glasses", "Beard", "Tattoos", "Piercings"), single = false),
)

/**
 * Three steps: name (and how you learned it), then descriptors, then anything else. Saves e.g.
 * "Server: Sarah (name tag) · Female, 30s, 5'4"-5'8", Blonde, Long hair, Glasses · rose tattoo on left wrist".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StaffSteps(role: String, initialName: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var step by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(initialName) }
    var source by remember { mutableStateOf<String?>(null) } // how the name was learned
    var picked by remember { mutableStateOf(listOf<String>()) }
    var extra by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val hideKeyboard = rememberHideKeyboard()
    LaunchedEffect(step) { if (step != 1) runCatching { focus.requestFocus() } else hideKeyboard() }

    fun finish() {
        // Keep the descriptors in the order they are shown, whatever order they were tapped in.
        val order = DESCRIPTORS.flatMap { it.options }
        val desc = picked.sortedBy { order.indexOf(it) }.joinToString(", ")
        val who = name.trim().let { n -> if (n.isNotEmpty() && source != null) "$n ($source)" else n }
        val body = listOf(who, desc, extra.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
        onSave(if (body.isEmpty()) role else "$role: $body")
    }

    Column(Modifier.padding(12.dp)) {
        Text("$role · step ${step + 1} of 3", style = MaterialTheme.typography.titleSmall)
        when (step) {
            0 -> Column {
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(focus),
                    label = { Text("Name") }, singleLine = true,
                    // Enter goes to the descriptors (no typing there, so the keyboard goes away).
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { hideKeyboard(); step = 1 })
                )
                // Many companies want to know how you learned the name.
                FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NAME_SOURCES.forEach { o ->
                        FilterChip(selected = source == o, onClick = { source = if (source == o) null else o }, label = { Text(o) })
                    }
                }
            }
            1 -> DESCRIPTORS.forEachIndexed { i, g ->
                // A thin line between groups (gender, age, hair colour, hair length, other).
                if (i > 0) HorizontalDivider(Modifier.padding(top = 4.dp), thickness = 0.5.dp)
                FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    g.options.forEach { o ->
                        FilterChip(
                            selected = o in picked,
                            onClick = {
                                picked = when {
                                    o in picked -> picked - o
                                    g.single -> picked.filterNot { it in g.options } + o
                                    else -> picked + o
                                }
                            },
                            label = { Text(o) }
                        )
                    }
                }
            }
            else -> OutlinedTextField(
                extra, { extra = it }, Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(focus),
                label = { Text("Anything else (tattoo details, uniform, accent…)") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish() })
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { if (step == 0) onCancel() else step-- }) { Text(if (step == 0) "Cancel" else "Back") }
            Spacer(Modifier.weight(1f))
            if (step < 2) {
                TextButton(onClick = { finish() }) { Text("Save now") }
                Button(onClick = { step++ }) { Text("Next") }
            } else Button(onClick = { finish() }) { Text("Save") }
        }
    }
}

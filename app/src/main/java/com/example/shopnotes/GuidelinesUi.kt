package com.example.shopnotes

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* Screens for a shop's guidelines: paste, review what the parser found, tick the checklist, edit buttons/timings. */

private fun sortLines(text: String) =
    inVisitOrder(text.lines().map { it.trim() }.filter { it.isNotEmpty() }).joinToString("\n")

/** "Photos required: 6" from the guidelines' details, or null. */
fun photosRequired(items: List<ShopItem>): Int? = items.firstNotNullOfOrNull {
    Regex("^Photos required: (\\d+)").find(it.text)?.groupValues?.get(1)?.toIntOrNull()
}

/** When the report is due: the last note plus the guidelines' hours, or null if there's no due time. */
fun reportDue(shop: Shop, notes: List<Note>): String? {
    val h = shop.dueHours ?: return null
    val last = notes.maxOfOrNull { it.ts } ?: return null
    return SimpleDateFormat("EEE h:mm a", Locale.getDefault()).format(Date(last + h * 3_600_000L))
}

/** The shop's guidelines at the top of its timeline: details, then the checklist, then the form questions. */
fun LazyListScope.guidelinesItems(
    items: List<ShopItem>, expanded: Boolean, questionsOpen: Boolean,
    onExpand: () -> Unit, onQuestions: () -> Unit, onTick: (ShopItem, Boolean) -> Unit,
    onAnswer: (ShopItem, String?) -> Unit,
    onPaste: () -> Unit, onSetup: () -> Unit,
) {
    if (items.isEmpty()) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onPaste) { Text("Add guidelines") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onSetup) { Text("Buttons & timings") }
            }
        }
        return
    }
    val details = items.filter { it.kind == "detail" }
    val checks = items.filter { it.kind == "check" }
    val questions = items.filter { it.kind == "question" }
    item {
        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onExpand() }) {
            Column(Modifier.padding(12.dp)) {
                Text("Guidelines · ${checks.count { it.done }}/${checks.size} done" + if (expanded) "" else "  (tap to open)",
                    style = MaterialTheme.typography.titleSmall)
                if (expanded) Row {
                    TextButton(onClick = onPaste) { Text("Paste again") }
                    TextButton(onClick = onSetup) { Text("Buttons & timings") }
                }
            }
        }
    }
    if (!expanded) return
    items(details) { d -> Text(d.text, Modifier.padding(horizontal = 12.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall) }
    // Like GROUP BY section: a small heading each time the section changes.
    checks.forEachIndexed { i, c ->
        if (c.section.isNotEmpty() && (i == 0 || checks[i - 1].section != c.section)) item {
            Text(c.section, Modifier.padding(top = 8.dp, start = 4.dp), style = MaterialTheme.typography.labelLarge)
        }
        item(key = "check${c.id}") { TickRow(c, onTick) }
    }
    if (questions.isNotEmpty()) {
        item {
            TextButton(onClick = onQuestions) {
                Text((if (questionsOpen) "Hide" else "Show") +
                    " form questions (${questions.count { it.answer != null }}/${questions.size} answered)")
            }
        }
        if (questionsOpen) questions.forEachIndexed { i, q ->
            if (q.section.isNotEmpty() && (i == 0 || questions[i - 1].section != q.section)) item {
                Text(q.section, Modifier.padding(top = 8.dp, start = 4.dp), style = MaterialTheme.typography.labelLarge)
            }
            item(key = "q${q.id}") { QuestionRow(q, onAnswer) }
        }
    }
    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
}

@Composable
fun TickRow(i: ShopItem, onTick: (ShopItem, Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onTick(i, !i.done) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = i.done, onCheckedChange = { onTick(i, it) })
        Text(i.text, style = MaterialTheme.typography.bodySmall)
    }
}

/** A form question with Yes / No / N/A buttons. Tapping the chosen answer again clears it. */
@Composable
fun QuestionRow(q: ShopItem, onAnswer: (ShopItem, String?) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp)) {
        Text(q.text, style = MaterialTheme.typography.bodySmall)
        Row {
            ANSWERS.forEach { a ->
                FilterChip(
                    selected = q.answer == a,
                    onClick = { onAnswer(q, if (q.answer == a) null else a) },
                    label = { Text(a) },
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
        }
    }
}

/** Paste the guidelines page's text (select all in the browser, copy, then paste here). */
@Composable
fun PasteGuidelinesDialog(ctx: Context, onRead: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add guidelines") },
        text = {
            Column {
                Text("Open the shop's guidelines link, select all the text and copy it, then paste it here. " +
                    "Or use Share → Notes from the browser.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    val clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip
                    text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                }) { Text("Paste from clipboard") }
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 4, maxLines = 8,
                    placeholder = { Text("Guidelines text") })
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onRead(text) }) { Text("Read") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** What the user kept on the review screen. */
class ReviewResult(
    val items: List<ShopItem>, val buttons: String, val timings: String, val dueHours: Int?,
    val rename: String?, val category: Category?,
)

/** Everything the parser found, each with a tick box, plus editable buttons and timings. Nothing is saved until Save. */
@Composable
fun ReviewGuidelinesDialog(p: ParsedGuidelines, shop: Shop, replacing: Boolean, onSave: (ReviewResult) -> Unit, onDismiss: () -> Unit) {
    val details = remember(p) { p.details.map { mutableStateOf(true) } }
    val checks = remember(p) { p.checks.map { mutableStateOf(it.selected) } }
    var keepQuestions by remember(p) { mutableStateOf(true) }
    var rename by remember(p) { mutableStateOf(false) }
    var recategorize by remember(p) { mutableStateOf(p.category != null && p.category != shop.category) }
    var buttons by remember(p) { mutableStateOf(p.buttons.joinToString("\n")) }
    var timings by remember(p) { mutableStateOf(p.timings) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.padding(16.dp)) {
                Text("Review guidelines", style = MaterialTheme.typography.titleLarge)
                Text((if (replacing) "Replaces this shop's current guidelines and their ticks. " else "") +
                    "Untick anything you don't want.", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    if (p.name != null && p.name != shop.name) item { CheckLine("Rename shop to \"${p.name}\"", rename) { rename = it } }
                    if (p.category != null && p.category != shop.category) item {
                        CheckLine("Change category to ${p.category.name}", recategorize) { recategorize = it }
                    }
                    if (p.details.isNotEmpty()) item { Heading("Details") }
                    items(p.details.indices.toList()) { i -> CheckLine(p.details[i], details[i].value) { details[i].value = it } }
                    if (p.checks.isNotEmpty()) item { Heading("Checklist (${checks.count { it.value }} of ${p.checks.size})") }
                    p.checks.forEachIndexed { i, c ->
                        if (c.section.isNotEmpty() && (i == 0 || p.checks[i - 1].section != c.section)) item {
                            Text(c.section, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium)
                        }
                        item { CheckLine(c.text, checks[i].value) { checks[i].value = it } }
                    }
                    if (p.questions.isNotEmpty()) item {
                        Heading("Form questions")
                        CheckLine("Keep the form's ${p.questions.size} yes/no questions as things to watch for", keepQuestions) { keepQuestions = it }
                    }
                    item {
                        Heading("Quick buttons for this shop (one per line)")
                        OutlinedTextField(buttons, { buttons = it }, Modifier.fillMaxWidth(), minLines = 3)
                        TextButton(onClick = { buttons = sortLines(buttons) }) { Text("Sort in visit order") }
                        Heading("Timings for this shop")
                        Text("Label: start -> end, with an optional target: <= 5m or >= 20m",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(timings, { timings = it }, Modifier.fillMaxWidth(), minLines = 3)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = {
                        val kept = p.details.filterIndexed { i, _ -> details[i].value }.map { ShopItem(0, shop.id, "detail", "", it) } +
                            p.checks.filterIndexed { i, _ -> checks[i].value }.map { ShopItem(0, shop.id, "check", it.section, it.text) } +
                            (if (keepQuestions) p.questions.map { ShopItem(0, shop.id, "question", it.section, it.text) } else emptyList())
                        onSave(ReviewResult(
                            kept, buttons, timings, p.dueHours,
                            if (rename) p.name else null, if (recategorize) p.category else null
                        ))
                    }) { Text("Save") }
                }
            }
        }
    }
}

@Composable
private fun Heading(t: String) =
    Text(t, Modifier.padding(top = 12.dp, bottom = 2.dp), style = MaterialTheme.typography.titleSmall)

@Composable
private fun CheckLine(t: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(t, style = MaterialTheme.typography.bodySmall)
    }
}

/** Edit this shop's own quick buttons and timings, or go back to the category's. */
@Composable
fun ShopSetupDialog(ctx: Context, shop: Shop, onSave: (buttons: String?, timings: String?) -> Unit, onDismiss: () -> Unit) {
    var buttons by remember { mutableStateOf(buttonsFor(ctx, shop).joinToString("\n")) }
    var timings by remember { mutableStateOf(rulesFor(ctx, shop)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Buttons & timings for this shop") },
        text = {
            LazyColumn {
                item {
                    Text(if (shop.buttons == null && shop.timings == null) "Using the ${shop.category.name} defaults. " +
                        "Changes here apply to this shop only." else "This shop has its own buttons and timings.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Quick buttons (one per line)", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(buttons, { buttons = it }, Modifier.fillMaxWidth(), minLines = 3)
                    TextButton(onClick = { buttons = sortLines(buttons) }) { Text("Sort in visit order") }
                    Text("Timings  (Label: start -> end, optional <= 5m or >= 20m)", Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(timings, { timings = it }, Modifier.fillMaxWidth(), minLines = 3)
                    TextButton(onClick = { onSave(null, null) }) { Text("Use ${shop.category.name} defaults") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(buttons, timings) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

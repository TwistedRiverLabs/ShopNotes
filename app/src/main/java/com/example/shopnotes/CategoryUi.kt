package com.example.shopnotes

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryPicker(selected: Category, onSelect: (Category) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Category.entries.forEach { c ->
            FilterChip(selected = c == selected, onClick = { onSelect(c) }, label = { Text(c.name) })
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

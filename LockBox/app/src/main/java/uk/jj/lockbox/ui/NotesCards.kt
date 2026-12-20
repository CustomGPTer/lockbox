// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import uk.jj.lockbox.Clip
import uk.jj.lockbox.LockManager
import uk.jj.lockbox.crypto.Rng
import uk.jj.lockbox.vault.VCard
import uk.jj.lockbox.vault.VField
import uk.jj.lockbox.vault.VNote
import uk.jj.lockbox.vault.VaultStore

@Composable
private fun Empty(icon: ImageVector, text: String) {
    Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
fun NotesScreen(store: VaultStore) {
    val idx by store.index.collectAsState()
    val notes = remember(idx) { idx.notes.sortedByDescending { it.modified } }
    Page("Notes", floating = {
        FloatingActionButton(onClick = { AppState.push(Screen.NoteEdit(null)) }, containerColor = MaterialTheme.colorScheme.primary, contentColor = Color.White) { Icon(Icons.Rounded.Add, "New note") }
    }) { pad ->
        if (notes.isEmpty()) Box(Modifier.padding(pad)) { Empty(Icons.Rounded.StickyNote2, "No notes yet. Tap + to write one. Notes are encrypted like everything else here.") }
        else LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            items(notes, key = { it.id }) { n ->
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).clip(RoundedCornerShape(22.dp)).clickable { AppState.push(Screen.NoteEdit(n.id)) },
                    shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(n.title.ifBlank { "Untitled" }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (n.body.isNotBlank()) Text(n.body, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fmtDate(n.modified), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun NoteEditScreen(store: VaultStore, id: String?) {
    val ctx = LocalContext.current
    val existing = remember(id) { store.index.value.notes.firstOrNull { it.id == id } }
    var noteId by remember { mutableStateOf(existing?.id) }
    var title by remember { mutableStateOf(existing?.title ?: "") }
    var body by remember { mutableStateOf(existing?.body ?: "") }
    var saved by remember { mutableStateOf((existing?.title ?: "") to (existing?.body ?: "")) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun save() {
        if (store.closed) return
        if (title == saved.first && body == saved.second) return
        if (noteId == null && title.isBlank() && body.isBlank()) return
        val now = System.currentTimeMillis()
        try {
            if (noteId == null) {
                val nid = Rng.id()
                store.update { it.copy(notes = it.notes + VNote(nid, title, body, now, now)) }
                noteId = nid
            } else {
                store.update { i -> i.copy(notes = i.notes.map { if (it.id == noteId) it.copy(title = title, body = body, modified = now) else it }) }
            }
            saved = title to body
        } catch (_: Exception) {
        }
    }
    // Saves a moment after you stop typing, so nothing is lost if the vault locks itself.
    LaunchedEffect(title, body) { delay(1200); save() }
    fun leave() { save(); AppState.pop() }
    BackHandler { leave() }

    Page(if (noteId == null) "New note" else "Note", onBack = { leave() }, actions = {
        IconButton(onClick = { Clip.copy(ctx, body) }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
        if (noteId != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Delete") }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().padding(horizontal = 16.dp)) {
            TextField(
                value = title, onValueChange = { title = it; LockManager.touch() }, placeholder = { Text("Title") }, singleLine = true,
                textStyle = MaterialTheme.typography.titleLarge,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            TextField(
                value = body, onValueChange = { body = it; LockManager.touch() }, placeholder = { Text("Write here") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
    if (confirmDelete) ConfirmDialog("Delete this note?", "This cannot be undone.", "Delete", danger = true, onDismiss = { confirmDelete = false }) {
        val nid = noteId
        store.update { i -> i.copy(notes = i.notes.filter { it.id != nid }) }
        saved = title to body
        noteId = null; title = ""; body = ""
        confirmDelete = false
        AppState.pop()
    }
}

val CARD_TYPES: List<Pair<String, List<VField>>> = listOf(
    "Login" to listOf(VField("Website or app", ""), VField("Username", ""), VField("Password", "", true), VField("Notes", "")),
    "Bank card" to listOf(VField("Name on card", ""), VField("Card number", "", true), VField("Expiry", ""), VField("Security code", "", true), VField("PIN", "", true)),
    "ID document" to listOf(VField("Document type", ""), VField("Number", "", true), VField("Name", ""), VField("Expires", "")),
    "Wi-Fi" to listOf(VField("Network name", ""), VField("Password", "", true)),
    "Other" to listOf(VField("Details", "")),
)

private fun cardIcon(type: String): ImageVector = when (type) {
    "Login" -> Icons.Rounded.Password
    "Bank card" -> Icons.Rounded.CreditCard
    "ID document" -> Icons.Rounded.Badge
    "Wi-Fi" -> Icons.Rounded.Wifi
    else -> Icons.Rounded.Description
}

@Composable
fun CardsScreen(store: VaultStore) {
    val idx by store.index.collectAsState()
    val cards = remember(idx) { idx.cards.sortedBy { it.title.lowercase() } }
    var pick by remember { mutableStateOf(false) }
    Page("Cards", floating = {
        FloatingActionButton(onClick = { pick = true }, containerColor = MaterialTheme.colorScheme.primary, contentColor = Color.White) { Icon(Icons.Rounded.Add, "New card") }
    }) { pad ->
        if (cards.isEmpty()) Box(Modifier.padding(pad)) { Empty(Icons.Rounded.CreditCard, "Keep logins, bank cards, ID details and Wi-Fi passwords here. Tap + to add one.") }
        else LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            items(cards, key = { it.id }) { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { AppState.push(Screen.CardEdit(c.id, c.type)) }.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconBubble(cardIcon(c.type), Color(0xFF5B7CFA), 46)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.title.ifBlank { c.type }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(c.type, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (pick) AlertDialog(
        onDismissRequest = { pick = false }, title = { Text("What kind?") },
        text = {
            Column {
                CARD_TYPES.forEach { (type, _) ->
                    SettingRow(cardIcon(type), type, onClick = { pick = false; AppState.push(Screen.CardEdit(null, type)) })
                }
            }
        },
        confirmButton = { TextButton(onClick = { pick = false }) { Text("Cancel") } },
    )
}

@Composable
fun CardEditScreen(store: VaultStore, id: String?, type: String) {
    val ctx = LocalContext.current
    val existing = remember(id) { store.index.value.cards.firstOrNull { it.id == id } }
    var title by remember { mutableStateOf(existing?.title ?: "") }
    val fields = remember { mutableStateListOf<VField>().apply { addAll(existing?.fields ?: CARD_TYPES.firstOrNull { it.first == type }?.second ?: emptyList()) } }
    val shown = remember { mutableStateListOf<Int>() }
    var dirty by remember { mutableStateOf(false) }
    var addField by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }

    fun save() {
        val now = System.currentTimeMillis()
        val clean = fields.toList()
        if (existing == null) store.update { it.copy(cards = it.cards + VCard(Rng.id(), type, title.ifBlank { type }, clean, now, now)) }
        else store.update { i -> i.copy(cards = i.cards.map { if (it.id == existing.id) it.copy(title = title.ifBlank { type }, fields = clean, modified = now) else it }) }
        AppState.pop()
    }
    fun leave() { if (dirty) confirmLeave = true else AppState.pop() }
    BackHandler { leave() }

    Page(if (existing == null) "New ${type.lowercase()}" else existing.title, onBack = { leave() }, actions = {
        if (existing != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Delete") }
        IconButton(onClick = { save() }) { Icon(Icons.Rounded.Check, "Save") }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            OutlinedTextField(
                value = title, onValueChange = { title = it; dirty = true; LockManager.touch() }, label = { Text("Name") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            fields.forEachIndexed { i, f ->
                val visible = !f.secret || i in shown
                OutlinedTextField(
                    value = f.value, onValueChange = { fields[i] = f.copy(value = it); dirty = true; LockManager.touch() },
                    label = { Text(f.label) }, singleLine = f.label != "Notes" && f.label != "Details",
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = !f.secret),
                    trailingIcon = {
                        Row {
                            if (f.secret) IconButton(onClick = { if (i in shown) shown.remove(i) else shown.add(i) }) {
                                Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Show or hide")
                            }
                            IconButton(onClick = { Clip.copy(ctx, f.value) }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
                            IconButton(onClick = { fields.removeAt(i); shown.clear(); dirty = true }) { Icon(Icons.Rounded.Close, "Remove") }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = { addField = true }) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text("Add a line") }
            Spacer(Modifier.height(10.dp))
            Text(
                "Copied text is wiped from the clipboard after a short time. You can change how long in Settings.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(80.dp))
        }
    }
    if (addField) {
        var label by remember { mutableStateOf("") }
        var secret by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { addField = false }, title = { Text("Add a line") },
            text = {
                Column {
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("What is it? e.g. Account number") }, singleLine = true)
                    Row(Modifier.fillMaxWidth().clickable { secret = !secret }.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = secret, onCheckedChange = { secret = it })
                        Text("Hide the value until tapped")
                    }
                }
            },
            confirmButton = { TextButton(enabled = label.isNotBlank(), onClick = { fields.add(VField(label.trim().take(40), "", secret)); dirty = true; addField = false }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { addField = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete && existing != null) ConfirmDialog("Delete this card?", "This cannot be undone.", "Delete", danger = true, onDismiss = { confirmDelete = false }) {
        store.update { i -> i.copy(cards = i.cards.filter { it.id != existing.id }) }
        confirmDelete = false
        AppState.pop()
    }
    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false }, title = { Text("Save changes?") },
        confirmButton = { TextButton(onClick = { confirmLeave = false; save() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { confirmLeave = false; AppState.pop() }) { Text("Discard") } },
    )
}

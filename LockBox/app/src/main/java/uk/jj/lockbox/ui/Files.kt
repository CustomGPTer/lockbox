// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

import uk.jj.lockbox.*
import uk.jj.lockbox.R

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.lockbox.LockManager
import uk.jj.lockbox.crypto.Rng
import uk.jj.lockbox.io.ImportReport
import uk.jj.lockbox.io.Importer
import uk.jj.lockbox.io.VaultProvider
import uk.jj.lockbox.io.humanSize
import uk.jj.lockbox.io.isPdf
import uk.jj.lockbox.io.isTextLike
import uk.jj.lockbox.sec.SecurityCheck
import uk.jj.lockbox.vault.Kind
import uk.jj.lockbox.vault.Prefs
import uk.jj.lockbox.vault.VFolder
import uk.jj.lockbox.vault.VItem
import uk.jj.lockbox.vault.Vault
import uk.jj.lockbox.vault.VaultIndex
import uk.jj.lockbox.vault.VaultStore

fun kindIcon(item: VItem): ImageVector = when {
    item.kind == Kind.PHOTO -> Icons.Rounded.Image
    item.kind == Kind.VIDEO -> Icons.Rounded.Videocam
    item.kind == Kind.AUDIO -> Icons.Rounded.MusicNote
    isPdf(item) -> Icons.Rounded.PictureAsPdf
    item.kind == Kind.DOCUMENT -> Icons.Rounded.Description
    else -> Icons.Rounded.InsertDriveFile
}

fun kindColor(k: Kind): Color = when (k) {
    Kind.PHOTO -> Color(0xFF3E91FF)
    Kind.VIDEO -> Color(0xFFE0564F)
    Kind.AUDIO -> Color(0xFFB46BE0)
    Kind.DOCUMENT -> Color(0xFFF0A030)
    Kind.OTHER -> Color(0xFF78909C)
}

class ImportUi(val launch: (Array<String>) -> Unit)

/** Hosts the "add files" flow: pick, confirm, encrypt, check, remove originals, report. */
@Composable
fun importHost(activity: FragmentActivity, folderId: String?, takeShared: Boolean = false): ImportUi {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var busyText by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var report by remember { mutableStateOf<ImportReport?>(null) }
    var removeAsked by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        LockManager.pickerDone()
        if (uris.isNotEmpty()) pending = uris
    }
    if (takeShared) {
        LaunchedEffect(AppState.pendingShare.size) {
            if (AppState.pendingShare.isNotEmpty()) {
                pending = AppState.pendingShare.toList()
                AppState.pendingShare.clear()
            }
        }
    }

    if (pending.isNotEmpty() && busyText == null) {
        var remove by remember(pending) { mutableStateOf(Prefs.removeOriginals) }
        AlertDialog(
            onDismissRequest = { pending = emptyList() },
            title = { Text(qty(R.plurals.lb_add_files_to_lockbox, pending.size, pending.size)) },
            text = {
                Column(Modifier.translationScroll()) {
                    Text(tr(R.string.lb_each_file_is_encrypted_then_read))
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { remove = !remove }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = remove, onCheckedChange = { remove = it })
                        Text(tr(R.string.lb_remove_the_originals_afterwards))
                    }
                    if (remove) Text(
                        tr(R.string.lb_copies_already_in_a_cloud_service),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) else Text(
                        tr(R.string.lb_the_originals_stay_where_they_are),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val uris = pending
                    removeAsked = remove
                    busyText = tr(R.string.lb_starting)
                    progress = 0f
                    LockManager.hold()
                    keepScreenOn(activity, true)
                    scope.launch {
                        val rep = try {
                            withContext(Dispatchers.IO) {
                                Importer.run(ctx, uris, folderId, remove) { i, n, name ->
                                    progress = if (n > 0) i.toFloat() / n else 0f
                                    if (i < n) busyText = tr(R.string.lb_adding_of, i + 1, n, name)
                                }
                            }
                        } catch (e: Throwable) {
                            ImportReport(0, listOf(e.message ?: tr(R.string.lb_the_files_could_not_be_added)), 0, emptyList())
                        }
                        LockManager.release()
                        keepScreenOn(activity, false)
                        busyText = null
                        pending = emptyList()
                        report = rep
                    }
                }) { Text(tr(R.string.lb_add)) }
            },
            dismissButton = { TextButton(onClick = { pending = emptyList() }) { Text(tr(R.string.lb_cancel)) } },
        )
    }
    busyText?.let { BusyDialog(it, progress) }
    report?.let { r ->
        val sb = StringBuilder()
        sb.append(qty(R.plurals.lb_files_added_and_checked, r.imported, r.imported))
        if (r.originalsRemoved > 0) sb.append(qty(R.plurals.lb_originals_removed, r.originalsRemoved, r.originalsRemoved))
        if (r.originalsLeft.isNotEmpty()) {
            sb.append(qty(R.plurals.lb_the_phone_would_not_let_lockbox, r.originalsLeft.size))
            sb.append(r.originalsLeft.take(6).joinToString(tr(R.string.lb_)) { tr(R.string.lb__alt, it) })
            if (r.originalsLeft.size > 6) sb.append(qty(R.plurals.lb_and_more, r.originalsLeft.size - 6, r.originalsLeft.size - 6))
        }
        if (removeAsked && r.imported > 0) sb.append(tr(R.string.lb_also_check_the_gallery_recycle_bin))
        if (r.failed.isNotEmpty()) {
            sb.append(tr(R.string.lb_not_added))
            sb.append(r.failed.take(6).joinToString(tr(R.string.lb_)) { tr(R.string.lb__alt, it) })
        }
        InfoDialog(if (r.failed.isEmpty()) tr(R.string.lb_done) else tr(R.string.lb_finished_with_problems), sb.toString()) { report = null }
    }
    return remember(picker) { ImportUi { types -> LockManager.suspendForPicker(); picker.launch(types) } }
}

// ------------------------------------------------------------------ home

private class Tile(val label: String, val icon: ImageVector, val color: Color, val count: Int?, val badge: Boolean = false, val go: () -> Unit)

@Composable
fun HomeScreen(activity: FragmentActivity, store: VaultStore) {
    val ctx = LocalContext.current
    val idx by store.index.collectAsState()
    val importer = importHost(activity, null, takeShared = true)
    var menu by remember { mutableStateOf(false) }
    val live = remember(idx) { idx.items.filter { it.deletedAt == null } }
    val used = remember(idx) { live.sumOf { it.size } }
    val intruders = remember(idx) { Vault.intruderCount() }
    val rooted = remember { SecurityCheck.rooted() }
    val genuine = remember { SecurityCheck.genuine(ctx) }
    var rootInfo by remember { mutableStateOf(rooted && !Prefs.rootWarned) }

    val tiles = listOf(
        Tile(tr(R.string.lb_photos), Icons.Rounded.Image, kindColor(Kind.PHOTO), live.count { it.kind == Kind.PHOTO }) { AppState.push(Screen.Browse(Filter.ByKind(Kind.PHOTO))) },
        Tile(tr(R.string.lb_videos), Icons.Rounded.Videocam, kindColor(Kind.VIDEO), live.count { it.kind == Kind.VIDEO }) { AppState.push(Screen.Browse(Filter.ByKind(Kind.VIDEO))) },
        Tile(tr(R.string.lb_audio), Icons.Rounded.MusicNote, kindColor(Kind.AUDIO), live.count { it.kind == Kind.AUDIO }) { AppState.push(Screen.Browse(Filter.ByKind(Kind.AUDIO))) },
        Tile(tr(R.string.lb_documents), Icons.Rounded.Description, kindColor(Kind.DOCUMENT), live.count { it.kind == Kind.DOCUMENT || it.kind == Kind.OTHER }) { AppState.push(Screen.Browse(Filter.ByKind(Kind.DOCUMENT))) },
        Tile(tr(R.string.lb_my_files), Icons.Rounded.Folder, Color(0xFF2FB7A0), live.size) { AppState.push(Screen.Browse(Filter.InFolder(null))) },
        Tile(tr(R.string.lb_notes), Icons.Rounded.StickyNote2, Color(0xFFE8B923), idx.notes.size) { AppState.push(Screen.Notes) },
        Tile(tr(R.string.lb_cards), Icons.Rounded.CreditCard, Color(0xFF5B7CFA), idx.cards.size) { AppState.push(Screen.Cards) },
        Tile(tr(R.string.lb_favourites), Icons.Rounded.Star, Color(0xFFF06292), live.count { it.favourite }) { AppState.push(Screen.Browse(Filter.Favourites)) },
        Tile(tr(R.string.lb_recycle_bin), Icons.Rounded.Delete, Color(0xFF78909C), idx.items.count { it.deletedAt != null }) { AppState.push(Screen.Browse(Filter.Bin)) },
        Tile(tr(R.string.lb_break_ins), Icons.Rounded.PrivacyTip, Color(0xFFEF5350), intruders, badge = intruders > Prefs.seenIntruderCount) { AppState.push(Screen.Intruders) },
        Tile(tr(R.string.lb_settings), Icons.Rounded.Settings, Color(0xFF607D8B), null) { AppState.push(Screen.Settings) },
        Tile(tr(R.string.lb_lock), Icons.Rounded.Lock, MaterialTheme.colorScheme.primary, null) { Vault.lock() },
    )

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 24.dp),
        ) {
            item(span = { GridItemSpan(4) }) {
                Column(Modifier.padding(start = 10.dp, end = 2.dp, top = 28.dp, bottom = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
                            Text(
                                qty(R.plurals.lb_files_encrypted, live.size, live.size, humanSize(used)),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        IconButton(onClick = { importer.launch(arrayOf("*/*")) }) { Icon(Icons.Rounded.Add, tr(R.string.lb_add_files)) }
                        IconButton(onClick = { Vault.lock() }) { Icon(Icons.Rounded.Lock, tr(R.string.lb_lock)) }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, tr(R.string.lb_more)) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text(tr(R.string.lb_lock_and_exit)) }, onClick = { menu = false; Vault.lock(); activity.finishAndRemoveTask() })
                                DropdownMenuItem(text = { Text(tr(R.string.lb_settings)) }, onClick = { menu = false; AppState.push(Screen.Settings) })
                                DropdownMenuItem(text = { Text(tr(R.string.lb_back_up)) }, onClick = { menu = false; AppState.push(Screen.BackupScreen) })
                                DropdownMenuItem(text = { Text(tr(R.string.lb_help_and_important_notes)) }, onClick = { menu = false; AppState.push(Screen.Help) })
                            }
                        }
                    }
                }
            }
            if (!genuine) item(span = { GridItemSpan(4) }) {
                Banner(Icons.Rounded.ReportProblem, tr(R.string.lb_this_copy_of_lockbox_is_not), tr(R.string.lb_remove_it_and_install_from_the), MaterialTheme.colorScheme.error) { AppState.push(Screen.Checks) }
            }
            if (rooted) item(span = { GridItemSpan(4) }) {
                Banner(Icons.Rounded.ReportProblem, tr(R.string.lb_this_phone_looks_rooted), tr(R.string.lb_other_apps_may_be_able_to), MaterialTheme.colorScheme.error) { AppState.push(Screen.Checks) }
            }
            if (intruders > Prefs.seenIntruderCount) item(span = { GridItemSpan(4) }) {
                val n = intruders - Prefs.seenIntruderCount
                Banner(Icons.Rounded.PrivacyTip, qty(R.plurals.lb_wrong_tries_since_you_last_looked, n, n), tr(R.string.lb_tap_to_see_when), MaterialTheme.colorScheme.error) { AppState.push(Screen.Intruders) }
            }
            if (live.isNotEmpty() && (idx.lastBackup == null || System.currentTimeMillis() - idx.lastBackup!! > 30L * 86400000)) item(span = { GridItemSpan(4) }) {
                Banner(
                    Icons.Rounded.Backup, if (idx.lastBackup == null) tr(R.string.lb_not_backed_up_yet) else tr(R.string.lb_last_backup, fmtDay(idx.lastBackup!!)),
                    tr(R.string.lb_if_this_phone_is_lost_or), MaterialTheme.colorScheme.primary,
                ) { AppState.push(Screen.BackupScreen) }
            }
            items(tiles) { t ->
                Column(
                    Modifier.clip(RoundedCornerShape(20.dp)).clickable { t.go() }.padding(vertical = 12.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box {
                        IconBubble(t.icon, t.color, 58)
                        if (t.badge) Box(Modifier.align(Alignment.TopEnd).size(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                    }
                    Spacer(Modifier.height(8.dp))
                    if (Language.translated) FittedLabel(t.label, MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center), 2)
                    else Text(t.label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Text(
                        t.count?.toString() ?: " ", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item(span = { GridItemSpan(4) }) {
                Column(Modifier.padding(top = 14.dp)) {
                    Button(onClick = { importer.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 54.dp, max = if (Language.translated) androidx.compose.ui.unit.Dp.Infinity else 54.dp)) {
                        Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text(tr(R.string.lb_add_files))
                    }
                    Text(
                        tr(R.string.lb_you_can_also_send_files_here),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    )
                }
            }
        }
    }
    if (rootInfo) InfoDialog(
        tr(R.string.lb_this_phone_looks_rooted),
        tr(R.string.lb_on_a_rooted_phone_another_app),
    ) { Prefs.rootWarned = true; rootInfo = false }
}

@Composable
fun Banner(icon: ImageVector, title: String, body: String, tint: Color, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 5.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ------------------------------------------------------------------ browsing files

private fun title(filter: Filter, idx: VaultIndex): String = when (filter) {
    is Filter.ByKind -> when (filter.kind) {
        Kind.PHOTO -> tr(R.string.lb_photos); Kind.VIDEO -> tr(R.string.lb_videos); Kind.AUDIO -> tr(R.string.lb_audio); else -> tr(R.string.lb_documents)
    }
    is Filter.InFolder -> if (filter.id == null) tr(R.string.lb_my_files) else idx.folders.firstOrNull { it.id == filter.id }?.name ?: tr(R.string.lb_folder)
    Filter.Favourites -> tr(R.string.lb_favourites)
    Filter.Bin -> tr(R.string.lb_recycle_bin)
}

private fun matches(filter: Filter, i: VItem): Boolean = when (filter) {
    is Filter.ByKind -> i.deletedAt == null && (i.kind == filter.kind || (filter.kind == Kind.DOCUMENT && i.kind == Kind.OTHER))
    is Filter.InFolder -> i.deletedAt == null && i.folderId == filter.id
    Filter.Favourites -> i.deletedAt == null && i.favourite
    Filter.Bin -> i.deletedAt != null
}

fun folderPath(idx: VaultIndex, id: String?, display: Boolean = true): String {
    val rootName = if (display) tr(R.string.lb_my_files) else ""
    if (id == null) return rootName
    val parts = ArrayList<String>()
    var cur = idx.folders.firstOrNull { it.id == id }
    var guard = 0
    while (cur != null && guard++ < 32) {
        parts.add(0, cur.name)
        cur = cur.parentId?.let { p -> idx.folders.firstOrNull { it.id == p } }
    }
    return (listOf(rootName) + parts).joinToString(" › ")
}

fun openItem(item: VItem, siblings: List<VItem>) {
    when {
        item.kind == Kind.PHOTO -> {
            val photos = siblings.filter { it.kind == Kind.PHOTO }
            AppState.push(Screen.Photos(photos.map { it.id }, photos.indexOfFirst { it.id == item.id }.coerceAtLeast(0)))
        }
        item.kind == Kind.VIDEO || item.kind == Kind.AUDIO -> AppState.push(Screen.Play(item.id))
        isPdf(item) -> AppState.push(Screen.Pdf(item.id))
        isTextLike(item) -> AppState.push(Screen.Text(item.id))
    }
}

fun canPreview(item: VItem) = item.kind == Kind.PHOTO || item.kind == Kind.VIDEO || item.kind == Kind.AUDIO || isPdf(item) || isTextLike(item)

@Composable
fun BrowserScreen(activity: FragmentActivity, store: VaultStore, filter: Filter) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val idx by store.index.collectAsState()
    var query by remember { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateListOf<String>() }
    var grid by remember { mutableStateOf(Prefs.gridView) }
    var sort by remember { mutableIntStateOf(Prefs.sort) }
    var sortMenu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<String?>(null) }
    var moveIds by remember { mutableStateOf<List<String>?>(null) }
    var exportIds by remember { mutableStateOf<List<String>?>(null) }
    var deleteForever by remember { mutableStateOf<List<String>?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf<VFolder?>(null) }
    var renameFolder by remember { mutableStateOf<VFolder?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val inBin = filter == Filter.Bin
    val folderId = (filter as? Filter.InFolder)?.id
    val importer = importHost(activity, folderId)

    val items = remember(idx, filter, query, sort) {
        val q = query?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        val base = if (q.isNotEmpty() && filter is Filter.InFolder) idx.items.filter { it.deletedAt == null } else idx.items.filter { matches(filter, it) }
        val found = if (q.isEmpty()) base else base.filter { it.name.lowercase(java.util.Locale.ROOT).contains(q) || it.tags.any { t -> t.contains(q) } }
        when (sort) {
            1 -> found.sortedBy { it.added }
            2 -> found.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
            3 -> found.sortedByDescending { it.size }
            else -> found.sortedByDescending { it.added }
        }
    }
    val folders = remember(idx, filter, query) {
        if (filter is Filter.InFolder && query.isNullOrBlank()) idx.folders.filter { it.parentId == filter.id }.sortedBy { it.name.lowercase(java.util.Locale.ROOT) } else emptyList()
    }

    fun exitSelection() = selected.clear()
    BackHandler(enabled = selected.isNotEmpty() || query != null) { if (selected.isNotEmpty()) exitSelection() else query = null }

    val exportOne = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        LockManager.pickerDone()
        val id = exportIds?.firstOrNull()
        exportIds = null
        val item = idx.items.firstOrNull { it.id == id }
        if (uri != null && item != null) {
            busy = tr(R.string.lb_saving_a_copy)
            LockManager.hold()
            scope.launch {
                val ok = withContext(Dispatchers.IO) { try { Importer.exportTo(ctx, item, uri); true } catch (e: Exception) { false } }
                LockManager.release(); busy = null
                info = if (ok) tr(R.string.lb_saved_that_copy_is_not_protected) else tr(R.string.lb_the_copy_could_not_be_saved)
            }
        }
    }
    val exportTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        LockManager.pickerDone()
        val list = exportIds.orEmpty().mapNotNull { id -> idx.items.firstOrNull { it.id == id } }
        exportIds = null
        if (tree != null && list.isNotEmpty()) {
            busy = tr(R.string.lb_saving_copies)
            LockManager.hold()
            scope.launch {
                val n = withContext(Dispatchers.IO) { Importer.exportToTree(ctx, list, tree) { i, t -> busy = tr(R.string.lb_saving_of, i + 1, t) } }
                LockManager.release(); busy = null
                info = tr(R.string.lb_of_saved_those_copies_are_not, n, list.size)
                exitSelection()
            }
        }
    }

    fun toBin(ids: List<String>) {
        val now = System.currentTimeMillis()
        store.update { i -> i.copy(items = i.items.map { if (it.id in ids) it.copy(deletedAt = now) else it }) }
        exitSelection()
    }

    fun restore(ids: List<String>) {
        store.update { i -> i.copy(items = i.items.map { if (it.id in ids) it.copy(deletedAt = null, folderId = if (i.folders.any { f -> f.id == it.folderId }) it.folderId else null) else it }) }
        exitSelection()
    }

    fun setFavourite(ids: List<String>, fav: Boolean) {
        store.update { i -> i.copy(items = i.items.map { if (it.id in ids) it.copy(favourite = fav) else it }) }
        exitSelection()
    }

    Page(
        title = if (selected.isNotEmpty()) qty(R.plurals.lb_selected, selected.size, selected.size) else title(filter, idx),
        onBack = { if (selected.isNotEmpty()) exitSelection() else if (query != null) query = null else AppState.pop() },
        actions = {
            if (selected.isNotEmpty()) {
                val ids = selected.toList()
                if (inBin) {
                    IconButton(onClick = { restore(ids) }) { Icon(Icons.Rounded.RestoreFromTrash, tr(R.string.lb_restore)) }
                    IconButton(onClick = { deleteForever = ids }) { Icon(Icons.Rounded.DeleteForever, tr(R.string.lb_delete_for_good)) }
                } else {
                    val allFav = ids.all { id -> idx.items.firstOrNull { it.id == id }?.favourite == true }
                    IconButton(onClick = { setFavourite(ids, !allFav) }) { Icon(if (allFav) Icons.Rounded.Star else Icons.Rounded.StarBorder, tr(R.string.lb_favourite)) }
                    IconButton(onClick = { moveIds = ids }) { Icon(Icons.Rounded.DriveFileMove, tr(R.string.lb_move)) }
                    IconButton(onClick = { exportIds = ids }) { Icon(Icons.Rounded.FileDownload, tr(R.string.lb_save_a_copy_outside)) }
                    IconButton(onClick = { toBin(ids) }) { Icon(Icons.Rounded.Delete, tr(R.string.lb_delete)) }
                }
                IconButton(onClick = { selected.clear(); selected.addAll(items.map { it.id }) }) { Icon(Icons.Rounded.SelectAll, tr(R.string.lb_select_all)) }
            } else {
                IconButton(onClick = { query = if (query == null) "" else null }) { Icon(Icons.Rounded.Search, tr(R.string.lb_search)) }
                IconButton(onClick = { grid = !grid; Prefs.gridView = grid }) { Icon(if (grid) Icons.Rounded.ViewList else Icons.Rounded.GridView, tr(R.string.lb_view)) }
                Box {
                    IconButton(onClick = { sortMenu = true }) { Icon(Icons.Rounded.Sort, tr(R.string.lb_sort)) }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        listOf(tr(R.string.lb_newest_first), tr(R.string.lb_oldest_first), tr(R.string.lb_name), tr(R.string.lb_largest_first)).forEachIndexed { i, label ->
                            DropdownMenuItem(
                                text = { Text(label) }, onClick = { sort = i; Prefs.sort = i; sortMenu = false },
                                trailingIcon = { if (sort == i) Icon(Icons.Rounded.Check, null) },
                            )
                        }
                        if (filter is Filter.InFolder) DropdownMenuItem(text = { Text(tr(R.string.lb_new_folder)) }, onClick = { sortMenu = false; newFolder = true })
                        if (inBin && items.isNotEmpty()) DropdownMenuItem(text = { Text(tr(R.string.lb_empty_the_bin)) }, onClick = { sortMenu = false; deleteForever = items.map { it.id } })
                    }
                }
            }
        },
        floating = {
            if (!inBin && filter != Filter.Favourites && selected.isEmpty()) {
                FloatingActionButton(onClick = {
                    importer.launch(
                        when ((filter as? Filter.ByKind)?.kind) {
                            Kind.PHOTO -> arrayOf("image/*"); Kind.VIDEO -> arrayOf("video/*"); Kind.AUDIO -> arrayOf("audio/*"); else -> arrayOf("*/*")
                        },
                    )
                }, containerColor = MaterialTheme.colorScheme.primary, contentColor = Color.White) { Icon(Icons.Rounded.Add, tr(R.string.lb_add_files)) }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (query != null) {
                OutlinedTextField(
                    value = query!!, onValueChange = { query = it; LockManager.touch() }, singleLine = true, placeholder = { Text(tr(R.string.lb_search_names_and_tags)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = { IconButton(onClick = { query = null }) { Icon(Icons.Rounded.Close, tr(R.string.lb_close)) } },
                    shape = RoundedCornerShape(26.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            if (filter is Filter.InFolder && filter.id != null && query == null) {
                Text(folderPath(idx, filter.id), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp))
            }
            if (inBin) Text(
                tr(R.string.lb_files_stay_here_for_30_days),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            if (items.isEmpty() && folders.isEmpty()) {
                Column(Modifier.fillMaxSize().translationScroll().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.FolderOpen, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        when {
                            !query.isNullOrBlank() -> tr(R.string.lb_nothing_matches_that_search)
                            inBin -> tr(R.string.lb_the_bin_is_empty)
                            filter == Filter.Favourites -> tr(R.string.lb_no_favourites_yet)
                            else -> tr(R.string.lb_nothing_here_yet_tap_to_add)
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    )
                }
            } else {
                fun click(item: VItem) {
                    if (selected.isNotEmpty()) { if (item.id in selected) selected.remove(item.id) else selected.add(item.id) }
                    else if (!inBin && canPreview(item)) openItem(item, items)
                    else details = item.id
                }
                fun hold(item: VItem) { if (item.id !in selected) selected.add(item.id) }
                if (grid) {
                    LazyVerticalGrid(columns = GridCells.Fixed(3), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 96.dp), modifier = Modifier.fillMaxSize()) {
                        items(folders, key = { "f" + it.id }, span = { GridItemSpan(3) }) { f ->
                            FolderRow(f, idx, onClick = { AppState.push(Screen.Browse(Filter.InFolder(f.id))) }, onMenu = { folderMenu = f })
                        }
                        items(items, key = { it.id }) { item ->
                            GridCell(item, item.id in selected, onClick = { click(item) }, onLong = { hold(item) })
                        }
                    }
                } else {
                    LazyColumn(contentPadding = PaddingValues(bottom = 96.dp), modifier = Modifier.fillMaxSize()) {
                        items(folders, key = { "f" + it.id }) { f ->
                            FolderRow(f, idx, onClick = { AppState.push(Screen.Browse(Filter.InFolder(f.id))) }, onMenu = { folderMenu = f })
                        }
                        items(items, key = { it.id }) { item ->
                            ListRow(item, item.id in selected, onClick = { click(item) }, onLong = { hold(item) }, onMore = { details = item.id })
                        }
                    }
                }
            }
        }
    }

    // ---- dialogs
    details?.let { id ->
        val item = idx.items.firstOrNull { it.id == id }
        if (item == null) details = null else DetailsSheet(
            activity, store, item, idx, inBin, onClose = { details = null },
            onMove = { details = null; moveIds = listOf(id) },
            onExport = { details = null; exportIds = listOf(id) },
            onDelete = { details = null; if (inBin) deleteForever = listOf(id) else toBin(listOf(id)) },
            onRestore = { details = null; restore(listOf(id)) },
        )
    }
    moveIds?.let { ids ->
        MoveDialog(idx, onDismiss = { moveIds = null }) { target ->
            store.update { i -> i.copy(items = i.items.map { if (it.id in ids) it.copy(folderId = target) else it }) }
            moveIds = null; exitSelection()
        }
    }
    exportIds?.let { ids ->
        ConfirmDialog(
            tr(R.string.lb_save_a_copy_outside_lockbox),
            tr(R.string.lb_the_copy_will_not_be_encrypted),
            tr(R.string.lb_choose_where), onDismiss = { exportIds = null },
        ) {
            LockManager.suspendForPicker()
            if (ids.size == 1) exportOne.launch(idx.items.firstOrNull { it.id == ids[0] }?.name ?: "file") else exportTree.launch(null)
        }
    }
    deleteForever?.let { ids ->
        ConfirmDialog(
            if (ids.size == 1) tr(R.string.lb_delete_this_file) else qty(R.plurals.lb_delete_files_for_good, ids.size, ids.size),
            tr(R.string.lb_this_cannot_be_undone), tr(R.string.lb_delete), danger = true, onDismiss = { deleteForever = null },
        ) {
            store.update { i -> i.copy(items = i.items.filter { it.id !in ids }) }
            ids.forEach { store.deleteBlob(it) }
            deleteForever = null; exitSelection()
        }
    }
    if (newFolder) InputDialog(tr(R.string.lb_new_folder), label = tr(R.string.lb_name), confirm = tr(R.string.lb_create), onDismiss = { newFolder = false }) { name ->
        store.update { it.copy(folders = it.folders + VFolder(Rng.id(), name.take(80), folderId, System.currentTimeMillis())) }
        newFolder = false
    }
    folderMenu?.let { f ->
        AlertDialog(
            onDismissRequest = { folderMenu = null }, title = { Text(f.name) },
            text = {
                Column(Modifier.translationScroll()) {
                    SettingRow(Icons.Rounded.Edit, tr(R.string.lb_rename), onClick = { renameFolder = f; folderMenu = null })
                    SettingRow(Icons.Rounded.Delete, tr(R.string.lb_delete_folder), tr(R.string.lb_files_and_folders_inside_move_up), danger = true, onClick = {
                        store.update { i ->
                            i.copy(
                                folders = i.folders.filter { it.id != f.id }.map { if (it.parentId == f.id) it.copy(parentId = f.parentId) else it },
                                items = i.items.map { if (it.folderId == f.id) it.copy(folderId = f.parentId) else it },
                            )
                        }
                        folderMenu = null
                    })
                }
            },
            confirmButton = { TextButton(onClick = { folderMenu = null }) { Text(tr(R.string.lb_close)) } },
        )
    }
    renameFolder?.let { f ->
        InputDialog(tr(R.string.lb_rename_folder), f.name, tr(R.string.lb_name), onDismiss = { renameFolder = null }) { name ->
            store.update { i -> i.copy(folders = i.folders.map { if (it.id == f.id) it.copy(name = name.take(80)) else it }) }
            renameFolder = null
        }
    }
    busy?.let { BusyDialog(it) }
    info?.let { InfoDialog(tr(R.string.app_name), it) { info = null } }
}

@Composable
private fun FolderRow(f: VFolder, idx: VaultIndex, onClick: () -> Unit, onMenu: () -> Unit) {
    val count = idx.items.count { it.folderId == f.id && it.deletedAt == null } + idx.folders.count { it.parentId == f.id }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBubble(Icons.Rounded.Folder, Color(0xFF2FB7A0), 44)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(qty(R.plurals.lb_items, count, count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onMenu) { Icon(Icons.Rounded.MoreVert, tr(R.string.lb_folder_options)) }
    }
}

@Composable
private fun ItemThumb(item: VItem, size: Int, corner: Int) {
    val bmp = rememberThumb(item.id, item.hasThumb)
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(corner.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(kindIcon(item), null, tint = kindColor(item.kind), modifier = Modifier.size((size * 0.5f).dp))
    }
}

@Composable
private fun ListRow(item: VItem, selected: Boolean, onClick: () -> Unit, onLong: () -> Unit, onMore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ItemThumb(item, 48, 12)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(humanSize(item.size), item.durationMs?.let { fmtDuration(it) }, fmtDay(item.added)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (item.favourite) Icon(Icons.Rounded.Star, null, tint = Color(0xFFF0B429), modifier = Modifier.size(18.dp))
        if (selected) Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp))
        else IconButton(onClick = onMore) { Icon(Icons.Rounded.MoreVert, tr(R.string.lb_details)) }
    }
}

@Composable
private fun GridCell(item: VItem, selected: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    val bmp = rememberThumb(item.id, item.hasThumb)
    Box(
        Modifier.padding(3.dp).aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .combinedClickable(onClick = onClick, onLongClick = onLong),
    ) {
        if (bmp != null) Image(bmp.asImageBitmap(), item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Column(Modifier.fillMaxSize().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(kindIcon(item), null, tint = kindColor(item.kind), modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(4.dp))
            Text(item.name, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = 13.sp)
        }
        if (item.durationMs != null && bmp != null) Text(
            fmtDuration(item.durationMs), color = Color.White, fontSize = 11.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 5.dp, vertical = 1.dp),
        )
        if (item.favourite) Icon(Icons.Rounded.Star, null, tint = Color(0xFFF0B429), modifier = Modifier.align(Alignment.TopStart).padding(5.dp).size(16.dp))
        if (selected) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))) {
            Icon(Icons.Rounded.CheckCircle, null, tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
    }
}

@Composable
fun MoveDialog(idx: VaultIndex, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(tr(R.string.lb_move_to)) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                SettingRow(Icons.Rounded.Folder, tr(R.string.lb_my_files), tr(R.string.lb_top_level), onClick = { onPick(null) })
                idx.folders.sortedBy { folderPath(idx, it.id, false).lowercase(java.util.Locale.ROOT) }.forEach { f ->
                    SettingRow(Icons.Rounded.Folder, f.name, folderPath(idx, f.id), onClick = { onPick(f.id) })
                }
                if (idx.folders.isEmpty()) Text(tr(R.string.lb_no_folders_yet_make_one_from), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.lb_cancel)) } },
    )
}

@Composable
fun DetailsSheet(
    activity: FragmentActivity, store: VaultStore, item: VItem, idx: VaultIndex, inBin: Boolean,
    onClose: () -> Unit, onMove: (() -> Unit)?, onExport: (() -> Unit)?, onDelete: () -> Unit, onRestore: () -> Unit,
) {
    var rename by remember { mutableStateOf(false) }
    var addTag by remember { mutableStateOf(false) }
    var openWarn by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                ItemThumb(item, 56, 14)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(tr(R.string.lb__alt_alt, humanSize(item.size), item.mime), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                item.deletedAt?.let { tr(R.string.lb_added_in_deleted, fmtDate(item.added), folderPath(idx, item.folderId), fmtDate(it)) } ?: tr(R.string.lb_added_in, fmtDate(item.added), folderPath(idx, item.folderId)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp),
            )
            if (!inBin) {
                FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.tags.forEach { t ->
                        InputChip(selected = false, onClick = {
                            store.update { i -> i.copy(items = i.items.map { if (it.id == item.id) it.copy(tags = it.tags - t) else it }) }
                        }, label = { Text(t) }, trailingIcon = { Icon(Icons.Rounded.Close, tr(R.string.lb_remove_tag), Modifier.size(16.dp)) })
                    }
                    AssistChip(onClick = { addTag = true }, label = { Text(tr(R.string.lb_add_tag)) }, leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)) })
                }
                if (canPreview(item)) SettingRow(Icons.Rounded.Visibility, tr(R.string.lb_open), onClick = { onClose(); openItem(item, listOf(item)) })
                SettingRow(if (item.favourite) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (item.favourite) tr(R.string.lb_remove_from_favourites) else tr(R.string.lb_add_to_favourites), onClick = {
                    store.update { i -> i.copy(items = i.items.map { if (it.id == item.id) it.copy(favourite = !it.favourite) else it }) }
                })
                SettingRow(Icons.Rounded.Edit, tr(R.string.lb_rename), onClick = { rename = true })
                if (onMove != null) SettingRow(Icons.Rounded.DriveFileMove, tr(R.string.lb_move), onClick = onMove)
                if (Prefs.allowOpenWith) SettingRow(Icons.Rounded.OpenInNew, tr(R.string.lb_open_in_another_app), tr(R.string.lb_that_app_will_be_able_to), onClick = { openWarn = true })
                if (onExport != null) SettingRow(Icons.Rounded.FileDownload, tr(R.string.lb_save_a_copy_outside_lockbox_alt), tr(R.string.lb_the_copy_will_not_be_protected), onClick = onExport)
                SettingRow(Icons.Rounded.Delete, tr(R.string.lb_move_to_recycle_bin), danger = true, onClick = onDelete)
            } else {
                SettingRow(Icons.Rounded.RestoreFromTrash, tr(R.string.lb_restore), onClick = onRestore)
                SettingRow(Icons.Rounded.DeleteForever, tr(R.string.lb_delete_for_good), danger = true, onClick = onDelete)
            }
        }
    }
    if (rename) InputDialog(tr(R.string.lb_rename), item.name, tr(R.string.lb_name), onDismiss = { rename = false }) { name ->
        store.update { i -> i.copy(items = i.items.map { if (it.id == item.id) it.copy(name = name.take(200)) else it }) }
        rename = false
    }
    if (addTag) InputDialog(tr(R.string.lb_add_tag), label = tr(R.string.lb_tag), confirm = tr(R.string.lb_add), onDismiss = { addTag = false }) { tag ->
        val t = tag.lowercase(java.util.Locale.ROOT).take(30)
        store.update { i -> i.copy(items = i.items.map { if (it.id == item.id && t !in it.tags) it.copy(tags = it.tags + t) else it }) }
        addTag = false
    }
    if (openWarn) ConfirmDialog(
        tr(R.string.lb_open_in_another_app_alt),
        tr(R.string.lb_the_other_app_will_be_able),
        tr(R.string.lb_open), onDismiss = { openWarn = false },
    ) {
        openWarn = false
        try {
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(VaultProvider.uriFor(item), item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            LockManager.suspendForPicker()
            activity.startActivity(Intent.createChooser(intent, tr(R.string.lb_open_with)))
        } catch (e: ActivityNotFoundException) {
            failed = tr(R.string.lb_no_app_on_this_phone_can)
        } catch (e: Exception) {
            failed = tr(R.string.lb_the_file_could_not_be_opened)
        }
    }
    failed?.let { InfoDialog(tr(R.string.app_name), it) { failed = null } }
}

// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

import android.Manifest
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.lockbox.BuildConfig
import uk.jj.lockbox.Clip
import uk.jj.lockbox.Disguise
import uk.jj.lockbox.LockManager
import uk.jj.lockbox.io.humanSize
import uk.jj.lockbox.sec.Bio
import uk.jj.lockbox.sec.IntruderCam
import uk.jj.lockbox.sec.SecurityCheck
import uk.jj.lockbox.vault.IntruderEntry
import uk.jj.lockbox.vault.Prefs
import uk.jj.lockbox.vault.VItem
import uk.jj.lockbox.vault.Vault
import uk.jj.lockbox.vault.VaultStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun disguiseHowTo(): String =
    if (Vault.method == "PIN") "type your PIN on the calculator and press =. Or hold = for three seconds to see the normal lock screen."
    else "hold = for three seconds. The lock screen appears; enter your password or use your fingerprint."

private fun secondsLabel(s: Int) = when {
    s < 60 -> "$s seconds"
    s == 60 -> "1 minute"
    else -> "${s / 60} minutes"
}

@Composable
fun SettingsScreen(activity: FragmentActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    fun changed() { tick++ }
    var dialog by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var pendingPick by remember { mutableIntStateOf(0) }
    val bioAvailable = remember { Bio.available(ctx) }
    val cameraPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        Prefs.intruderPhoto = ok
        if (!ok) info = "Without the camera permission LockBox can't take the photo. Wrong tries are still logged with the time."
        changed()
    }

    Page("Settings") { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            key(tick) {
                SectionCard {
                    SettingRow(Icons.Rounded.Info, "Help and important notes", "How to get back in, what deletes the vault, and how to keep a safe copy", onClick = { AppState.push(Screen.Help) })
                }
                SectionTitle("Unlocking")
                SectionCard {
                    SettingRow(Icons.Rounded.Password, "PIN or password", "Now: ${if (Vault.method == "PIN") "PIN" else "password"}${if (Vault.hasBio) " + fingerprint" else ""}", onClick = { AppState.push(Screen.ChangeSecret) })
                    if (bioAvailable || Vault.hasBio) SwitchRow(Icons.Rounded.Fingerprint, "Fingerprint unlock", "Your PIN or password is still asked for after the phone restarts", Vault.hasBio) { on ->
                        if (on) enrolBio(activity) { msg -> if (msg != null) info = msg; changed() } else { Vault.disableBio(); changed() }
                    }
                    SettingRow(Icons.Rounded.Key, "New recovery code", "Replaces the old one, which stops working", onClick = { dialog = "recovery" })
                }

                SectionTitle("Locking")
                SectionCard {
                    SwitchRow(Icons.Rounded.ScreenLockPortrait, "Lock when the phone screen turns off", null, Prefs.lockOnScreenOff) { Prefs.lockOnScreenOff = it; changed() }
                    SettingRow(Icons.Rounded.Timer, "Lock after no touches for", secondsLabel(Prefs.autoLockSeconds), onClick = { dialog = "autolock" })
                    SwitchRow(Icons.Rounded.ScreenRotation, "Lock when placed face down", null, Prefs.faceDownLock) { Prefs.faceDownLock = it; LockManager.settingsChanged(); changed() }
                    SwitchRow(Icons.Rounded.Vibration, "Lock when shaken", null, Prefs.shakeLock) { Prefs.shakeLock = it; LockManager.settingsChanged(); changed() }
                    SettingRow(Icons.Rounded.Widgets, "Quick lock", "Add the LockBox tile to the quick panel, or the Lock widget to a home screen, to lock with one tap", onClick = { info = "Quick panel: swipe down twice from the top of the screen, tap the pencil or Edit, and drag the LockBox tile in.\n\nWidget: hold a blank part of a home screen, tap Widgets, find LockBox and drag the Lock button out.\n\nBoth are hidden while the calculator disguise is on, because they show the LockBox name." })
                }

                SectionTitle("Wrong tries")
                SectionCard {
                    SwitchRow(Icons.Rounded.CameraFront, "Photo on a wrong try", "Takes a front-camera photo when the wrong PIN or password is entered", Prefs.intruderPhoto) { on ->
                        if (on && !IntruderCam.allowed(activity)) cameraPerm.launch(Manifest.permission.CAMERA) else { Prefs.intruderPhoto = on; changed() }
                    }
                    SettingRow(Icons.Rounded.DeleteForever, "Delete everything after wrong tries", if (Prefs.wipeAfter == 0) "Off" else "After ${Prefs.wipeAfter} wrong tries in a row", onClick = { dialog = "wipe" }, danger = Prefs.wipeAfter != 0)
                    SettingRow(Icons.Rounded.PrivacyTip, "Break-in log", "${Vault.intruderCount()} recorded", onClick = { AppState.push(Screen.Intruders) })
                    Text(
                        "After 3 wrong tries in a row there is a wait before the next one: 30 seconds, then longer each time, up to 3 hours.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }

                SectionTitle("Disguise")
                SectionCard {
                    SettingRow(Icons.Rounded.Calculate, "App icon and name", if (Prefs.disguise == 0) "LockBox (standard icon)" else "Shown as \"${Disguise.NAMES[Prefs.disguise]}\", a working calculator", onClick = { dialog = "disguise" })
                    if (Prefs.disguise != 0) Text(
                        "To open LockBox from the calculator: " + disguiseHowTo(),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }

                SectionTitle("Files")
                SectionCard {
                    SwitchRow(Icons.Rounded.AutoDelete, "Remove originals after adding", "You are still asked each time", Prefs.removeOriginals) { Prefs.removeOriginals = it; changed() }
                    SwitchRow(Icons.Rounded.OpenInNew, "Allow opening in other apps", "Off is safest. When on, you are warned every time", Prefs.allowOpenWith) { on ->
                        if (on) dialog = "openwith" else { Prefs.allowOpenWith = false; changed() }
                    }
                    SettingRow(Icons.Rounded.ContentPaste, "Clear copied text after", secondsLabel(Prefs.clipboardSeconds), onClick = { dialog = "clip" })
                }

                SectionTitle("Safety")
                SectionCard {
                    SettingRow(Icons.Rounded.Backup, "Back up and restore", "One encrypted file you keep wherever you like", onClick = { AppState.push(Screen.BackupScreen) })
                    SettingRow(Icons.Rounded.HealthAndSafety, "Check all files", "Proves every stored file can still be opened", onClick = { AppState.push(Screen.Health) })
                    SettingRow(Icons.Rounded.Security, "Security check", "Looks at the phone and this copy of LockBox", onClick = { AppState.push(Screen.Checks) })
                }

                SectionTitle("Look")
                SectionCard {
                    SettingRow(Icons.Rounded.Palette, "Theme", listOf("Dark", "Light", "Same as phone")[Prefs.theme.coerceIn(0, 2)], onClick = { dialog = "theme" })
                }

                SectionTitle("About")
                SectionCard {
                    SettingRow(Icons.Rounded.Update, "Check for updates", "Version ${BuildConfig.VERSION_NAME}", onClick = { AppState.push(Screen.About) })
                    SettingRow(Icons.Rounded.DeleteForever, "Delete this LockBox", "Destroys the keys and everything stored", danger = true, onClick = { dialog = "delete" })
                }
            }
        }
    }

    when (dialog) {
        "autolock" -> ChoiceDialog("Lock after no touches for", listOf(15, 30, 60, 120, 300, 600, 1800).map { it to secondsLabel(it) }, Prefs.autoLockSeconds, { dialog = null }) { Prefs.autoLockSeconds = it; dialog = null; changed() }
        "clip" -> ChoiceDialog("Clear copied text after", listOf(15, 30, 60, 120).map { it to secondsLabel(it) }, Prefs.clipboardSeconds, { dialog = null }) { Prefs.clipboardSeconds = it; dialog = null; changed() }
        "theme" -> ChoiceDialog("Theme", listOf(0 to "Dark", 1 to "Light", 2 to "Same as phone"), Prefs.theme, { dialog = null }) { Prefs.theme = it; AppState.theme = it; dialog = null; changed() }
        "wipe" -> ChoiceDialog(
            "Delete everything after", listOf(0 to "Off", 5 to "5 wrong tries", 10 to "10 wrong tries", 15 to "15 wrong tries", 20 to "20 wrong tries"), Prefs.wipeAfter, { dialog = null },
        ) { if (it == 0) { Prefs.wipeAfter = 0; dialog = null; changed() } else { pendingPick = it; dialog = "wipeconfirm" } }
        "wipeconfirm" -> {
            val n = pendingPick
            ConfirmDialog(
                "Turn on delete after $n wrong tries?",
                "Anyone who picks up the phone, including a child, can wipe the whole vault by typing the wrong PIN or password $n times. Nothing can bring it back except a backup file. Make a backup first.",
                "Turn on", danger = true, onDismiss = { dialog = null },
            ) { Prefs.wipeAfter = n; dialog = null; changed() }
        }
        "openwith" -> ConfirmDialog(
            "Allow opening in other apps?",
            "When you open a file in another app, that app can read it and may keep its own copy outside LockBox. Photos, videos, music, PDFs and text open inside LockBox without this. You will be warned each time.",
            "Allow", onDismiss = { dialog = null },
        ) { Prefs.allowOpenWith = true; dialog = null; changed() }
        "disguise" -> ChoiceDialog("App icon and name", Disguise.NAMES.mapIndexed { i, n -> i to if (i == 0) "LockBox (standard icon)" else "$n (calculator icon)" }, Prefs.disguise, { dialog = null }) { pick ->
            dialog = null
            if (pick == 0) { Disguise.apply(ctx, 0); changed() } else { pendingPick = pick; dialog = "disguiseconfirm" }
        }
        "disguiseconfirm" -> {
            val pick = pendingPick.coerceIn(1, Disguise.NAMES.size - 1)
            var understood by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Show LockBox as \"${Disguise.NAMES[pick]}\"?") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("The icon changes to a calculator and the app opens as a real, working calculator. Nothing on it says LockBox.")
                        Spacer(Modifier.height(10.dp))
                        Text("How to get back in", fontWeight = FontWeight.SemiBold)
                        Text(disguiseHowTo())
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "The home screen can take a few seconds to show the new icon. The Share menu entry, quick panel tile and widget are hidden while the disguise is on. The name LockBox still shows in the phone's Settings > Apps list. This reminder stays in Settings > Disguise and in Help.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { understood = !understood }.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = understood, onCheckedChange = { understood = it })
                            Text("I know how to get back in")
                        }
                    }
                },
                confirmButton = { TextButton(enabled = understood, onClick = { Disguise.apply(ctx, pick); dialog = null; changed() }) { Text("Turn on") } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }
        "recovery" -> ConfirmDialog("Make a new recovery code?", "The old code stops working straight away. You will be shown the new one once; write it down.", "Make new code", onDismiss = { dialog = null }) {
            dialog = null
            busy = "Making a new code…"
            scope.launch {
                try {
                    val code = withContext(Dispatchers.Default) { Vault.newRecoveryCode() }
                    AppState.recoveryCode = code
                } catch (e: Throwable) {
                    info = "A new code could not be made: ${e.message}"
                }
                busy = null
            }
        }
        "delete" -> {
            var typed by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { dialog = null }, title = { Text("Delete this LockBox?") },
                text = {
                    Column {
                        Text("Every file, note and card in it is destroyed. This cannot be undone and there is no way to get them back without a backup file.\n\nType DELETE to confirm.")
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(value = typed, onValueChange = { typed = it }, singleLine = true)
                    }
                },
                confirmButton = {
                    TextButton(enabled = typed.trim() == "DELETE", onClick = {
                        dialog = null
                        Vault.wipe()
                        Disguise.apply(ctx, 0)
                    }) { Text("Delete everything", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }
    }
    busy?.let { BusyDialog(it) }
    info?.let { InfoDialog("LockBox", it) { info = null } }
}

@Composable
fun ChangeSecretScreen() {
    val scope = rememberCoroutineScope()
    var method by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val m = method
    if (m == null) {
        Page("PIN or password") { pad ->
            Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
                Text("Choose what to unlock with from now on.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                SectionCard {
                    SettingRow(Icons.Rounded.Password, "Password", "Strongest. A long password protects the files even if the phone is taken apart. Pair it with fingerprint for day-to-day speed.", onClick = { method = "PASSWORD" })
                    SettingRow(Icons.Rounded.Pin, "PIN", "Quicker to type, but short. It relies on the phone's security chip to stop guessing. 6 to 12 digits.", onClick = { method = "PIN" })
                }
                Text("Fingerprint unlock is switched on and off in Settings and carries on working after a change here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
            }
        }
    } else {
        SecretSetup(m, onBack = { method = null }) { secret ->
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.Default) { Vault.changeSecret(m, secret) }
                    secret.fill('0')
                    AppState.pop()
                    AppState.notice = "Your ${if (m == "PIN") "PIN" else "password"} has been changed."
                } catch (e: Throwable) {
                    error = "It could not be changed: ${e.message}"
                }
                busy = false
            }
        }
    }
    if (busy) BusyDialog("Saving…")
    error?.let { InfoDialog("LockBox", it) { error = null } }
}

@Composable
fun BackupScreen(activity: FragmentActivity, store: VaultStore) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val idx by store.index.collectAsState()
    var askPw by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var info by remember { mutableStateOf<String?>(null) }
    val used = remember(idx) { store.usedBytes() }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        LockManager.pickerDone()
        val password = pw.toCharArray()
        pw = ""
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "Writing the backup…"
        progress = 0f
        LockManager.hold()
        keepScreenOn(activity, true)
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                try {
                    (ctx.contentResolver.openOutputStream(uri) ?: throw java.io.IOException("Could not write there")).use { out ->
                        Vault.backupTo(out, password) { done, total -> progress = done.toFloat() / total }
                    }
                    store.update { it.copy(lastBackup = System.currentTimeMillis()) }
                    null
                } catch (e: Throwable) {
                    try { DocumentsContract.deleteDocument(ctx.contentResolver, uri) } catch (_: Exception) {}
                    e.message ?: "The backup could not be written"
                }
            }
            password.fill('0')
            LockManager.release()
            keepScreenOn(activity, false)
            busy = null
            info = if (err == null) "Backup written. Keep the file somewhere other than this phone, and don't forget its password." else "The backup failed: $err"
        }
    }

    Page("Back up and restore") { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text("Is backing up safe?", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Yes. The backup is one file that is encrypted on this phone, with a password you choose, before it goes anywhere. Whoever stores it (Google Drive, a computer, a memory stick) sees only scrambled data.\n\nIt is exactly as strong as that password, so make it long. If you forget it, the backup cannot be opened by anyone.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SectionCard {
                SettingRow(Icons.Rounded.Backup, "Make a backup file", "About ${humanSize(used)} · last backup: ${idx.lastBackup?.let { fmtDate(it) } ?: "never"}", onClick = { askPw = true })
            }
            SectionTitle("Restoring")
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        "A backup is restored when LockBox is first set up: on the first screen choose \"Restore from a backup file\", pick the file and type its password. That works on this phone or a new one.\n\nTo restore onto a phone that already has a LockBox, delete that LockBox first (Settings > Delete this LockBox).",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SectionTitle("Worth knowing")
            SectionCard {
                SettingRow(Icons.Rounded.Warning, "Uninstalling deletes the vault", "Everything in LockBox is stored inside the app. If the app is uninstalled, or the phone is reset or lost, a backup file is the only copy.")
                SettingRow(Icons.Rounded.CloudOff, "Not in the phone's own backup", "LockBox is left out of Google's and Samsung's automatic backups and phone-to-phone transfers on purpose. Use the backup file to move phones.")
            }
        }
    }

    if (askPw) {
        var a by remember { mutableStateOf("") }
        var b by remember { mutableStateOf("") }
        val (score, label) = passwordStrength(a)
        AlertDialog(
            onDismissRequest = { askPw = false }, title = { Text("Backup password") },
            text = {
                Column {
                    Text("Choose a password for this backup file. At least 10 characters. It can be different from your LockBox password. Write it down: if you forget it, nobody can open the backup.")
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(value = a, onValueChange = { a = it; LockManager.touch() }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
                    if (a.isNotEmpty()) Text(if (a.length < 10) "Too short" else label, style = MaterialTheme.typography.bodySmall, color = if (a.length < 10 || score < 2) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = b, onValueChange = { b = it; LockManager.touch() }, label = { Text("Password again") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
                }
            },
            confirmButton = {
                TextButton(enabled = a.length >= 10 && a == b, onClick = {
                    pw = a
                    askPw = false
                    LockManager.suspendForPicker()
                    create.launch("LockBox-backup-${SimpleDateFormat("yyyy-MM-dd", Locale.UK).format(Date())}.lbx")
                }) { Text("Choose where to save") }
            },
            dismissButton = { TextButton(onClick = { askPw = false }) { Text("Cancel") } },
        )
    }
    busy?.let { BusyDialog(it, progress) }
    info?.let { InfoDialog("Backup", it) { info = null } }
}

@Composable
fun IntrudersScreen() {
    var reload by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val entries by produceState<List<IntruderEntry>?>(null, reload) {
        value = withContext(Dispatchers.IO) { Vault.readIntruders() }
        Prefs.seenIntruderCount = Vault.intruderCount()
    }
    Page("Break-in log", actions = {
        if (!entries.isNullOrEmpty()) IconButton(onClick = { confirm = true }) { Icon(Icons.Rounded.Delete, "Clear log") }
    }) { pad ->
        val list = entries
        when {
            list == null -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> Column(Modifier.fillMaxSize().padding(pad).padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Rounded.VerifiedUser, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text("No wrong tries recorded.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(list, key = { it.file.name }) { e ->
                    SectionCard {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            val bmp = remember(e.file.name) { e.photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
                            if (bmp != null) Image(bmp.asImageBitmap(), "Photo taken", contentScale = ContentScale.Crop, modifier = Modifier.size(96.dp).clip(RoundedCornerShape(16.dp)))
                            else IconBubble(Icons.Rounded.PrivacyTip, Color(0xFFEF5350), 56)
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(fmtDate(e.time), fontWeight = FontWeight.SemiBold)
                                Text("Wrong try on: ${e.source}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (e.photo == null) Text("No photo", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirm) ConfirmDialog("Clear the break-in log?", "All entries and photos are removed.", "Clear", onDismiss = { confirm = false }) {
        Vault.clearIntruders(); confirm = false; reload++
    }
}

@Composable
fun HealthScreen(activity: FragmentActivity, store: VaultStore) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var bad by remember { mutableStateOf<List<VItem>?>(null) }
    var checked by remember { mutableIntStateOf(0) }
    var orphans by remember { mutableIntStateOf(0) }
    Page("Check all files") { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        "This opens every stored file from start to end and confirms it decrypts correctly and is the right size. Run it before you rely on a backup, or if the phone has had storage problems. Big vaults take a while.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(14.dp))
                    if (running) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text("Checking…", style = MaterialTheme.typography.bodySmall)
                    } else Button(onClick = {
                        running = true; bad = null; progress = 0f
                        LockManager.hold()
                        keepScreenOn(activity, true)
                        scope.launch {
                            val items = store.index.value.items
                            val failed = withContext(Dispatchers.IO) {
                                val out = ArrayList<VItem>()
                                items.forEachIndexed { i, item ->
                                    if (store.closed) return@withContext out
                                    if (!store.verifyBlob(item)) out.add(item)
                                    progress = (i + 1).toFloat() / items.size.coerceAtLeast(1)
                                }
                                orphans = try { store.removeOrphans() } catch (e: Exception) { 0 }
                                out
                            }
                            checked = items.size
                            bad = failed
                            running = false
                            LockManager.release()
                            keepScreenOn(activity, false)
                        }
                    }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Check now") }
                }
            }
            bad?.let { list ->
                SectionCard {
                    if (list.isEmpty()) SettingRow(Icons.Rounded.CheckCircle, "All $checked files are fine", if (orphans > 0) "$orphans leftover pieces from interrupted imports were cleared." else "Every file decrypted correctly.")
                    else {
                        SettingRow(Icons.Rounded.ReportProblem, "${list.size} of $checked files are damaged", "These could not be read back. If you have a backup from before, restore it.", danger = true)
                        list.take(50).forEach { SettingRow(null, it.name, humanSize(it.size)) }
                    }
                }
            }
        }
    }
}

@Composable
fun ChecksScreen() {
    val ctx = LocalContext.current
    val lines = remember { SecurityCheck.run(ctx) }
    Page("Security check") { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SectionCard {
                lines.forEach { l ->
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (l.ok) Icons.Rounded.CheckCircle else Icons.Rounded.ReportProblem, null, tint = if (l.ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(l.title)
                            Text(l.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            SectionTitle("How LockBox protects your files")
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        "• Every file, name, note and preview is encrypted with AES-256-GCM. Each file gets its own key.\n" +
                            "• Your PIN or password is stretched with Argon2id, which makes guessing slow and costly.\n" +
                            "• The main key is also locked to this phone's security hardware, so a copy of the storage is useless on another device.\n" +
                            "• The key is wiped from memory when LockBox locks.\n" +
                            "• Screenshots and the recent-apps preview are blocked.\n\n" +
                            "What it cannot do: protect an unlocked vault from spy software on a rooted phone, from someone watching you type, or from a short, guessable PIN. No app can honestly claim to be unhackable.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
fun AboutScreen(activity: FragmentActivity) {
    val ctx = LocalContext.current
    var info by remember { mutableStateOf<String?>(null) }
    Page("Updates and about") { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text("LockBox ${BuildConfig.VERSION_NAME}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "LockBox has no internet access, so it cannot check for updates by itself. New versions are published on its TorusApps.com page:",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(BuildConfig.UPDATE_URL, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("LockBox updates", BuildConfig.UPDATE_URL))
                            info = "Link copied."
                        }) { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy link") }
                        FilledTonalButton(onClick = {
                            try {
                                LockManager.touch()
                                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.UPDATE_URL)))
                            } catch (e: Exception) {
                                info = "No browser could be opened. Copy the link instead."
                            }
                        }) { Text("Open in browser") }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "If the version there is newer than ${BuildConfig.VERSION_NAME}, download the APK and open it. It installs over this one and your vault stays as it is. Only install LockBox from that page.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SectionTitle("TorusApps.com")
            SectionCard {
                SettingRow(Icons.Rounded.Language, "Website", uk.jj.lockbox.TorusLinks.PAGE.removePrefix("https://"), onClick = { openOutside(activity, uk.jj.lockbox.TorusLinks.PAGE) { info = it } })
                SettingRow(Icons.Rounded.Apps, "More apps", "All Jonathan Jackson's apps on torusapps.com", onClick = { openOutside(activity, uk.jj.lockbox.TorusLinks.HOME) { info = it } })
                SettingRow(Icons.Rounded.PrivacyTip, "Privacy policy", uk.jj.lockbox.TorusLinks.PRIVACY.removePrefix("https://"), onClick = { openOutside(activity, uk.jj.lockbox.TorusLinks.PRIVACY) { info = it } })
                SettingRow(Icons.Rounded.Email, "Email", uk.jj.lockbox.TorusLinks.EMAIL, onClick = { openOutside(activity, "mailto:" + uk.jj.lockbox.TorusLinks.EMAIL) { info = it } })
                SettingRow(Icons.Rounded.Code, "Open source (GPL-3.0)", "View source and licence", onClick = { openOutside(activity, uk.jj.lockbox.TorusLinks.SOURCE) { info = it } })
                SettingRow(Icons.Rounded.Person, uk.jj.lockbox.TorusLinks.DEVELOPER, "LockBox ${BuildConfig.VERSION_NAME}")
                SettingRow(null, uk.jj.lockbox.TorusLinks.CREDIT, null)
            }
            SectionTitle("Built with")
            SectionCard {
                SettingRow(null, "Tink (Google)", "Streaming AES-256-GCM encryption · Apache 2.0")
                SettingRow(null, "Bouncy Castle", "Argon2id key stretching · MIT")
                SettingRow(null, "AndroidX, Jetpack Compose, Media3, CameraX", "Apache 2.0")
                SettingRow(null, "Kotlin and kotlinx libraries", "Apache 2.0")
            }
        }
    }
    info?.let { InfoDialog("LockBox", it) { info = null } }
}

/** Opens a TorusApps.com page (or the email app) outside LockBox, which itself never goes online. */
private fun openOutside(activity: FragmentActivity, url: String, onFail: (String) -> Unit) {
    try {
        LockManager.touch()
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        onFail(if (url.startsWith("mailto:")) "No email app could be opened." else "No browser could be opened.")
    }
}

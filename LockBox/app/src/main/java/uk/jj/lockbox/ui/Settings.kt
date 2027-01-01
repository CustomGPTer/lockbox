// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

import uk.jj.lockbox.*
import uk.jj.lockbox.R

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
    if (Vault.method == "PIN") tr(R.string.lb_type_your_pin_on_the_calculator_alt)
    else tr(R.string.lb_hold_for_three_seconds_the_lock_alt)

private fun secondsLabel(s: Int) = when {
    s < 60 -> qty(R.plurals.lb_seconds, s, s)
    else -> qty(R.plurals.lb_minutes, s / 60, s / 60)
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
        if (!ok) info = tr(R.string.lb_without_the_camera_permission_lockbox_can)
        changed()
    }

    Page(tr(R.string.lb_settings)) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            key(tick) {
                SectionCard {
                    SettingRow(Icons.Rounded.Info, tr(R.string.lb_help_and_important_notes), tr(R.string.lb_how_to_get_back_in_what), onClick = { AppState.push(Screen.Help) })
                }
                SectionTitle(tr(R.string.lb_unlocking))
                SectionCard {
                    SettingRow(Icons.Rounded.Password, tr(R.string.lb_pin_or_password), if (Vault.method == "PIN") (if (Vault.hasBio) tr(R.string.lb_now_pin_fingerprint) else tr(R.string.lb_now_pin)) else (if (Vault.hasBio) tr(R.string.lb_now_password_fingerprint) else tr(R.string.lb_now_password)), onClick = { AppState.push(Screen.ChangeSecret) })
                    if (bioAvailable || Vault.hasBio) SwitchRow(Icons.Rounded.Fingerprint, tr(R.string.lb_fingerprint_unlock), tr(R.string.lb_your_pin_or_password_is_still), Vault.hasBio) { on ->
                        if (on) enrolBio(activity) { msg -> if (msg != null) info = msg; changed() } else { Vault.disableBio(); changed() }
                    }
                    SettingRow(Icons.Rounded.Key, tr(R.string.lb_new_recovery_code), tr(R.string.lb_replaces_the_old_one_which_stops), onClick = { dialog = "recovery" })
                }

                SectionTitle(tr(R.string.lb_locking))
                SectionCard {
                    SwitchRow(Icons.Rounded.ScreenLockPortrait, tr(R.string.lb_lock_when_the_phone_screen_turns), null, Prefs.lockOnScreenOff) { Prefs.lockOnScreenOff = it; changed() }
                    SettingRow(Icons.Rounded.Timer, tr(R.string.lb_lock_after_no_touches_for), secondsLabel(Prefs.autoLockSeconds), onClick = { dialog = "autolock" })
                    SwitchRow(Icons.Rounded.ScreenRotation, tr(R.string.lb_lock_when_placed_face_down), null, Prefs.faceDownLock) { Prefs.faceDownLock = it; LockManager.settingsChanged(); changed() }
                    SwitchRow(Icons.Rounded.Vibration, tr(R.string.lb_lock_when_shaken), null, Prefs.shakeLock) { Prefs.shakeLock = it; LockManager.settingsChanged(); changed() }
                    SettingRow(Icons.Rounded.Widgets, tr(R.string.lb_quick_lock), tr(R.string.lb_add_the_lockbox_tile_to_the), onClick = { info = tr(R.string.lb_quick_panel_swipe_down_twice_from) })
                }

                SectionTitle(tr(R.string.lb_wrong_tries_alt))
                SectionCard {
                    SwitchRow(Icons.Rounded.CameraFront, tr(R.string.lb_photo_on_a_wrong_try), tr(R.string.lb_takes_a_front_camera_photo_when), Prefs.intruderPhoto) { on ->
                        if (on && !IntruderCam.allowed(activity)) cameraPerm.launch(Manifest.permission.CAMERA) else { Prefs.intruderPhoto = on; changed() }
                    }
                    SettingRow(Icons.Rounded.DeleteForever, tr(R.string.lb_delete_everything_after_wrong_tries), if (Prefs.wipeAfter == 0) tr(R.string.lb_off) else qty(R.plurals.lb_after_wrong_tries_in_a_row_alt, Prefs.wipeAfter, Prefs.wipeAfter), onClick = { dialog = "wipe" }, danger = Prefs.wipeAfter != 0)
                    SettingRow(Icons.Rounded.PrivacyTip, tr(R.string.lb_break_in_log), qty(R.plurals.lb_recorded, Vault.intruderCount(), Vault.intruderCount()), onClick = { AppState.push(Screen.Intruders) })
                    Text(
                        tr(R.string.lb_after_3_wrong_tries_in_a_alt_alt),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }

                SectionTitle(tr(R.string.lb_disguise))
                SectionCard {
                    SettingRow(Icons.Rounded.Calculate, tr(R.string.lb_app_icon_and_name), if (Prefs.disguise == 0) tr(R.string.lb_lockbox_standard_icon) else tr(R.string.lb_shown_as_a_working_calculator, Disguise.NAMES[Prefs.disguise]), onClick = { dialog = "disguise" })
                    if (Prefs.disguise != 0) Text(
                        if (Vault.method == "PIN") tr(R.string.lb_to_open_lockbox_from_the_calculator) else tr(R.string.lb_to_open_lockbox_from_the_calculator_alt),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }

                SectionTitle(tr(R.string.lb_files))
                SectionCard {
                    SwitchRow(Icons.Rounded.AutoDelete, tr(R.string.lb_remove_originals_after_adding), tr(R.string.lb_you_are_still_asked_each_time), Prefs.removeOriginals) { Prefs.removeOriginals = it; changed() }
                    SwitchRow(Icons.Rounded.OpenInNew, tr(R.string.lb_allow_opening_in_other_apps), tr(R.string.lb_off_is_safest_when_on_you), Prefs.allowOpenWith) { on ->
                        if (on) dialog = "openwith" else { Prefs.allowOpenWith = false; changed() }
                    }
                    SettingRow(Icons.Rounded.ContentPaste, tr(R.string.lb_clear_copied_text_after), secondsLabel(Prefs.clipboardSeconds), onClick = { dialog = "clip" })
                }

                SectionTitle(tr(R.string.lb_safety))
                SectionCard {
                    SettingRow(Icons.Rounded.Backup, tr(R.string.lb_back_up_and_restore), tr(R.string.lb_one_encrypted_file_you_keep_wherever), onClick = { AppState.push(Screen.BackupScreen) })
                    SettingRow(Icons.Rounded.HealthAndSafety, tr(R.string.lb_check_all_files), tr(R.string.lb_proves_every_stored_file_can_still), onClick = { AppState.push(Screen.Health) })
                    SettingRow(Icons.Rounded.Security, tr(R.string.lb_security_check), tr(R.string.lb_looks_at_the_phone_and_this), onClick = { AppState.push(Screen.Checks) })
                }

                SectionTitle(tr(R.string.lb_look))
                SectionCard {
                    SettingRow(Icons.Rounded.Palette, tr(R.string.lb_theme), listOf(tr(R.string.lb_dark), tr(R.string.lb_light), tr(R.string.lb_same_as_phone))[Prefs.theme.coerceIn(0, 2)], onClick = { dialog = "theme" })
                }

                SectionTitle(tr(R.string.lb_about))
                SectionCard {
                    SettingRow(Icons.Rounded.Update, tr(R.string.lb_check_for_updates), tr(R.string.lb_version, BuildConfig.VERSION_NAME), onClick = { AppState.push(Screen.About) })
                    SettingRow(Icons.Rounded.DeleteForever, tr(R.string.lb_delete_this_lockbox), tr(R.string.lb_destroys_the_keys_and_everything_stored), danger = true, onClick = { dialog = "delete" })
                }
                SectionCard {
                    SettingRow(Icons.Rounded.Language, tr(R.string.language),
                        Language.options().first { it.first == Language.choice }.second,
                        onClick = { dialog = "language" })
                }
            }
        }
    }

    when (dialog) {
        "language" -> ChoiceDialog(tr(R.string.language), Language.options(), Language.choice, { dialog = null }, scroll = true) {
            dialog = null
            Language.select(it)
            changed()
        }
        "autolock" -> ChoiceDialog(tr(R.string.lb_lock_after_no_touches_for), listOf(15, 30, 60, 120, 300, 600, 1800).map { it to secondsLabel(it) }, Prefs.autoLockSeconds, { dialog = null }) { Prefs.autoLockSeconds = it; dialog = null; changed() }
        "clip" -> ChoiceDialog(tr(R.string.lb_clear_copied_text_after), listOf(15, 30, 60, 120).map { it to secondsLabel(it) }, Prefs.clipboardSeconds, { dialog = null }) { Prefs.clipboardSeconds = it; dialog = null; changed() }
        "theme" -> ChoiceDialog(tr(R.string.lb_theme), listOf(0 to tr(R.string.lb_dark), 1 to tr(R.string.lb_light), 2 to tr(R.string.lb_same_as_phone)), Prefs.theme, { dialog = null }) { Prefs.theme = it; AppState.theme = it; dialog = null; changed() }
        "wipe" -> ChoiceDialog(
            tr(R.string.lb_delete_everything_after), listOf(0 to tr(R.string.lb_off)) + listOf(5, 10, 15, 20).map { it to qty(R.plurals.lb_wrong_tries, it, it) }, Prefs.wipeAfter, { dialog = null },
        ) { if (it == 0) { Prefs.wipeAfter = 0; dialog = null; changed() } else { pendingPick = it; dialog = "wipeconfirm" } }
        "wipeconfirm" -> {
            val n = pendingPick
            ConfirmDialog(
                qty(R.plurals.lb_turn_on_delete_after_wrong_tries, n, n),
                tr(R.string.lb_anyone_who_picks_up_the_phone, n),
                tr(R.string.lb_turn_on), danger = true, onDismiss = { dialog = null },
            ) { Prefs.wipeAfter = n; dialog = null; changed() }
        }
        "openwith" -> ConfirmDialog(
            tr(R.string.lb_allow_opening_in_other_apps_alt),
            tr(R.string.lb_when_you_open_a_file_in),
            tr(R.string.lb_allow), onDismiss = { dialog = null },
        ) { Prefs.allowOpenWith = true; dialog = null; changed() }
        "disguise" -> ChoiceDialog(tr(R.string.lb_app_icon_and_name), Disguise.NAMES.mapIndexed { i, n -> i to if (i == 0) tr(R.string.lb_lockbox_standard_icon) else tr(R.string.lb_calculator_icon, n) }, Prefs.disguise, { dialog = null }) { pick ->
            dialog = null
            if (pick == 0) { Disguise.apply(ctx, 0); changed() } else { pendingPick = pick; dialog = "disguiseconfirm" }
        }
        "disguiseconfirm" -> {
            val pick = pendingPick.coerceIn(1, Disguise.NAMES.size - 1)
            var understood by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(tr(R.string.lb_show_lockbox_as, Disguise.NAMES[pick])) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(tr(R.string.lb_the_icon_changes_to_a_calculator))
                        Spacer(Modifier.height(10.dp))
                        Text(tr(R.string.lb_how_to_get_back_in), fontWeight = FontWeight.SemiBold)
                        Text(disguiseHowTo())
                        Spacer(Modifier.height(10.dp))
                        Text(
                            tr(R.string.lb_the_home_screen_can_take_a),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { understood = !understood }.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = understood, onCheckedChange = { understood = it })
                            Text(tr(R.string.lb_i_know_how_to_get_back))
                        }
                    }
                },
                confirmButton = { TextButton(enabled = understood, onClick = { Disguise.apply(ctx, pick); dialog = null; changed() }) { Text(tr(R.string.lb_turn_on)) } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text(tr(R.string.lb_cancel)) } },
            )
        }
        "recovery" -> ConfirmDialog(tr(R.string.lb_make_a_new_recovery_code), tr(R.string.lb_the_old_code_stops_working_straight), tr(R.string.lb_make_new_code), onDismiss = { dialog = null }) {
            dialog = null
            busy = tr(R.string.lb_making_a_new_code)
            scope.launch {
                try {
                    val code = withContext(Dispatchers.Default) { Vault.newRecoveryCode() }
                    AppState.recoveryCode = code
                } catch (e: Throwable) {
                    info = tr(R.string.lb_a_new_code_could_not_be, e.message)
                }
                busy = null
            }
        }
        "delete" -> {
            var typed by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { dialog = null }, title = { Text(tr(R.string.lb_delete_this_lockbox_alt)) },
                text = {
                    Column(Modifier.translationScroll()) {
                        Text(tr(R.string.lb_every_file_note_and_card_in))
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(value = typed, onValueChange = { typed = it }, singleLine = true)
                    }
                },
                confirmButton = {
                    TextButton(enabled = typed.trim() == "DELETE", onClick = {
                        dialog = null
                        Vault.wipe()
                        Disguise.apply(ctx, 0)
                    }) { Text(tr(R.string.lb_delete_everything), color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text(tr(R.string.lb_cancel)) } },
            )
        }
    }
    busy?.let { BusyDialog(it) }
    info?.let { InfoDialog(tr(R.string.app_name), it) { info = null } }
}

@Composable
fun ChangeSecretScreen() {
    val scope = rememberCoroutineScope()
    var method by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val m = method
    if (m == null) {
        Page(tr(R.string.lb_pin_or_password)) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
                Text(tr(R.string.lb_choose_what_to_unlock_with_from), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                SectionCard {
                    SettingRow(Icons.Rounded.Password, tr(R.string.lb_password), tr(R.string.lb_strongest_a_long_password_protects_the), onClick = { method = "PASSWORD" })
                    SettingRow(Icons.Rounded.Pin, "PIN", tr(R.string.lb_quicker_to_type_but_short_it), onClick = { method = "PIN" })
                }
                Text(tr(R.string.lb_fingerprint_unlock_is_switched_on_and), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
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
                    AppState.notice = (if (m == "PIN") tr(R.string.lb_your_pin_has_been_changed) else tr(R.string.lb_your_password_has_been_changed))
                } catch (e: Throwable) {
                    error = tr(R.string.lb_it_could_not_be_changed, e.message)
                }
                busy = false
            }
        }
    }
    if (busy) BusyDialog(tr(R.string.lb_saving))
    error?.let { InfoDialog(tr(R.string.app_name), it) { error = null } }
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
        busy = tr(R.string.lb_writing_the_backup)
        progress = 0f
        LockManager.hold()
        keepScreenOn(activity, true)
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                try {
                    (ctx.contentResolver.openOutputStream(uri) ?: throw java.io.IOException(tr(R.string.lb_could_not_write_there))).use { out ->
                        Vault.backupTo(out, password) { done, total -> progress = done.toFloat() / total }
                    }
                    store.update { it.copy(lastBackup = System.currentTimeMillis()) }
                    null
                } catch (e: Throwable) {
                    try { DocumentsContract.deleteDocument(ctx.contentResolver, uri) } catch (_: Exception) {}
                    e.message ?: tr(R.string.lb_the_backup_could_not_be_written)
                }
            }
            password.fill('0')
            LockManager.release()
            keepScreenOn(activity, false)
            busy = null
            info = if (err == null) tr(R.string.lb_backup_written_keep_the_file_somewhere) else tr(R.string.lb_the_backup_failed, err)
        }
    }

    Page(tr(R.string.lb_back_up_and_restore)) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text(tr(R.string.lb_is_backing_up_safe), fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        tr(R.string.lb_yes_the_backup_is_one_file),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SectionCard {
                SettingRow(Icons.Rounded.Backup, tr(R.string.lb_make_a_backup_file), idx.lastBackup?.let { tr(R.string.lb_about_last_backup, humanSize(used), fmtDate(it)) } ?: tr(R.string.lb_about_last_backup_never, humanSize(used)), onClick = { askPw = true })
            }
            SectionTitle(tr(R.string.lb_restoring_alt))
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        tr(R.string.lb_a_backup_is_restored_when_lockbox),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SectionTitle(tr(R.string.lb_worth_knowing))
            SectionCard {
                SettingRow(Icons.Rounded.Warning, tr(R.string.lb_uninstalling_deletes_the_vault), tr(R.string.lb_everything_in_lockbox_is_stored_inside_alt))
                SettingRow(Icons.Rounded.CloudOff, tr(R.string.lb_not_in_the_phone_s_own), tr(R.string.lb_lockbox_is_left_out_of_google))
            }
        }
    }

    if (askPw) {
        var a by remember { mutableStateOf("") }
        var b by remember { mutableStateOf("") }
        val (score, label) = passwordStrength(a)
        AlertDialog(
            onDismissRequest = { askPw = false }, title = { Text(tr(R.string.lb_backup_password)) },
            text = {
                Column(Modifier.translationScroll()) {
                    Text(tr(R.string.lb_choose_a_password_for_this_backup))
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(value = a, onValueChange = { a = it; LockManager.touch() }, label = { Text(tr(R.string.lb_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
                    if (a.isNotEmpty()) Text(if (a.length < 10) tr(R.string.lb_too_short) else label, style = MaterialTheme.typography.bodySmall, color = if (a.length < 10 || score < 2) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = b, onValueChange = { b = it; LockManager.touch() }, label = { Text(tr(R.string.lb_password_again)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
                }
            },
            confirmButton = {
                TextButton(enabled = a.length >= 10 && a == b, onClick = {
                    pw = a
                    askPw = false
                    LockManager.suspendForPicker()
                    create.launch("LockBox-backup-${SimpleDateFormat("yyyy-MM-dd", Locale.UK).format(Date())}.lbx")
                }) { Text(tr(R.string.lb_choose_where_to_save)) }
            },
            dismissButton = { TextButton(onClick = { askPw = false }) { Text(tr(R.string.lb_cancel)) } },
        )
    }
    busy?.let { BusyDialog(it, progress) }
    info?.let { InfoDialog(tr(R.string.lb_backup), it) { info = null } }
}

@Composable
fun IntrudersScreen() {
    var reload by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val entries by produceState<List<IntruderEntry>?>(null, reload) {
        value = withContext(Dispatchers.IO) { Vault.readIntruders() }
        Prefs.seenIntruderCount = Vault.intruderCount()
    }
    Page(tr(R.string.lb_break_in_log), actions = {
        if (!entries.isNullOrEmpty()) IconButton(onClick = { confirm = true }) { Icon(Icons.Rounded.Delete, tr(R.string.lb_clear_log)) }
    }) { pad ->
        val list = entries
        when {
            list == null -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> Column(Modifier.fillMaxSize().padding(pad).translationScroll().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Rounded.VerifiedUser, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text(tr(R.string.lb_no_wrong_tries_recorded), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(list, key = { it.file.name }) { e ->
                    SectionCard {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            val bmp = remember(e.file.name) { e.photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
                            if (bmp != null) Image(bmp.asImageBitmap(), tr(R.string.lb_photo_taken), contentScale = ContentScale.Crop, modifier = Modifier.size(96.dp).clip(RoundedCornerShape(16.dp)))
                            else IconBubble(Icons.Rounded.PrivacyTip, Color(0xFFEF5350), 56)
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(fmtDate(e.time), fontWeight = FontWeight.SemiBold)
                                Text(tr(R.string.lb_wrong_try_on, attemptLabel(e.source)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (e.photo == null) Text(tr(R.string.lb_no_photo), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirm) ConfirmDialog(tr(R.string.lb_clear_the_break_in_log), tr(R.string.lb_all_entries_and_photos_are_removed), tr(R.string.lb_clear), onDismiss = { confirm = false }) {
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
    Page(tr(R.string.lb_check_all_files)) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        tr(R.string.lb_this_opens_every_stored_file_from),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(14.dp))
                    if (running) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text(tr(R.string.lb_checking), style = MaterialTheme.typography.bodySmall)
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
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp, max = if (Language.translated) androidx.compose.ui.unit.Dp.Infinity else 52.dp)) { Text(tr(R.string.lb_check_now)) }
                }
            }
            bad?.let { list ->
                SectionCard {
                    if (list.isEmpty()) SettingRow(Icons.Rounded.CheckCircle, qty(R.plurals.lb_all_files_are_fine, checked, checked), if (orphans > 0) qty(R.plurals.lb_leftover_pieces_from_interrupted_imports_were, orphans, orphans) else tr(R.string.lb_every_file_decrypted_correctly))
                    else {
                        SettingRow(Icons.Rounded.ReportProblem, qty(R.plurals.lb_of_files_are_damaged, list.size, list.size, checked), tr(R.string.lb_these_could_not_be_read_back), danger = true)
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
    Page(tr(R.string.lb_security_check)) { pad ->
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
            SectionTitle(tr(R.string.lb_how_lockbox_protects_your_files))
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        tr(R.string.lb_every_file_name_note_and_preview),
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
    Page(tr(R.string.lb_updates_and_about)) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SectionCard {
                Column(Modifier.padding(18.dp)) {
                    Text(tr(R.string.lb_lockbox, BuildConfig.VERSION_NAME), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        tr(R.string.lb_lockbox_has_no_internet_access_so),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(BuildConfig.UPDATE_URL, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    @Composable fun links() {
                        Button(onClick = {
                            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText(tr(R.string.lb_lockbox_updates), BuildConfig.UPDATE_URL))
                            info = tr(R.string.lb_link_copied)
                        }) { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr(R.string.lb_copy_link)) }
                        FilledTonalButton(onClick = {
                            try {
                                LockManager.touch()
                                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.UPDATE_URL)))
                            } catch (e: Exception) {
                                info = tr(R.string.lb_no_browser_could_be_opened_copy)
                            }
                        }) { Text(tr(R.string.lb_open_in_browser)) }
                    }
                    if (Language.translated) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) { links() }
                    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { links() }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        tr(R.string.lb_if_the_version_there_is_newer, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SectionTitle("TorusApps.com")
            SectionCard {
                SettingRow(Icons.Rounded.Language, tr(R.string.lb_website), uk.jj.lockbox.TorusLinks.PAGE.removePrefix("https://"), onClick = { openOutside(activity, uk.jj.lockbox.TorusLinks.PAGE) { info = it } })
                SettingRow(Icons.Rounded.Apps, tr(R.string.lb_more_apps), tr(R.string.lb_all_jonathan_jackson_s_apps_on), onClick = { openOutside(activity, uk.jj.lockbox.TorusLinks.HOME) { info = it } })
                SettingRow(Icons.Rounded.PrivacyTip, tr(R.string.lb_privacy_policy), uk.jj.lockbox.TorusLinks.PRIVACY.removePrefix("https://"), onClick = { openOutside(activity, uk.jj.lockbox.TorusLinks.PRIVACY) { info = it } })
                SettingRow(Icons.Rounded.Email, tr(R.string.lb_email), uk.jj.lockbox.TorusLinks.EMAIL, onClick = { openOutside(activity, "mailto:" + uk.jj.lockbox.TorusLinks.EMAIL) { info = it } })
                SettingRow(Icons.Rounded.Code, tr(R.string.lb_open_source_gpl_3_0), tr(R.string.lb_view_source_and_licence), onClick = { openOutside(activity, uk.jj.lockbox.TorusLinks.SOURCE) { info = it } })
                SettingRow(Icons.Rounded.Person, uk.jj.lockbox.TorusLinks.DEVELOPER, tr(R.string.lb_lockbox, BuildConfig.VERSION_NAME))
                SettingRow(null, uk.jj.lockbox.TorusLinks.CREDIT, null)
            }
            SectionTitle(tr(R.string.lb_built_with))
            SectionCard {
                SettingRow(null, "Tink (Google)", "Streaming AES-256-GCM encryption · Apache 2.0")
                SettingRow(null, "Bouncy Castle", "Argon2id key stretching · MIT")
                SettingRow(null, "AndroidX, Jetpack Compose, Media3, CameraX", "Apache 2.0")
                SettingRow(null, "Kotlin and kotlinx libraries", "Apache 2.0")
            }
        }
    }
    info?.let { InfoDialog(tr(R.string.app_name), it) { info = null } }
}

/** Opens a TorusApps.com page (or the email app) outside LockBox, which itself never goes online. */
private fun openOutside(activity: FragmentActivity, url: String, onFail: (String) -> Unit) {
    try {
        LockManager.touch()
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        onFail(if (url.startsWith("mailto:")) tr(R.string.lb_no_email_app_could_be_opened) else tr(R.string.lb_no_browser_could_be_opened))
    }
}

private fun attemptLabel(code: String): String = when (code) {
    "Calculator" -> tr(R.string.calc_a)
    "Lock screen" -> tr(R.string.lb_lock_screen)
    "Recovery code" -> tr(R.string.lb_recovery_code)
    else -> code
}


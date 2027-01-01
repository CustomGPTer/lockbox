// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

import uk.jj.lockbox.*
import uk.jj.lockbox.R

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import uk.jj.lockbox.LockManager
import uk.jj.lockbox.vault.Prefs
import uk.jj.lockbox.vault.Vault

/** Shown once, straight after setting up, before anything is put in the vault. */
@Composable
fun StartNotesScreen(activity: FragmentActivity, onDone: () -> Unit) {
    var ticked by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        LockManager.hold()
        keepScreenOn(activity, true)
        onDispose { LockManager.release(); keepScreenOn(activity, false) }
    }
    BackHandler { }
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(tr(R.string.lb_before_you_put_anything_in), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(6.dp))
        Text(tr(R.string.lb_four_things_that_protect_you_from), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(12.dp))
        SectionCard {
            SettingRow(Icons.Rounded.DeleteForever, tr(R.string.lb_uninstalling_lockbox_deletes_everything_in_it), tr(R.string.lb_so_does_clearing_its_storage_or), danger = true)
            SettingRow(Icons.Rounded.Backup, tr(R.string.lb_make_a_backup_file_and_keep), tr(R.string.lb_settings_back_up_and_restore_it))
            SettingRow(Icons.Rounded.Key, (if (Vault.method == "PIN") tr(R.string.lb_nobody_can_reset_your_pin) else tr(R.string.lb_nobody_can_reset_your_password)), tr(R.string.lb_there_is_no_account_and_no_alt))
            SettingRow(Icons.Rounded.CloudOff, tr(R.string.lb_adding_a_file_does_not_remove), tr(R.string.lb_lockbox_removes_the_original_when_it))
        }
        Text(tr(R.string.lb_you_can_read_these_again_any), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp)).clickable { ticked = !ticked }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = ticked, onCheckedChange = { ticked = it })
            Text(tr(R.string.lb_i_have_read_and_understood_these))
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onDone, enabled = ticked, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 54.dp, max = if (Language.translated) androidx.compose.ui.unit.Dp.Infinity else 54.dp)) { Text(tr(R.string.lb_open_my_lockbox)) }
    }
}

@Composable
fun HelpScreen() {
    val isPin = Vault.method == "PIN"
    Page(tr(R.string.lb_help_and_important_notes)) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            SectionTitle(tr(R.string.lb_what_deletes_your_lockbox))
            SectionCard {
                SettingRow(Icons.Rounded.DeleteForever, tr(R.string.lb_uninstalling_the_app), tr(R.string.lb_everything_in_lockbox_is_stored_inside), danger = true)
                SettingRow(Icons.Rounded.DeleteForever, tr(R.string.lb_clearing_storage_or_data), tr(R.string.lb_in_the_phone_s_settings_apps), danger = true)
                SettingRow(Icons.Rounded.DeleteForever, tr(R.string.lb_resetting_or_losing_the_phone), tr(R.string.lb_a_factory_reset_a_lost_phone), danger = true)
                SettingRow(Icons.Rounded.Info, tr(R.string.lb_updating_is_safe), tr(R.string.lb_installing_a_newer_lockbox_over_the))
            }

            SectionTitle(tr(R.string.lb_keeping_a_safe_copy))
            SectionCard {
                SettingRow(Icons.Rounded.Backup, tr(R.string.lb_make_a_backup_file), tr(R.string.lb_settings_back_up_and_restore_make))
                SettingRow(Icons.Rounded.Key, tr(R.string.lb_don_t_lose_the_backup_password), tr(R.string.lb_the_backup_is_encrypted_with_the))
                SettingRow(Icons.Rounded.Update, tr(R.string.lb_make_a_new_one_when_things), tr(R.string.lb_a_backup_holds_what_was_in))
                SettingRow(Icons.Rounded.CloudOff, tr(R.string.lb_the_phone_s_own_backup_does), tr(R.string.lb_google_backup_samsung_cloud_and_smart))
            }

            SectionTitle(tr(R.string.lb_getting_in))
            SectionCard {
                if (isPin) SettingRow(Icons.Rounded.CheckCircle, tr(R.string.lb_tap_the_tick_after_your_pin), tr(R.string.lb_a_pin_can_be_6_to))
                SettingRow(Icons.Rounded.Fingerprint, (if (isPin) tr(R.string.lb_fingerprint_needs_your_pin_first_after) else tr(R.string.lb_fingerprint_needs_your_password_first_after)), (if (isPin) tr(R.string.lb_after_the_phone_has_been_switched) else tr(R.string.lb_after_the_phone_has_been_switched_alt)))
                SettingRow(Icons.Rounded.Timer, tr(R.string.lb_wrong_tries_make_you_wait), (if (isPin) tr(R.string.lb_after_3_wrong_tries_in_a) else tr(R.string.lb_after_3_wrong_tries_in_a_alt)))
                SettingRow(Icons.Rounded.Key, (if (isPin) tr(R.string.lb_forgotten_your_pin) else tr(R.string.lb_forgotten_your_password)), (if (isPin) tr(R.string.lb_on_the_lock_screen_tap_forgot) else tr(R.string.lb_on_the_lock_screen_tap_forgot_alt)))
                SettingRow(Icons.Rounded.Key, tr(R.string.lb_lost_the_recovery_code), tr(R.string.lb_while_you_can_still_get_in))
                if (Prefs.wipeAfter > 0) SettingRow(Icons.Rounded.DeleteForever, tr(R.string.lb_delete_after_wrong_tries_is_on), qty(R.plurals.lb_after_wrong_tries_in_a_row, Prefs.wipeAfter, Prefs.wipeAfter), danger = true)
            }

            SectionTitle(tr(R.string.lb_calculator_disguise))
            SectionCard {
                SettingRow(Icons.Rounded.Calculate, if (Prefs.disguise != 0) tr(R.string.lb_the_disguise_is_on) else tr(R.string.lb_the_disguise_is_off), tr(R.string.lb_when_on_lockbox_shows_on_the))
                SettingRow(Icons.Rounded.LockOpen, tr(R.string.lb_how_to_open_lockbox_from_the), if (isPin) tr(R.string.lb_type_your_pin_on_the_calculator) else tr(R.string.lb_hold_for_three_seconds_the_lock))
                SettingRow(Icons.Rounded.Info, tr(R.string.lb_what_still_shows_the_real_name), tr(R.string.lb_the_phone_s_settings_apps_list))
                SettingRow(Icons.Rounded.Settings, tr(R.string.lb_turning_it_off), tr(R.string.lb_settings_disguise_app_icon_and_name))
            }

            SectionTitle(tr(R.string.lb_adding_and_taking_out_files))
            SectionCard {
                SettingRow(Icons.Rounded.Add, tr(R.string.lb_adding), tr(R.string.lb_tap_or_add_files_or_use))
                SettingRow(Icons.Rounded.CloudOff, tr(R.string.lb_other_copies_are_not_removed), tr(R.string.lb_lockbox_removes_the_original_when_the))
                SettingRow(Icons.Rounded.Delete, tr(R.string.lb_recycle_bin), tr(R.string.lb_deleted_files_wait_in_lockbox_s))
                SettingRow(Icons.Rounded.FileDownload, tr(R.string.lb_saving_a_copy_outside), tr(R.string.lb_a_copy_saved_outside_lockbox_is))
                SettingRow(Icons.Rounded.OpenInNew, tr(R.string.lb_opening_in_another_app), tr(R.string.lb_off_unless_you_allow_it_in))
            }

            SectionTitle(tr(R.string.lb_locking))
            SectionCard {
                SettingRow(Icons.Rounded.Lock, tr(R.string.lb_lockbox_locks_itself), qty(R.plurals.lb_when_the_phone_screen_turns_off, Prefs.autoLockSeconds, Prefs.autoLockSeconds))
                SettingRow(Icons.Rounded.Shield, tr(R.string.lb_what_lockbox_cannot_do), tr(R.string.lb_it_cannot_protect_an_open_vault))
            }
        }
    }
}

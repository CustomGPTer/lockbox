// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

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
        Text("Before you put anything in", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(6.dp))
        Text("Four things that protect you from losing what you store.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(12.dp))
        SectionCard {
            SettingRow(Icons.Rounded.DeleteForever, "Uninstalling LockBox deletes everything in it", "So does clearing its storage or data in the phone's Settings > Apps, and resetting the phone. The files live inside the app and nowhere else.", danger = true)
            SettingRow(Icons.Rounded.Backup, "Make a backup file and keep it off this phone", "Settings > Back up and restore. It is the only spare copy. The phone's own backup and Smart Switch do not copy LockBox, on purpose.")
            SettingRow(Icons.Rounded.Key, "Nobody can reset your ${if (Vault.method == "PIN") "PIN" else "password"}", "There is no account and no email reset. If you forget it and have lost the recovery code you just wrote down, the contents are gone for good.")
            SettingRow(Icons.Rounded.CloudOff, "Adding a file does not remove other copies", "LockBox removes the original when it can. Copies in Google Photos, OneDrive or the Gallery recycle bin stay there until you delete them yourself.")
        }
        Text("You can read these again any time in Settings > Help and important notes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp)).clickable { ticked = !ticked }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = ticked, onCheckedChange = { ticked = it })
            Text("I have read and understood these")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onDone, enabled = ticked, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(54.dp)) { Text("Open my LockBox") }
    }
}

@Composable
fun HelpScreen() {
    val isPin = Vault.method == "PIN"
    val secret = if (isPin) "PIN" else "password"
    Page("Help and important notes") { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            SectionTitle("What deletes your LockBox")
            SectionCard {
                SettingRow(Icons.Rounded.DeleteForever, "Uninstalling the app", "Everything in LockBox is stored inside the app. Uninstalling it deletes the lot, with no way back except a backup file.", danger = true)
                SettingRow(Icons.Rounded.DeleteForever, "Clearing storage or data", "In the phone's Settings > Apps > LockBox > Storage, \"Clear data\" or \"Clear storage\" does the same as uninstalling. \"Clear cache\" is safe.", danger = true)
                SettingRow(Icons.Rounded.DeleteForever, "Resetting or losing the phone", "A factory reset, a lost phone or a broken phone all take the vault with them.", danger = true)
                SettingRow(Icons.Rounded.Info, "Updating is safe", "Installing a newer LockBox over the top keeps everything. Never uninstall first.")
            }

            SectionTitle("Keeping a safe copy")
            SectionCard {
                SettingRow(Icons.Rounded.Backup, "Make a backup file", "Settings > Back up and restore > Make a backup file. Choose a password for it, then choose where to save it. Keep it somewhere other than this phone: a computer, a memory stick or cloud storage.")
                SettingRow(Icons.Rounded.Key, "Don't lose the backup password", "The backup is encrypted with the password you give it. If you forget that password, nobody can open the backup.")
                SettingRow(Icons.Rounded.Update, "Make a new one when things change", "A backup holds what was in LockBox when it was made. Make a fresh one after adding anything you would not want to lose.")
                SettingRow(Icons.Rounded.CloudOff, "The phone's own backup does not cover LockBox", "Google backup, Samsung Cloud and Smart Switch all leave LockBox out, so your files are never copied anywhere without you choosing it. To move to a new phone: make a backup file, install LockBox on the new phone, and choose \"Restore from a backup file\" on its first screen.")
            }

            SectionTitle("Getting in")
            SectionCard {
                if (isPin) SettingRow(Icons.Rounded.CheckCircle, "Tap the tick after your PIN", "A PIN can be 6 to 12 digits, so LockBox waits for you to tap the tick before it checks.")
                SettingRow(Icons.Rounded.Fingerprint, "Fingerprint needs your $secret first after a restart", "After the phone has been switched off and on, enter your $secret once. Fingerprint works again after that. If you add or remove a fingerprint on the phone, fingerprint unlock switches itself off; turn it back on in Settings.")
                SettingRow(Icons.Rounded.Timer, "Wrong tries make you wait", "After 3 wrong tries in a row there is a 30 second wait, then longer each time, up to 3 hours. Restarting the phone or changing its clock does not shorten a wait. The right $secret clears it.")
                SettingRow(Icons.Rounded.Key, "Forgotten your $secret?", "On the lock screen tap \"Forgot ${if (isPin) "PIN" else "password"}?\" and type the 20-character recovery code you wrote down at setup. You are then asked to choose a new $secret. Without the $secret and without the code there is no way in, for you or anyone else.")
                SettingRow(Icons.Rounded.Key, "Lost the recovery code?", "While you can still get in, go to Settings > New recovery code and write the new one down. The old one stops working.")
                if (Prefs.wipeAfter > 0) SettingRow(Icons.Rounded.DeleteForever, "Delete after wrong tries is ON", "After ${Prefs.wipeAfter} wrong tries in a row everything is deleted. Change this in Settings > Wrong tries.", danger = true)
            }

            SectionTitle("Calculator disguise")
            SectionCard {
                SettingRow(Icons.Rounded.Calculate, if (Prefs.disguise != 0) "The disguise is ON" else "The disguise is off", "When on, LockBox shows on the home screen as a calculator and opens as a real one.")
                SettingRow(Icons.Rounded.LockOpen, "How to open LockBox from the calculator", disguiseHowTo().replaceFirstChar { it.uppercase() })
                SettingRow(Icons.Rounded.Info, "What still shows the real name", "The phone's Settings > Apps list still says LockBox. The Share menu entry, quick panel tile and widget are hidden while the disguise is on.")
                SettingRow(Icons.Rounded.Settings, "Turning it off", "Settings > Disguise > App icon and name > LockBox (standard icon).")
            }

            SectionTitle("Adding and taking out files")
            SectionCard {
                SettingRow(Icons.Rounded.Add, "Adding", "Tap + or \"Add files\", or use Share from another app. Each file is encrypted, read back and checked before the original is touched.")
                SettingRow(Icons.Rounded.CloudOff, "Other copies are not removed", "LockBox removes the original when the phone lets it and tells you when it could not. Copies in Google Photos, OneDrive or the Gallery recycle bin stay until you delete them yourself.")
                SettingRow(Icons.Rounded.Delete, "Recycle bin", "Deleted files wait in LockBox's own recycle bin for 30 days, then they are removed for good.")
                SettingRow(Icons.Rounded.FileDownload, "Saving a copy outside", "A copy saved outside LockBox is an ordinary, unprotected file. The file also stays in LockBox.")
                SettingRow(Icons.Rounded.OpenInNew, "Opening in another app", "Off unless you allow it in Settings. The other app can read the file and may keep its own copy.")
            }

            SectionTitle("Locking")
            SectionCard {
                SettingRow(Icons.Rounded.Lock, "LockBox locks itself", "When the phone screen turns off, and after ${Prefs.autoLockSeconds} seconds without a touch. Change both in Settings > Locking. Notes save themselves as you type; a card is only saved when you tap the tick.")
                SettingRow(Icons.Rounded.Shield, "What LockBox cannot do", "It cannot protect an open vault from spy software on a rooted phone, from someone watching you type, or from a short PIN that is easy to guess. No app can honestly promise to be unhackable.")
            }
        }
    }
}

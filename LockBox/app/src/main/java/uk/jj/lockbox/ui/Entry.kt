// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

import uk.jj.lockbox.*
import uk.jj.lockbox.R

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.lockbox.Clip
import uk.jj.lockbox.LockManager
import uk.jj.lockbox.crypto.RecoveryCode
import uk.jj.lockbox.crypto.unb64
import uk.jj.lockbox.sec.Bio
import uk.jj.lockbox.sec.IntruderCam
import uk.jj.lockbox.util.CalcEngine
import uk.jj.lockbox.vault.Backup
import uk.jj.lockbox.vault.LockState
import uk.jj.lockbox.vault.Prefs
import uk.jj.lockbox.vault.UnlockResult
import uk.jj.lockbox.vault.Vault

fun pinProblem(pin: String): String? {
    if (pin.length < Vault.MIN_PIN) return tr(R.string.lb_use_at_least_digits, Vault.MIN_PIN)
    if (pin.all { it == pin[0] }) return tr(R.string.lb_that_pin_is_too_easy_to)
    val up = pin.zipWithNext().all { (a, b) -> b - a == 1 }
    val down = pin.zipWithNext().all { (a, b) -> a - b == 1 }
    if (up || down) return tr(R.string.lb_that_pin_is_too_easy_to)
    return null
}

fun passwordStrength(p: String): Pair<Int, String> {
    var classes = 0
    if (p.any { it.isLowerCase() }) classes++
    if (p.any { it.isUpperCase() }) classes++
    if (p.any { it.isDigit() }) classes++
    if (p.any { !it.isLetterOrDigit() }) classes++
    val score = when {
        p.length < 8 -> 0
        p.length >= 16 || (p.length >= 12 && classes >= 3) -> 3
        p.length >= 10 && classes >= 2 -> 2
        else -> 1
    }
    return score to listOf(tr(R.string.lb_too_short), tr(R.string.lb_fair), tr(R.string.lb_good), tr(R.string.lb_strong))[score]
}

fun fmtWait(ms: Long): String {
    val s = (ms + 999) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun PadKey(label: String?, icon: ImageVector?, enabled: Boolean, tint: Color? = null, desc: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.size(74.dp).clip(CircleShape)
            .background(if (label != null) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (label != null) Text(label, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.4f))
        else if (icon != null) Icon(icon, desc, tint = (tint ?: MaterialTheme.colorScheme.onSurface).copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(30.dp))
    }
}

@Composable
fun PinPad(enabled: Boolean, onDigit: (Char) -> Unit, onBack: () -> Unit, onOk: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        listOf("123", "456", "789").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                row.forEach { d -> PadKey(d.toString(), null, enabled) { onDigit(d) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
            PadKey(null, Icons.Rounded.Backspace, enabled, desc = tr(R.string.lb_delete)) { onBack() }
            PadKey("0", null, enabled) { onDigit('0') }
            PadKey(null, Icons.Rounded.CheckCircle, enabled, MaterialTheme.colorScheme.primary, desc = tr(R.string.lb_ok)) { onOk() }
        }
        Text(tr(R.string.lb_tap_the_tick_when_you_ve), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun PinDots(count: Int) {
    Row(Modifier.height(22.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (count == 0) Box(Modifier.size(12.dp))
        repeat(count) { Box(Modifier.size(12.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface)) }
    }
}

@Composable
private fun EntryHeader(title: String, subtitle: String) {
    Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
    Spacer(Modifier.height(14.dp))
    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
}

// ------------------------------------------------------------------ lock screen

@Composable
fun LockScreen(activity: FragmentActivity) {
    val scope = rememberCoroutineScope()
    val isPin = Vault.method == "PIN"
    var pin by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var waitMs by remember { mutableLongStateOf(Vault.remainingWaitMs()) }
    var recovery by remember { mutableStateOf(false) }
    var bioOk by remember { mutableStateOf(Vault.bioAllowedNow) }

    LaunchedEffect(Unit) {
        while (true) {
            waitMs = Vault.remainingWaitMs()
            bioOk = Vault.bioAllowedNow
            delay(500)
        }
    }

    fun attempt(secret: CharArray, viaRecovery: Boolean = false) {
        if (busy) return
        busy = true
        msg = null
        scope.launch {
            val r = withContext(Dispatchers.Default) { Vault.unlock(secret, if (viaRecovery) "Recovery code" else "Lock screen", viaRecovery) }
            secret.fill('0')
            busy = false
            pin = ""; pw = ""
            when (r) {
                is UnlockResult.Ok -> {}
                is UnlockResult.Wrong -> {
                    val entry = Vault.lastIntruderFile()
                    IntruderCam.capture(activity) { jpeg -> Vault.attachIntruderPhoto(entry, "Lock screen", jpeg) }
                    val limit = Prefs.wipeAfter
                    val fails = Vault.failCount
                    msg = when {
                        limit > 0 -> qty(R.plurals.lb_wrong_tries_left_before_everything_is, limit - fails, limit - fails)
                        viaRecovery -> tr(R.string.lb_that_recovery_code_is_not_right)
                        else -> (if (isPin) tr(R.string.lb_wrong_pin) else tr(R.string.lb_wrong_password))
                    }
                    waitMs = Vault.remainingWaitMs()
                }
                is UnlockResult.Wait -> waitMs = r.ms
                is UnlockResult.Wiped -> msg = tr(R.string.lb_too_many_wrong_tries_the_vault)
                is UnlockResult.Failed -> msg = r.message
            }
        }
    }

    fun doBio() {
        val slot = Vault.keyFile?.bio ?: return
        val cipher = Bio.unlockCipher(slot)
        if (cipher == null) {
            Vault.disableBio()
            bioOk = false
            msg = tr(R.string.lb_fingerprint_unlock_was_switched_off_because)
            return
        }
        Bio.prompt(activity, tr(R.string.lb_unlock), tr(R.string.lb_confirm_it_s_you), cipher, onOk = { c ->
            scope.launch {
                val r = withContext(Dispatchers.Default) {
                    try { Vault.unlockWithBio(c.doFinal(slot.ct.unb64())) } catch (e: Exception) { UnlockResult.Failed((if (isPin) tr(R.string.lb_fingerprint_unlock_failed_use_your_pin) else tr(R.string.lb_fingerprint_unlock_failed_use_your_password))) }
                }
                if (r is UnlockResult.Failed) msg = r.message
            }
        }, onFail = { if (it != null) msg = it })
    }

    LaunchedEffect(Unit) { if (Vault.bioAllowedNow) doBio() }

    val waiting = waitMs > 0
    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(28.dp))
        EntryHeader(
            tr(R.string.app_name),
            when {
                waiting -> tr(R.string.lb_too_many_wrong_tries_try_again, fmtWait(waitMs))
                busy -> tr(R.string.lb_checking)
                isPin -> tr(R.string.lb_enter_your_pin_then_tap_the)
                else -> tr(R.string.lb_enter_your_password)
            },
        )
        Spacer(Modifier.height(18.dp))
        Box(Modifier.heightIn(min = 44.dp).padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
            else if (msg != null) Text(msg!!, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(8.dp))
        if (isPin) {
            PinDots(pin.length)
            Spacer(Modifier.height(26.dp))
            PinPad(
                enabled = !busy && !waiting,
                onDigit = { if (pin.length < 12) pin += it },
                onBack = { pin = pin.dropLast(1) },
                onOk = { if (pin.length >= 4) attempt(pin.toCharArray()) },
            )
        } else {
            OutlinedTextField(
                value = pw, onValueChange = { pw = it }, enabled = !busy && !waiting, singleLine = true,
                label = { Text(tr(R.string.lb_password)) },
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { if (pw.isNotEmpty()) attempt(pw.toCharArray()) }),
                trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, tr(R.string.lb_show)) } },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = { attempt(pw.toCharArray()) }, enabled = pw.isNotEmpty() && !busy && !waiting, modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).heightIn(min = 52.dp, max = if (Language.translated) androidx.compose.ui.unit.Dp.Infinity else 52.dp)) {
                Text(tr(R.string.lb_unlock))
            }
        }
        Spacer(Modifier.height(18.dp))
        if (Vault.hasBio) {
            if (bioOk) {
                FilledTonalButton(onClick = { doBio() }, enabled = !busy) {
                    Icon(Icons.Rounded.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text(tr(R.string.lb_use_fingerprint))
                }
            } else if (!waiting) {
                Text(
                    (if (isPin) tr(R.string.lb_fingerprint_works_once_you_ve_entered) else tr(R.string.lb_fingerprint_works_once_you_ve_entered_alt)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 40.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = { recovery = true }, enabled = !busy && !waiting) { Text(if (isPin) tr(R.string.lb_forgot_pin) else tr(R.string.lb_forgot_password)) }
    }

    if (recovery) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { recovery = false },
            title = { Text(tr(R.string.lb_recovery_code)) },
            text = {
                Column(Modifier.translationScroll()) {
                    Text(tr(R.string.lb_type_the_20_character_code_you))
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = code, onValueChange = { code = it.uppercase(java.util.Locale.ROOT) }, singleLine = true,
                        placeholder = { Text("XXXXX-XXXXX-XXXXX-XXXXX") },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = RecoveryCode.looksComplete(code), onClick = { recovery = false; attempt(RecoveryCode.normalise(code), true) }) { Text(tr(R.string.lb_unlock)) }
            },
            dismissButton = { TextButton(onClick = { recovery = false }) { Text(tr(R.string.lb_cancel)) } },
        )
    }
}

// ------------------------------------------------------------------ choosing and setting the PIN or password

class MethodChoice(val method: String, val bio: Boolean)

@Composable
fun MethodPicker(bioAvailable: Boolean, current: MethodChoice?, onPick: (MethodChoice) -> Unit) {
    @Composable
    fun option(title: String, body: String, badge: String?, m: MethodChoice, enabled: Boolean = true) {
        val selected = current != null && current.method == m.method && current.bio == m.bio
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).clip(RoundedCornerShape(22.dp)).clickable(enabled = enabled) { onPick(m) },
            shape = RoundedCornerShape(22.dp),
            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.45f), modifier = Modifier.weight(1f))
                    if (badge != null) Pill(badge, if (m.bio) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(4.dp))
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    option(tr(R.string.lb_password_fingerprint), if (bioAvailable) tr(R.string.lb_a_long_password_protects_the_files) else tr(R.string.lb_a_long_password_protects_the_files_alt), tr(R.string.lb_best), MethodChoice("PASSWORD", true), bioAvailable)
    option(tr(R.string.lb_password_only), tr(R.string.lb_strongest_against_someone_who_takes_the), tr(R.string.lb_strong), MethodChoice("PASSWORD", false))
    option(tr(R.string.lb_pin_fingerprint), if (bioAvailable) tr(R.string.lb_quick_a_pin_is_short_so) else tr(R.string.lb_quick_a_pin_is_short_so_alt), null, MethodChoice("PIN", true), bioAvailable)
    option(tr(R.string.lb_pin_only), tr(R.string.lb_quickest_to_set_up_weakest_of), null, MethodChoice("PIN", false))
}

@Composable
fun SecretSetup(method: String, onBack: () -> Unit, onDone: (CharArray) -> Unit) {
    val isPin = method == "PIN"
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var show by remember { mutableStateOf(false) }
    BackHandler { if (confirming) { confirming = false; second = ""; error = null } else onBack() }
    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            IconButton(onClick = { if (confirming) { confirming = false; second = ""; error = null } else onBack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr(R.string.lb_back)) }
        }
        EntryHeader(
            if (isPin) (if (confirming) tr(R.string.lb_enter_the_pin_again) else tr(R.string.lb_choose_a_pin)) else tr(R.string.lb_choose_a_password),
            if (isPin) tr(R.string.lb_6_to_12_digits_avoid_dates) else tr(R.string.lb_at_least_8_characters_longer_is),
        )
        Spacer(Modifier.height(14.dp))
        Box(Modifier.heightIn(min = 40.dp).padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
            if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
        if (isPin) {
            val cur = if (confirming) second else first
            PinDots(cur.length)
            Spacer(Modifier.height(26.dp))
            PinPad(
                enabled = true,
                onDigit = { d -> error = null; if (confirming) { if (second.length < 12) second += d } else if (first.length < 12) first += d },
                onBack = { if (confirming) second = second.dropLast(1) else first = first.dropLast(1) },
                onOk = {
                    if (!confirming) {
                        val p = pinProblem(first)
                        if (p != null) { error = p; first = "" } else confirming = true
                    } else if (second == first) onDone(first.toCharArray())
                    else { error = tr(R.string.lb_the_two_pins_don_t_match); first = ""; second = ""; confirming = false }
                },
            )
        } else {
            val (score, label) = passwordStrength(first)
            OutlinedTextField(
                value = first, onValueChange = { first = it; error = null }, singleLine = true, label = { Text(tr(R.string.lb_password)) },
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, tr(R.string.lb_show)) } },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            )
            if (first.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(
                        progress = { (score + 1) / 4f }, modifier = Modifier.weight(1f).height(6.dp).clip(CircleShape),
                        color = listOf(MaterialTheme.colorScheme.error, Color(0xFFE0A030), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)[score],
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = second, onValueChange = { second = it; error = null }, singleLine = true, label = { Text(tr(R.string.lb_password_again)) },
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            )
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = {
                    when {
                        first.length < 8 -> error = tr(R.string.lb_use_at_least_8_characters)
                        first != second -> error = tr(R.string.lb_the_two_passwords_don_t_match)
                        else -> onDone(first.toCharArray())
                    }
                },
                enabled = first.isNotEmpty() && second.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).heightIn(min = 52.dp, max = if (Language.translated) androidx.compose.ui.unit.Dp.Infinity else 52.dp),
            ) { Text(tr(R.string.lb_continue)) }
        }
    }
}

// ------------------------------------------------------------------ first run

@Composable
fun Onboarding(activity: FragmentActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf("welcome") }
    var choice by remember { mutableStateOf<MethodChoice?>(null) }
    var restoredMk by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var restoreUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val bioAvailable = remember { Bio.available(ctx) }

    val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) restoreUri = uri }

    when (step) {
        "welcome" -> Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(36.dp))
            IconBubble(Icons.Rounded.Lock, MaterialTheme.colorScheme.primary, 84)
            Spacer(Modifier.height(20.dp))
            Text(tr(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
            Text(tr(R.string.lb_a_private_encrypted_folder), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(28.dp))
            SectionCard(Modifier.padding(horizontal = 0.dp)) {
                SettingRow(Icons.Rounded.Shield, tr(R.string.lb_encrypted_on_this_phone), tr(R.string.lb_every_file_is_scrambled_with_aes))
                SettingRow(Icons.Rounded.WifiOff, tr(R.string.lb_no_internet_access), tr(R.string.lb_lockbox_has_no_internet_permission_nothing))
                SettingRow(Icons.Rounded.Key, tr(R.string.lb_only_you_hold_the_key), tr(R.string.lb_there_is_no_account_and_no))
            }
            Spacer(Modifier.height(24.dp))
            Button(onClick = { restoredMk = null; step = "method" }, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp, max = if (Language.translated) androidx.compose.ui.unit.Dp.Infinity else 54.dp)) { Text(tr(R.string.lb_create_my_lockbox)) }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { pickBackup.launch(arrayOf("*/*")) }) { Text(tr(R.string.lb_restore_from_a_backup_file)) }
        }

        "method" -> Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState())) {
            BackHandler { step = "welcome" }
            Row(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { step = "welcome" }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr(R.string.lb_back)) }
                Text(tr(R.string.lb_how_do_you_want_to_unlock), style = MaterialTheme.typography.titleLarge)
            }
            if (restoredMk != null) Text(
                tr(R.string.lb_backup_restored_now_choose_how_to),
                color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
            )
            MethodPicker(bioAvailable, choice) { choice = it }
            Spacer(Modifier.height(10.dp))
            Button(onClick = { step = "secret" }, enabled = choice != null, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 54.dp, max = if (Language.translated) androidx.compose.ui.unit.Dp.Infinity else 54.dp)) { Text(tr(R.string.lb_continue)) }
            Text(
                tr(R.string.lb_you_can_change_this_later_in), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp),
            )
        }

        "secret" -> SecretSetup(choice!!.method, onBack = { step = "method" }) { secret ->
            busy = tr(R.string.lb_creating_your_lockbox)
            scope.launch {
                try {
                    val picked = choice!!
                    withContext(Dispatchers.Default) {
                        Vault.create(picked.method, secret, restoredMk) { code ->
                            AppState.startNotes = true
                            AppState.offerBio = picked.bio
                            AppState.recoveryCode = code
                        }
                    }
                    secret.fill('0')
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    error = tr(R.string.lb_lockbox_could_not_be_created, e.message)
                    step = "method"
                }
                busy = null
            }
        }
    }

    restoreUri?.let { uri ->
        var pw by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { restoreUri = null },
            title = { Text(tr(R.string.lb_backup_password)) },
            text = {
                Column(Modifier.translationScroll()) {
                    Text(tr(R.string.lb_type_the_password_you_chose_when))
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = pw, onValueChange = { pw = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = pw.isNotEmpty(), onClick = {
                    restoreUri = null
                    busy = tr(R.string.lb_restoring)
                    progress = 0f
                    keepScreenOn(activity, true)
                    scope.launch {
                        try {
                            val total = try { ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L } catch (e: Exception) { 0L }
                            val mk = withContext(Dispatchers.IO) {
                                Vault.files.root.deleteRecursively()
                                (ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException(tr(R.string.lb_could_not_open_the_file))).use { inp ->
                                    Backup.restore(inp, pw.toCharArray(), Vault.files, total) { done, all -> if (all > 0) progress = done.toFloat() / all }
                                }
                            }
                            restoredMk = mk
                            step = "method"
                        } catch (e: Throwable) {
                            Vault.files.root.deleteRecursively()
                            error = e.message ?: tr(R.string.lb_the_backup_could_not_be_restored)
                        }
                        busy = null; progress = null
                        keepScreenOn(activity, false)
                    }
                }) { Text(tr(R.string.lb_restore)) }
            },
            dismissButton = { TextButton(onClick = { restoreUri = null }) { Text(tr(R.string.lb_cancel)) } },
        )
    }
    busy?.let { BusyDialog(it, progress) }
    error?.let { InfoDialog(tr(R.string.lb_something_went_wrong), it) { error = null } }
}

@Composable
fun RecoveryCodeScreen(activity: FragmentActivity, code: String, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var ticked by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        LockManager.hold()
        keepScreenOn(activity, true)
        onDispose {
            LockManager.release()
            keepScreenOn(activity, false)
        }
    }
    BackHandler { }
    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(20.dp))
        IconBubble(Icons.Rounded.Key, MaterialTheme.colorScheme.tertiary, 68)
        Spacer(Modifier.height(16.dp))
        Text(tr(R.string.lb_your_recovery_code), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(
            tr(R.string.lb_write_this_down_on_paper_and),
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                code.split("-").chunked(2).forEach { pair ->
                    Text(pair.joinToString("  -  "), fontFamily = FontFamily.Monospace, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                }
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = { Clip.copy(ctx, code) }) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr(R.string.lb_copy_clears_itself_afterwards))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            tr(R.string.lb_anyone_who_has_this_code_can),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { ticked = !ticked }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = ticked, onCheckedChange = { ticked = it })
            Text(tr(R.string.lb_i_have_written_the_code_down))
        }
        Spacer(Modifier.height(10.dp))
        Button(onClick = onDone, enabled = ticked, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp, max = if (Language.translated) androidx.compose.ui.unit.Dp.Infinity else 54.dp)) { Text(tr(R.string.lb_continue)) }
    }
}

fun enrolBio(activity: FragmentActivity, onDone: (String?) -> Unit) {
    try {
        val cipher = Bio.enrolCipher(activity)
        Bio.prompt(activity, tr(R.string.lb_turn_on_fingerprint_unlock), tr(R.string.lb_scan_your_fingerprint), cipher, onOk = { c ->
            try {
                Vault.enableBio { mk -> Bio.slotFrom(c, mk) }
                onDone(null)
            } catch (e: Exception) {
                onDone(tr(R.string.lb_fingerprint_unlock_could_not_be_switched, e.message))
            }
        }, onFail = { onDone(it ?: tr(R.string.lb_fingerprint_unlock_was_not_switched_on)) })
    } catch (e: Exception) {
        onDone(tr(R.string.lb_fingerprint_unlock_is_not_available_on))
    }
}

// ------------------------------------------------------------------ calculator disguise

@Composable
fun CalculatorScreen(activity: FragmentActivity) {
    val scope = rememberCoroutineScope()
    var expr by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var justEvaluated by remember { mutableStateOf(false) }
    val bg = Color(0xFF000000)
    val keyBg = Color(0xFF1C1C1E)
    val opColor = Color(0xFF7BD88F)

    fun press(k: String) {
        if (justEvaluated && (k[0].isDigit() || k == ".")) { expr = ""; result = "" }
        justEvaluated = false
        when (k) {
            "C" -> { expr = ""; result = "" }
            "⌫" -> expr = expr.dropLast(1)
            "( )" -> {
                val open = expr.count { it == '(' } - expr.count { it == ')' }
                val last = expr.lastOrNull()
                expr += if (open > 0 && last != null && (last.isDigit() || last == ')' || last == '%')) ")" else "("
            }
            else -> if (expr.length < 60) expr += k
        }
    }

    fun doEquals() {
        if (expr.isEmpty()) return
        val secret = expr.length in 4..12 && expr.all { it.isDigit() }
        result = try { CalcEngine.evaluate(expr) } catch (e: CalcEngine.CalcError) { tr(e.textId) }
        justEvaluated = true
        if (secret && Vault.state.value == LockState.LOCKED && Vault.method == "PIN") {
            val wait = Vault.remainingWaitMs()
            if (wait > 0) { result = tr(R.string.lb_wait, fmtWait(wait)); return }
            val pin = expr.toCharArray()
            scope.launch {
                val r = withContext(Dispatchers.Default) { Vault.unlock(pin, "Calculator") }
                pin.fill('0')
                when (r) {
                    is UnlockResult.Wrong -> {
                        val entry = Vault.lastIntruderFile()
                        IntruderCam.capture(activity) { jpeg -> Vault.attachIntruderPhoto(entry, "Calculator", jpeg) }
                    }
                    else -> {}
                }
            }
        }
    }

    @Composable
    fun Display(area: Modifier, wide: Boolean) {
        Column(area.fillMaxWidth().padding(horizontal = 10.dp), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.End) {
            Text(
                Language.decimal(expr.ifEmpty { "0" }), color = Color.White, fontSize = if (expr.length > 14) 30.sp else 44.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, lineHeight = 48.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(if (result.firstOrNull()?.let { it.isDigit() || it == '-' } == true) Language.decimal(result) else result, color = Color(0xFF9A9AA0), fontSize = if (Language.translated && result.length > 16) 17.sp else if (wide) 22.sp else 26.sp, maxLines = if (wide || Language.translated) 3 else 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(18.dp))
        }
    }

    @Composable
    fun Keys(area: Modifier, wide: Boolean) {
        val spacing = if (wide) 6.dp else 12.dp
        val rows = listOf(
            listOf("C", "( )", "%", "÷"), listOf("7", "8", "9", "×"), listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"), listOf("⌫", "0", ".", "="),
        )
        Column(area, verticalArrangement = Arrangement.spacedBy(spacing)) {
            rows.forEach { row ->
                Row(if (wide) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    row.forEach { k ->
                        val isOp = k in listOf("÷", "×", "−", "+", "%", "( )")
                        val base = Modifier.weight(1f).then(if (wide) Modifier.fillMaxHeight() else Modifier.aspectRatio(1.15f)).clip(RoundedCornerShape(50))
                            .background(if (k == "=") Color(0xFF2E7D4F) else keyBg)
                        val mod = if (k == "=") base.pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown()
                                var held = false
                                val up = try {
                                    withTimeout(2500) { waitForUpOrCancellation() }
                                } catch (e: PointerEventTimeoutCancellationException) {
                                    held = true
                                    null
                                }
                                if (held) AppState.revealed = true else if (up != null) doEquals()
                            }
                        } else base.clickable { press(k) }
                        Box(mod, contentAlignment = Alignment.Center) {
                            Text(
                                Language.decimal(k), fontSize = if (wide) 21.sp else if (k == "( )") 24.sp else 30.sp,
                                color = when { k == "C" -> Color(0xFFFF6B6B); k == "=" -> Color.White; isOp -> opColor; else -> Color.White },
                            )
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(bg).systemBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp)) {
        if (maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Display(Modifier.weight(0.43f).fillMaxHeight(), true)
                Keys(Modifier.weight(0.57f).fillMaxHeight(), true)
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Display(Modifier.weight(1f), false)
                Keys(Modifier, false)
            }
        }
    }
}

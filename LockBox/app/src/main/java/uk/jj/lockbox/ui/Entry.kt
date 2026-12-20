// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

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
    if (pin.length < Vault.MIN_PIN) return "Use at least ${Vault.MIN_PIN} digits."
    if (pin.all { it == pin[0] }) return "That PIN is too easy to guess."
    val up = pin.zipWithNext().all { (a, b) -> b - a == 1 }
    val down = pin.zipWithNext().all { (a, b) -> a - b == 1 }
    if (up || down) return "That PIN is too easy to guess."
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
    return score to listOf("Too short", "Fair", "Good", "Strong")[score]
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
            PadKey(null, Icons.Rounded.Backspace, enabled, desc = "Delete") { onBack() }
            PadKey("0", null, enabled) { onDigit('0') }
            PadKey(null, Icons.Rounded.CheckCircle, enabled, MaterialTheme.colorScheme.primary, desc = "OK") { onOk() }
        }
        Text("Tap the tick when you've finished", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        limit > 0 -> "Wrong. ${limit - fails} ${if (limit - fails == 1) "try" else "tries"} left before everything is deleted."
                        viaRecovery -> "That recovery code is not right."
                        else -> "Wrong ${if (isPin) "PIN" else "password"}."
                    }
                    waitMs = Vault.remainingWaitMs()
                }
                is UnlockResult.Wait -> waitMs = r.ms
                is UnlockResult.Wiped -> msg = "Too many wrong tries. The vault has been deleted."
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
            msg = "Fingerprint unlock was switched off because the fingerprints on this phone changed. Turn it on again in Settings."
            return
        }
        Bio.prompt(activity, "Unlock", "Confirm it's you", cipher, onOk = { c ->
            scope.launch {
                val r = withContext(Dispatchers.Default) {
                    try { Vault.unlockWithBio(c.doFinal(slot.ct.unb64())) } catch (e: Exception) { UnlockResult.Failed("Fingerprint unlock failed. Use your ${if (isPin) "PIN" else "password"}.") }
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
            "LockBox",
            when {
                waiting -> "Too many wrong tries. Try again in ${fmtWait(waitMs)}."
                busy -> "Checking…"
                isPin -> "Enter your PIN, then tap the tick"
                else -> "Enter your password"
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
                label = { Text("Password") },
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { if (pw.isNotEmpty()) attempt(pw.toCharArray()) }),
                trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Show") } },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = { attempt(pw.toCharArray()) }, enabled = pw.isNotEmpty() && !busy && !waiting, modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).height(52.dp)) {
                Text("Unlock")
            }
        }
        Spacer(Modifier.height(18.dp))
        if (Vault.hasBio) {
            if (bioOk) {
                FilledTonalButton(onClick = { doBio() }, enabled = !busy) {
                    Icon(Icons.Rounded.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Use fingerprint")
                }
            } else if (!waiting) {
                Text(
                    "Fingerprint works once you've entered your ${if (isPin) "PIN" else "password"} after a restart.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 40.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = { recovery = true }, enabled = !busy && !waiting) { Text(if (isPin) "Forgot PIN?" else "Forgot password?") }
    }

    if (recovery) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { recovery = false },
            title = { Text("Recovery code") },
            text = {
                Column {
                    Text("Type the 20-character code you wrote down when you set LockBox up. It is the only other way in.")
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = code, onValueChange = { code = it.uppercase() }, singleLine = true,
                        placeholder = { Text("XXXXX-XXXXX-XXXXX-XXXXX") },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = RecoveryCode.looksComplete(code), onClick = { recovery = false; attempt(RecoveryCode.normalise(code), true) }) { Text("Unlock") }
            },
            dismissButton = { TextButton(onClick = { recovery = false }) { Text("Cancel") } },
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
                    if (badge != null) Pill(badge, if (badge == "Best") MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(4.dp))
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val noBio = if (bioAvailable) "" else " No fingerprint is set up on this phone."
    option("Password + fingerprint", "A long password protects the files. Fingerprint gets you in quickly day to day.$noBio", "Best", MethodChoice("PASSWORD", true), bioAvailable)
    option("Password only", "Strongest against someone who takes the phone apart. Slower to type every time.", "Strong", MethodChoice("PASSWORD", false))
    option("PIN + fingerprint", "Quick. A PIN is short, so it relies on the phone's security chip to stop guessing.$noBio", null, MethodChoice("PIN", true), bioAvailable)
    option("PIN only", "Quickest to set up, weakest of the four. 6 to 12 digits.", null, MethodChoice("PIN", false))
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
            IconButton(onClick = { if (confirming) { confirming = false; second = ""; error = null } else onBack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        }
        EntryHeader(
            if (isPin) (if (confirming) "Enter the PIN again" else "Choose a PIN") else "Choose a password",
            if (isPin) "6 to 12 digits. Avoid dates and simple patterns." else "At least 8 characters. Longer is stronger: three or four random words work well.",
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
                    else { error = "The two PINs don't match. Start again."; first = ""; second = ""; confirming = false }
                },
            )
        } else {
            val (score, label) = passwordStrength(first)
            OutlinedTextField(
                value = first, onValueChange = { first = it; error = null }, singleLine = true, label = { Text("Password") },
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Show") } },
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
                value = second, onValueChange = { second = it; error = null }, singleLine = true, label = { Text("Password again") },
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            )
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = {
                    when {
                        first.length < 8 -> error = "Use at least 8 characters."
                        first != second -> error = "The two passwords don't match."
                        else -> onDone(first.toCharArray())
                    }
                },
                enabled = first.isNotEmpty() && second.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).height(52.dp),
            ) { Text("Continue") }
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
            Text("LockBox", style = MaterialTheme.typography.headlineLarge)
            Text("A private, encrypted folder", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(28.dp))
            SectionCard(Modifier.padding(horizontal = 0.dp)) {
                SettingRow(Icons.Rounded.Shield, "Encrypted on this phone", "Every file is scrambled with AES-256 before it is stored. Without your PIN or password it cannot be read.")
                SettingRow(Icons.Rounded.WifiOff, "No internet access", "LockBox has no internet permission. Nothing can be sent anywhere.")
                SettingRow(Icons.Rounded.Key, "Only you hold the key", "There is no account and no reset by email. If you lose your PIN or password and your recovery code, the contents are gone for good.")
            }
            Spacer(Modifier.height(24.dp))
            Button(onClick = { restoredMk = null; step = "method" }, modifier = Modifier.fillMaxWidth().height(54.dp)) { Text("Create my LockBox") }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { pickBackup.launch(arrayOf("*/*")) }) { Text("Restore from a backup file") }
        }

        "method" -> Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState())) {
            BackHandler { step = "welcome" }
            Row(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { step = "welcome" }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text("How do you want to unlock?", style = MaterialTheme.typography.titleLarge)
            }
            if (restoredMk != null) Text(
                "Backup restored. Now choose how to unlock it on this phone.",
                color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
            )
            MethodPicker(bioAvailable, choice) { choice = it }
            Spacer(Modifier.height(10.dp))
            Button(onClick = { step = "secret" }, enabled = choice != null, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(54.dp)) { Text("Continue") }
            Text(
                "You can change this later in Settings.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp),
            )
        }

        "secret" -> SecretSetup(choice!!.method, onBack = { step = "method" }) { secret ->
            busy = "Creating your LockBox…"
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
                    error = "LockBox could not be created: ${e.message}"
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
            title = { Text("Backup password") },
            text = {
                Column {
                    Text("Type the password you chose when you made this backup.")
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
                    busy = "Restoring…"
                    progress = 0f
                    keepScreenOn(activity, true)
                    scope.launch {
                        try {
                            val total = try { ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L } catch (e: Exception) { 0L }
                            val mk = withContext(Dispatchers.IO) {
                                Vault.files.root.deleteRecursively()
                                (ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Could not open the file")).use { inp ->
                                    Backup.restore(inp, pw.toCharArray(), Vault.files, total) { done, all -> if (all > 0) progress = done.toFloat() / all }
                                }
                            }
                            restoredMk = mk
                            step = "method"
                        } catch (e: Throwable) {
                            Vault.files.root.deleteRecursively()
                            error = e.message ?: "The backup could not be restored."
                        }
                        busy = null; progress = null
                        keepScreenOn(activity, false)
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { restoreUri = null }) { Text("Cancel") } },
        )
    }
    busy?.let { BusyDialog(it, progress) }
    error?.let { InfoDialog("Something went wrong", it) { error = null } }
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
        Text("Your recovery code", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Write this down on paper and keep it somewhere safe. If you forget your PIN or password, this code is the only other way in.",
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
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy (clears itself afterwards)")
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Anyone who has this code can open your LockBox, so don't keep it as a photo or a note on this phone. It won't be shown again; you can make a new one in Settings.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { ticked = !ticked }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = ticked, onCheckedChange = { ticked = it })
            Text("I have written the code down")
        }
        Spacer(Modifier.height(10.dp))
        Button(onClick = onDone, enabled = ticked, modifier = Modifier.fillMaxWidth().height(54.dp)) { Text("Continue") }
    }
}

fun enrolBio(activity: FragmentActivity, onDone: (String?) -> Unit) {
    try {
        val cipher = Bio.enrolCipher(activity)
        Bio.prompt(activity, "Turn on fingerprint unlock", "Scan your fingerprint", cipher, onOk = { c ->
            try {
                Vault.enableBio { mk -> Bio.slotFrom(c, mk) }
                onDone(null)
            } catch (e: Exception) {
                onDone("Fingerprint unlock could not be switched on: ${e.message}")
            }
        }, onFail = { onDone(it ?: "Fingerprint unlock was not switched on. You can turn it on in Settings.") })
    } catch (e: Exception) {
        onDone("Fingerprint unlock is not available on this phone right now.")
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
        result = try { CalcEngine.evaluate(expr) } catch (e: CalcEngine.CalcError) { e.message ?: "Error" }
        justEvaluated = true
        if (secret && Vault.state.value == LockState.LOCKED && Vault.method == "PIN") {
            val wait = Vault.remainingWaitMs()
            if (wait > 0) { result = "Wait ${fmtWait(wait)}"; return }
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

    Column(Modifier.fillMaxSize().background(bg).systemBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.End) {
            Text(
                expr.ifEmpty { "0" }, color = Color.White, fontSize = if (expr.length > 14) 30.sp else 44.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, lineHeight = 48.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(result, color = Color(0xFF9A9AA0), fontSize = 26.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(18.dp))
        }
        val rows = listOf(
            listOf("C", "( )", "%", "÷"), listOf("7", "8", "9", "×"), listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"), listOf("⌫", "0", ".", "="),
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { k ->
                        val isOp = k in listOf("÷", "×", "−", "+", "%", "( )")
                        val base = Modifier.weight(1f).aspectRatio(1.15f).clip(RoundedCornerShape(50))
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
                                k, fontSize = if (k == "( )") 24.sp else 30.sp,
                                color = when { k == "C" -> Color(0xFFFF6B6B); k == "=" -> Color.White; isOp -> opColor; else -> Color.White },
                            )
                        }
                    }
                }
            }
        }
    }
}

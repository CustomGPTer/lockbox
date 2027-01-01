// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

import uk.jj.lockbox.*
import uk.jj.lockbox.R
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.jj.lockbox.io.Thumbs
import uk.jj.lockbox.vault.Kind
import uk.jj.lockbox.vault.Prefs
import uk.jj.lockbox.vault.Vault
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val Blue = Color(0xFF3E91FF)
val BlueLight = Color(0xFF0381FE)

private val DarkScheme = darkColorScheme(
    primary = Blue, onPrimary = Color.White,
    primaryContainer = Color(0xFF12305A), onPrimaryContainer = Color(0xFFD6E6FF),
    secondary = Color(0xFF8AB4F8), onSecondary = Color(0xFF06223F),
    secondaryContainer = Color(0xFF1E2A3A), onSecondaryContainer = Color(0xFFD6E6FF),
    tertiary = Color(0xFF5FD6A0),
    background = Color(0xFF000000), onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF000000), onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF1C1C1E), onSurfaceVariant = Color(0xFFA1A1A8),
    surfaceContainerLowest = Color(0xFF000000), surfaceContainerLow = Color(0xFF121214),
    surfaceContainer = Color(0xFF171719), surfaceContainerHigh = Color(0xFF202023), surfaceContainerHighest = Color(0xFF2A2A2E),
    outline = Color(0xFF4A4A50), outlineVariant = Color(0xFF2C2C30),
    error = Color(0xFFFF6B6B), onError = Color(0xFF3A0A0A), errorContainer = Color(0xFF4A1414), onErrorContainer = Color(0xFFFFDAD6),
)

private val LightScheme = lightColorScheme(
    primary = BlueLight, onPrimary = Color.White,
    primaryContainer = Color(0xFFD9EAFF), onPrimaryContainer = Color(0xFF00264D),
    secondary = Color(0xFF3A6EA5), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3EEFA), onSecondaryContainer = Color(0xFF0B2A4A),
    tertiary = Color(0xFF138A5B),
    background = Color(0xFFF2F2F6), onBackground = Color(0xFF111113),
    surface = Color(0xFFF2F2F6), onSurface = Color(0xFF111113),
    surfaceVariant = Color(0xFFE6E6EB), onSurfaceVariant = Color(0xFF63636B),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFAFAFC),
    surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFFFFFFF), surfaceContainerHighest = Color(0xFFEDEDF2),
    outline = Color(0xFFB4B4BC), outlineVariant = Color(0xFFDCDCE2),
    error = Color(0xFFD32F2F),
)

@Composable
fun LockBoxTheme(dark: Boolean, content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = base.copy(
            headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.SemiBold),
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(20.dp),
            large = RoundedCornerShape(26.dp), extraLarge = RoundedCornerShape(30.dp),
        ),
        content = content,
    )
}

sealed interface Filter {
    data class ByKind(val kind: Kind) : Filter
    data class InFolder(val id: String?) : Filter
    data object Favourites : Filter
    data object Bin : Filter
}

sealed interface Screen {
    data object Home : Screen
    data class Browse(val filter: Filter) : Screen
    data class Photos(val ids: List<String>, val start: Int) : Screen
    data class Play(val id: String) : Screen
    data class Pdf(val id: String) : Screen
    data class Text(val id: String) : Screen
    data object Notes : Screen
    data class NoteEdit(val id: String?) : Screen
    data object Cards : Screen
    data class CardEdit(val id: String?, val type: String) : Screen
    data object Settings : Screen
    data object ChangeSecret : Screen
    data object BackupScreen : Screen
    data object Intruders : Screen
    data object Health : Screen
    data object Checks : Screen
    data object About : Screen
    data object Help : Screen
}

/** Everything the screens share that is not vault content. */
object AppState {
    val stack: SnapshotStateList<Screen> = mutableStateListOf(Screen.Home)
    var revealed by mutableStateOf(false)
    var theme by mutableIntStateOf(0)
    var recoveryCode by mutableStateOf<String?>(null)
    var offerBio by mutableStateOf(false)
    var startNotes by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)
    val pendingShare: SnapshotStateList<Uri> = mutableStateListOf()

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun reset() {
        stack.clear(); stack.add(Screen.Home)
        revealed = false
        recoveryCode = null
        offerBio = false
        startNotes = false
    }
}

fun fmtDate(t: Long): String = SimpleDateFormat("d MMM yyyy, HH:mm", Language.locale).format(Date(t))
fun fmtDay(t: Long): String = SimpleDateFormat("d MMM yyyy", Language.locale).format(Date(t))
fun fmtDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)? = { AppState.pop() },
    actions: @Composable RowScope.() -> Unit = {},
    floating: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (Language.translated) FittedLabel(title, MaterialTheme.typography.titleLarge, 2)
                    else Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr(R.string.lb_back)) }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = floating,
        containerColor = MaterialTheme.colorScheme.background,
        content = content,
    )
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) { Column(Modifier.padding(vertical = 6.dp), content = content) }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 32.dp, top = 14.dp, bottom = 2.dp),
    )
}

@Composable
fun SettingRow(
    icon: ImageVector?, title: String, subtitle: String? = null, onClick: (() -> Unit)? = null,
    danger: Boolean = false, trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            val titleColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            if (Language.translated && title.length > 10 && title.none { it.isWhitespace() }) {
                CompositionLocalProvider(LocalContentColor provides titleColor) {
                    FittedLabel(title, MaterialTheme.typography.bodyLarge, 2)
                }
            } else Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
        else if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SwitchRow(icon: ImageVector?, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(icon, title, subtitle, onClick = { onChange(!checked) }, trailing = { Switch(checked = checked, onCheckedChange = onChange) })
}

@Composable
fun ConfirmDialog(
    title: String, text: String, confirm: String, danger: Boolean = false,
    onDismiss: () -> Unit, onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text, Modifier.translationScroll()) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirm, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.lb_cancel)) } },
    )
}

@Composable
fun InfoDialog(title: String, text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text, Modifier.translationScroll()) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.lb_ok)) } },
    )
}

@Composable
fun InputDialog(
    title: String, initial: String = "", label: String = "", confirm: String = tr(R.string.lb_save),
    onDismiss: () -> Unit, onConfirm: (String) -> Unit,
) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = v, onValueChange = { v = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(enabled = v.isNotBlank(), onClick = { onConfirm(v.trim()) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.lb_cancel)) } },
    )
}

@Composable
fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, scroll: Boolean = false, onPick: (T) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(if (scroll || Language.translated) Modifier.verticalScroll(rememberScrollState()) else Modifier) {
                options.forEach { (value, label) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onPick(value) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == selected, onClick = { onPick(value) })
                        Text(label, Modifier.padding(start = 4.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.lb_close)) } },
    )
}

@Composable
fun BusyDialog(text: String, progress: Float? = null) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (progress == null) CircularProgressIndicator() else LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                Text(text, Modifier.translationScroll(), maxLines = if (Language.translated) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
            }
        },
    )
}

@Composable
fun IconBubble(icon: ImageVector, color: Color, size: Int = 52) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.34f).dp)).background(color), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size((size * 0.52f).dp))
    }
}

@Composable
fun rememberThumb(id: String, hasThumb: Boolean): Bitmap? {
    val bmp by produceState<Bitmap?>(initialValue = null, id, hasThumb) {
        value = if (!hasThumb) null else withContext(Dispatchers.IO) {
            try { Vault.store?.let { Thumbs.get(it, id) } } catch (e: Exception) { null }
        }
    }
    return bmp
}

@Composable
fun Pill(text: String, color: Color = MaterialTheme.colorScheme.primary) {
    Text(
        text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(CircleShape).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

fun isDark(system: Boolean): Boolean = when (AppState.theme) {
    1 -> false
    2 -> system
    else -> true
}

fun loadTheme() { AppState.theme = Prefs.theme }

/** Stops the screen dimming during long jobs. Safe to call from any thread. */
fun keepScreenOn(activity: android.app.Activity, on: Boolean) {
    activity.runOnUiThread {
        if (on) activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

@Composable
fun Modifier.translationScroll(): Modifier =
    if (Language.translated) verticalScroll(rememberScrollState()) else this

@Composable
fun FittedLabel(value: String, style: androidx.compose.ui.text.TextStyle, lines: Int) {
    androidx.compose.foundation.text.BasicText(
        text = value,
        style = style.copy(color = LocalContentColor.current, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
        maxLines = if (value.none { it.isWhitespace() } && Language.locale.language != "zh") 1 else lines,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize),
    )
}

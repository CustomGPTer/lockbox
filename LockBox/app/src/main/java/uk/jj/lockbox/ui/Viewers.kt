// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.ui

import uk.jj.lockbox.*
import uk.jj.lockbox.R

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uk.jj.lockbox.Clip
import uk.jj.lockbox.LockManager
import uk.jj.lockbox.io.ProxyFd
import uk.jj.lockbox.io.Thumbs
import uk.jj.lockbox.io.VaultDataSource
import uk.jj.lockbox.vault.Kind
import uk.jj.lockbox.vault.VItem
import uk.jj.lockbox.vault.VaultStore

@Composable
private fun ViewerBar(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 17.sp) },
        navigationIcon = { IconButton(onClick = { AppState.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr(R.string.lb_back)) } },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Black, titleContentColor = Color.White,
            navigationIconContentColor = Color.White, actionIconContentColor = Color.White,
        ),
    )
}

@Composable
fun PhotoViewer(activity: FragmentActivity, store: VaultStore, ids: List<String>, start: Int) {
    val idx by store.index.collectAsState()
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (ids.size - 1).coerceAtLeast(0))) { ids.size }
    var zoomed by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    val current = idx.items.firstOrNull { it.id == ids.getOrNull(pager.currentPage) }
    Scaffold(
        containerColor = Color.Black,
        topBar = {
            ViewerBar(current?.name ?: "") {
                if (ids.size > 1) Text(tr(R.string.lb__alt_alt_alt, pager.currentPage + 1, ids.size), color = Color.White, modifier = Modifier.padding(end = 6.dp))
                IconButton(onClick = { details = true }) { Icon(Icons.Rounded.Info, tr(R.string.lb_details)) }
            }
        },
    ) { pad ->
        HorizontalPager(state = pager, userScrollEnabled = !zoomed, modifier = Modifier.fillMaxSize().padding(pad), key = { ids[it] }) { page ->
            ZoomableImage(store, ids[page]) { z -> if (page == pager.currentPage) zoomed = z }
        }
    }
    if (details && current != null) {
        DetailsSheet(
            activity, store, current, idx, inBin = false, onClose = { details = false },
            onMove = null, onExport = null,
            onDelete = {
                details = false
                store.update { i -> i.copy(items = i.items.map { if (it.id == current.id) it.copy(deletedAt = System.currentTimeMillis()) else it }) }
                AppState.pop()
            },
            onRestore = {},
        )
    }
}

@Composable
private fun ZoomableImage(store: VaultStore, id: String, onZoom: (Boolean) -> Unit) {
    var failed by remember(id) { mutableStateOf(false) }
    val bmp by produceState<Bitmap?>(null, id) {
        value = withContext(Dispatchers.IO) {
            try { Thumbs.decodeImage(store, id, 2600, strict = true) } catch (e: Throwable) { null }
        }
        if (value == null) failed = true
    }
    var scale by remember(id) { mutableFloatStateOf(1f) }
    var offset by remember(id) { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(id) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                    onZoom(scale > 1f)
                })
            }
            .pointerInput(id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed > 1 || scale > 1f) {
                            val z = event.calculateZoom()
                            val pan = event.calculatePan()
                            scale = (scale * z).coerceIn(1f, 6f)
                            if (scale > 1f) {
                                val maxX = size.width * (scale - 1) / 2
                                val maxY = size.height * (scale - 1) / 2
                                offset = Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                            } else offset = Offset.Zero
                            onZoom(scale > 1f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        when {
            b != null -> Image(
                b.asImageBitmap(), null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
            )
            failed -> Text(tr(R.string.lb_this_picture_could_not_be_shown), color = Color.White)
            else -> CircularProgressIndicator(color = Color.White)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(activity: FragmentActivity, store: VaultStore, item: VItem) {
    val ctx = LocalContext.current
    val player = remember(item.id) {
        ExoPlayer.Builder(ctx).build().apply {
            val factory = DataSource.Factory { VaultDataSource(store, item) }
            setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri("vault://${item.id}")))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        var holding = false
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && !holding) {
                    holding = true; LockManager.hold()
                    keepScreenOn(activity, true)
                } else if (!isPlaying && holding) {
                    holding = false; LockManager.release()
                    keepScreenOn(activity, false)
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
            if (holding) LockManager.release()
            keepScreenOn(activity, false)
        }
    }
    Scaffold(containerColor = Color.Black, topBar = { ViewerBar(item.name) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).background(Color.Black), contentAlignment = Alignment.Center) {
            if (item.kind == Kind.AUDIO) Icon(Icons.Rounded.MusicNote, null, tint = Color(0xFFB46BE0), modifier = Modifier.size(120.dp).align(Alignment.Center))
            AndroidView(
                factory = { c ->
                    PlayerView(c).apply {
                        this.player = player
                        setShowNextButton(false); setShowPreviousButton(false)
                        if (item.kind == Kind.AUDIO) { controllerShowTimeoutMs = 0; controllerHideOnTouch = false; setShutterBackgroundColor(android.graphics.Color.TRANSPARENT) }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private class PdfDoc(val fd: ParcelFileDescriptor, val renderer: PdfRenderer) {
    val mutex = Mutex()
    val pages: Int = renderer.pageCount
    fun close() {
        try { renderer.close() } catch (_: Exception) {}
        try { fd.close() } catch (_: Exception) {}
    }
}

@Composable
fun PdfScreen(store: VaultStore, item: VItem) {
    val ctx = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    val doc by produceState<PdfDoc?>(null, item.id) {
        value = withContext(Dispatchers.IO) {
            try {
                val fd = ProxyFd.forItem(ctx, store, item)
                PdfDoc(fd, PdfRenderer(fd))
            } catch (e: Throwable) {
                error = if (e is SecurityException) tr(R.string.lb_this_pdf_is_password_protected_and) else tr(R.string.lb_this_pdf_could_not_be_opened)
                null
            }
        }
    }
    DisposableEffect(doc) { onDispose { doc?.close() } }
    val widthDp = LocalConfiguration.current.screenWidthDp
    val widthPx = with(LocalDensity.current) { widthDp.dp.toPx() }.toInt()
    Scaffold(
        containerColor = Color(0xFF202124),
        topBar = {
            ViewerBar(item.name) {
                doc?.let { Text(qty(R.plurals.lb_p, it.pages, it.pages), color = Color.White, modifier = Modifier.padding(end = 4.dp)) }
                IconButton(onClick = { zoom = if (zoom > 1f) (zoom - 0.5f) else 1f }) { Icon(Icons.Rounded.ZoomOut, tr(R.string.lb_smaller)) }
                IconButton(onClick = { zoom = (zoom + 0.5f).coerceAtMost(3f) }) { Icon(Icons.Rounded.ZoomIn, tr(R.string.lb_bigger)) }
            }
        },
    ) { pad ->
        val d = doc
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
            when {
                error != null -> Text(error!!, color = Color.White, modifier = Modifier.padding(32.dp))
                d == null -> CircularProgressIndicator(color = Color.White)
                else -> Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                    LazyColumn(Modifier.width((widthDp * zoom).dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(d.pages) { i -> PdfPage(d, i, (widthPx * zoom).toInt().coerceAtMost(2600), zoom) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPage(doc: PdfDoc, index: Int, widthPx: Int, zoom: Float) {
    val bmp by produceState<Bitmap?>(null, index, widthPx) {
        value = withContext(Dispatchers.IO) {
            try {
                doc.mutex.withLock {
                    doc.renderer.openPage(index).use { page ->
                        val h = (widthPx.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                        val b = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                        b.eraseColor(android.graphics.Color.WHITE)
                        page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        b
                    }
                }
            } catch (e: Throwable) {
                null
            }
        }
    }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), tr(R.string.lb_page, index + 1), contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
    else Box(Modifier.fillMaxWidth().aspectRatio(0.707f).background(Color.White), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
fun TextScreen(store: VaultStore, item: VItem) {
    val ctx = LocalContext.current
    val cap = 400_000
    val text by produceState<String?>(null, item.id) {
        value = withContext(Dispatchers.IO) {
            try {
                store.openBlob(item.id).use { inp ->
                    val buf = ByteArray(cap)
                    var n = 0
                    while (n < cap) { val r = inp.read(buf, n, cap - n); if (r < 0) break; n += r }
                    String(buf, 0, n, Charsets.UTF_8)
                }
            } catch (e: Throwable) {
                tr(R.string.lb_this_file_could_not_be_read)
            }
        }
    }
    Page(item.name, actions = {
        IconButton(onClick = { text?.let { Clip.copy(ctx, it) } }) { Icon(Icons.Rounded.ContentCopy, tr(R.string.lb_copy_all)) }
    }) { pad ->
        val t = text
        if (t == null) Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp)) {
            if (item.size > cap) Text(tr(R.string.lb_showing_the_first_part_of_a), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
            Text(t, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

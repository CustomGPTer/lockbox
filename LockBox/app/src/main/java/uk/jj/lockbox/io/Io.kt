// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.io

import uk.jj.lockbox.*

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.annotation.OptIn
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import uk.jj.lockbox.crypto.Rng
import uk.jj.lockbox.vault.Kind
import uk.jj.lockbox.vault.VItem
import uk.jj.lockbox.vault.Vault
import uk.jj.lockbox.vault.VaultStore
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.util.concurrent.ConcurrentHashMap

fun kindOf(mime: String, name: String): Kind {
    val ext = name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
    return when {
        mime.startsWith("image/") -> Kind.PHOTO
        mime.startsWith("video/") -> Kind.VIDEO
        mime.startsWith("audio/") -> Kind.AUDIO
        mime.startsWith("text/") || mime == "application/pdf" || mime.contains("document") || mime.contains("sheet") ||
            mime.contains("presentation") || mime.contains("msword") || mime.contains("ms-excel") || mime.contains("ms-powerpoint") ||
            mime == "application/json" || mime == "application/rtf" || mime == "application/epub+zip" -> Kind.DOCUMENT
        ext in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp") -> Kind.PHOTO
        ext in setOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v") -> Kind.VIDEO
        ext in setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus", "amr") -> Kind.AUDIO
        ext in setOf("pdf", "txt", "md", "csv", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "rtf", "json", "xml", "log", "epub") -> Kind.DOCUMENT
        else -> Kind.OTHER
    }
}

fun isTextLike(item: VItem): Boolean {
    val ext = item.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
    return item.mime.startsWith("text/") || item.mime == "application/json" ||
        ext in setOf("txt", "md", "csv", "json", "xml", "log", "ini", "yaml", "yml", "html", "htm")
}

fun isPdf(item: VItem) = item.mime == "application/pdf" || item.name.endsWith(".pdf", true)

fun humanSize(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "%.0f KB".format(Language.locale, b / 1024.0)
    b < 1024L * 1024 * 1024 -> "%.1f MB".format(Language.locale, b / 1048576.0)
    else -> "%.2f GB".format(Language.locale, b / 1073741824.0)
}

/** A read-only file handle that decrypts on the fly. Nothing unscrambled is written to storage. */
object ProxyFd {
    private val thread by lazy { HandlerThread("lockbox-fd").apply { start() } }

    fun open(c: Context, channel: SeekableByteChannel, size: Long): ParcelFileDescriptor {
        val sm = c.getSystemService(StorageManager::class.java)
        return sm.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, object : ProxyFileDescriptorCallback() {
            override fun onGetSize(): Long = size

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                if (!Vault.isUnlocked) throw ErrnoException("read", OsConstants.EIO)
                try {
                    synchronized(channel) {
                        channel.position(offset)
                        val bb = ByteBuffer.wrap(data, 0, size)
                        var total = 0
                        while (bb.hasRemaining()) {
                            val n = channel.read(bb)
                            if (n < 0) break
                            total += n
                        }
                        return total
                    }
                } catch (e: Exception) {
                    throw ErrnoException("read", OsConstants.EIO)
                }
            }

            override fun onRelease() {
                try { channel.close() } catch (_: Exception) {}
            }
        }, Handler(thread.looper))
    }

    fun forItem(c: Context, store: VaultStore, item: VItem): ParcelFileDescriptor = open(c, store.openSeekable(item.id), item.size)
}

/** Hands one file to another app, only when the user has allowed it and only while the vault is open. */
class VaultProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = "uk.jj.lockbox.open"
        private val tokens = ConcurrentHashMap<String, String>()

        fun uriFor(item: VItem): Uri {
            val t = Rng.id()
            tokens[t] = item.id
            return Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(t).appendPath(item.name).build()
        }

        fun clear() = tokens.clear()
    }

    private fun item(uri: Uri): VItem? {
        val id = tokens[uri.pathSegments.firstOrNull() ?: return null] ?: return null
        return Vault.store?.index?.value?.items?.firstOrNull { it.id == id }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = item(uri)?.mime

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val it = item(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val c = MatrixCursor(cols)
        c.addRow(cols.map { col ->
            when (col) {
                OpenableColumns.DISPLAY_NAME -> it.name
                OpenableColumns.SIZE -> it.size
                else -> null
            }
        })
        return c
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val it = item(uri) ?: throw FileNotFoundException(tr(R.string.lb_not_available))
        val store = Vault.store ?: throw FileNotFoundException(tr(R.string.locked))
        if (mode != "r") throw FileNotFoundException(tr(R.string.lb_read_only))
        return ProxyFd.forItem(context!!, store, it)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

/** Feeds the video and audio player straight from the encrypted file, decrypting only the part being played. */
@OptIn(UnstableApi::class)
class VaultDataSource(private val store: VaultStore, private val item: VItem) : BaseDataSource(false) {
    private var ch: SeekableByteChannel? = null
    private var remaining = 0L
    private var uri: Uri? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        if (dataSpec.position > item.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        val c = store.openSeekable(item.id)
        c.position(dataSpec.position)
        ch = c
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else item.size - dataSpec.position
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0L) return C.RESULT_END_OF_INPUT
        val c = ch ?: return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), remaining).toInt()
        val bb = ByteBuffer.wrap(buffer, offset, want)
        var n = 0
        var spins = 0
        while (n == 0 && spins < 8) { n = c.read(bb); spins++ }
        if (n <= 0) return C.RESULT_END_OF_INPUT
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try { ch?.close() } catch (_: Exception) {}
        ch = null
        if (opened) { opened = false; transferEnded() }
    }
}

private class ChannelMediaSource(private val ch: SeekableByteChannel, private val size: Long) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= this.size) return -1
        synchronized(ch) {
            ch.position(position)
            val bb = ByteBuffer.wrap(buffer, offset, size)
            var total = 0
            while (bb.hasRemaining()) {
                val n = ch.read(bb)
                if (n < 0) break
                total += n
                if (n == 0 && total > 0) break
            }
            return if (total == 0) -1 else total
        }
    }

    override fun getSize(): Long = size
    override fun close() { try { ch.close() } catch (_: Exception) {} }
}

/** Small preview pictures, kept encrypted on storage and in memory only while the vault is open. */
object Thumbs {
    private const val EDGE = 384
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun clear() = cache.evictAll()

    fun get(store: VaultStore, id: String): Bitmap? {
        cache.get(id)?.let { return it }
        val bytes = store.readThumb(id) ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        cache.put(id, bmp)
        return bmp
    }

    private fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()

    private fun scale(b: Bitmap): Bitmap {
        val m = maxOf(b.width, b.height)
        if (m <= EDGE) return b
        val f = EDGE.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }

    /** Loads a picture from the vault no larger than [maxEdge] on its long side, the right way up. */
    fun decodeImage(store: VaultStore, id: String, maxEdge: Int, strict: Boolean = false): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        store.openBlob(id).use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        val longest = maxOf(opts.outWidth, opts.outHeight)
        if (strict) { while (longest / sample > maxEdge) sample *= 2 } else { while (longest / (sample * 2) >= maxEdge) sample *= 2 }
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = store.openBlob(id).use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val orientation = try {
            store.openBlob(id).use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    /** Makes and stores a preview. Returns (made a preview, length in ms for video and audio). */
    fun make(c: Context, store: VaultStore, item: VItem): Pair<Boolean, Long?> {
        return try {
            when {
                item.kind == Kind.PHOTO -> {
                    val b = decodeImage(store, item.id, EDGE) ?: return false to null
                    store.writeThumb(item.id, jpeg(scale(b)))
                    true to null
                }
                item.kind == Kind.VIDEO || item.kind == Kind.AUDIO -> {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(ChannelMediaSource(store.openSeekable(item.id), item.size))
                        val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                        val bmp = if (item.kind == Kind.VIDEO) {
                            r.getScaledFrameAtTime(minOf(1_000_000L, (dur ?: 0) * 500), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, EDGE, EDGE)
                        } else {
                            r.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                        }
                        if (bmp != null) store.writeThumb(item.id, jpeg(scale(bmp)))
                        (bmp != null) to dur
                    } finally {
                        try { r.release() } catch (_: Exception) {}
                    }
                }
                isPdf(item) -> {
                    ProxyFd.forItem(c, store, item).use { fd ->
                        PdfRenderer(fd).use { pdf ->
                            if (pdf.pageCount == 0) return false to null
                            pdf.openPage(0).use { page ->
                                val w = EDGE
                                val h = (EDGE.toFloat() * page.height / page.width).toInt().coerceIn(1, EDGE * 2)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(android.graphics.Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                store.writeThumb(item.id, jpeg(bmp))
                            }
                        }
                    }
                    true to null
                }
                else -> false to null
            }
        } catch (e: Throwable) {
            false to null
        }
    }
}

class ImportReport(
    val imported: Int,
    val failed: List<String>,
    val originalsRemoved: Int,
    val originalsLeft: List<String>,
)

object Importer {
    private class Meta(val name: String, val mime: String, val modified: Long)

    private fun meta(c: Context, uri: Uri): Meta {
        var name: String? = null
        var modified = 0L
        try {
            c.contentResolver.query(uri, null, null, null, null)?.use { cur ->
                if (cur.moveToFirst()) {
                    val ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0) name = cur.getString(ni)
                    val mi = cur.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (mi >= 0 && !cur.isNull(mi)) modified = cur.getLong(mi)
                }
            }
        } catch (_: Exception) {
        }
        val n = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "File"
        var mime = try { c.contentResolver.getType(uri) } catch (e: Exception) { null }
        if (mime == null || mime == "application/octet-stream") {
            val ext = n.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
            mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: mime ?: "application/octet-stream"
        }
        return Meta(n, mime, if (modified > 0) modified else System.currentTimeMillis())
    }

    private fun removeOriginal(c: Context, uri: Uri): Boolean = try {
        if (DocumentsContract.isDocumentUri(c, uri)) DocumentsContract.deleteDocument(c.contentResolver, uri)
        else c.contentResolver.delete(uri, null, null) > 0
    } catch (e: Throwable) {
        false
    }

    /** Encrypts each file into the vault, checks the stored copy, and only then removes the original if asked to. */
    fun run(c: Context, uris: List<Uri>, folderId: String?, removeOriginals: Boolean, progress: (Int, Int, String) -> Unit): ImportReport {
        val store = Vault.store ?: throw IllegalStateException(tr(R.string.lb_vault_is_locked))
        var ok = 0
        val failed = ArrayList<String>()
        var removed = 0
        val left = ArrayList<String>()
        uris.forEachIndexed { i, uri ->
            val m = meta(c, uri)
            progress(i, uris.size, m.name)
            val id = Rng.id()
            try {
                val size = (c.contentResolver.openInputStream(uri) ?: throw java.io.IOException(tr(R.string.lb_could_not_open))).use { store.addBlob(id, it) }
                var item = VItem(
                    id = id, name = m.name, mime = m.mime, size = size, kind = kindOf(m.mime, m.name),
                    folderId = folderId, added = System.currentTimeMillis(), modified = m.modified,
                )
                val (thumb, dur) = Thumbs.make(c, store, item)
                item = item.copy(hasThumb = thumb, durationMs = dur)
                store.update { it.copy(items = it.items + item) }
                ok++
                if (removeOriginals) {
                    if (removeOriginal(c, uri)) removed++ else left.add(m.name)
                }
            } catch (e: Throwable) {
                store.deleteBlob(id)
                failed.add(tr(R.string.import_failure, m.name, e.message ?: tr(R.string.lb_could_not_be_added)))
                if (!Vault.isUnlocked) return ImportReport(ok, failed, removed, left)
            }
        }
        progress(uris.size, uris.size, "")
        return ImportReport(ok, failed, removed, left)
    }

    /** Writes an unscrambled copy to a place the user picked. */
    fun exportTo(c: Context, item: VItem, target: Uri) {
        val store = Vault.store ?: throw IllegalStateException(tr(R.string.lb_vault_is_locked))
        (c.contentResolver.openOutputStream(target) ?: throw java.io.IOException(tr(R.string.lb_could_not_write_there))).use { out ->
            store.openBlob(item.id).use { it.copyTo(out, 1 shl 18) }
        }
    }

    fun exportToTree(c: Context, items: List<VItem>, tree: Uri, progress: (Int, Int) -> Unit): Int {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        var n = 0
        items.forEachIndexed { i, item ->
            progress(i, items.size)
            try {
                val doc = DocumentsContract.createDocument(c.contentResolver, parent, item.mime, item.name)
                if (doc != null) { exportTo(c, item, doc); n++ }
            } catch (_: Exception) {
            }
        }
        return n
    }
}

package com.graden.editor.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.graden.editor.EditorViewModel
import com.graden.editor.MediaAsset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Project covers for the dashboard, sharp enough for a large card: one picture a file, kept in memory while in use. */
internal object Covers {
    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val failed = HashSet<String>()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val worker: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)

    private fun key(a: MediaAsset, side: Int) = "$side|${a.uri}"

    fun ready(a: MediaAsset, side: Int): ImageBitmap? = cache.get(key(a, side))

    suspend fun load(c: Context, a: MediaAsset, side: Int): ImageBitmap? {
        val k = key(a, side)
        cache.get(k)?.let { return it }
        if (synchronized(failed) { k in failed }) return null
        return withContext(worker) {
            val b = runCatching { if (a.isImage) image(c, a, side) else frame(c, a, side) }.getOrNull()
            if (b == null) synchronized(failed) { failed += k } else cache.put(k, b)
            b
        }
    }

    private fun frame(c: Context, a: MediaAsset, side: Int): ImageBitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(c, Uri.parse(a.uri))
            return r.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)?.asImageBitmap()
        } finally { runCatching { r.release() } }
    }

    private fun image(c: Context, a: MediaAsset, side: Int): ImageBitmap? {
        val uri = Uri.parse(a.uri)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var n = 1
        while (maxOf(o.outWidth, o.outHeight) / (n * 2) >= side) n *= 2
        val b = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = n }) } ?: return null
        // As the camera held it.
        val turn = runCatching {
            c.contentResolver.openInputStream(uri)?.use {
                when (android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
            }
        }.getOrNull() ?: 0f
        if (turn == 0f) return b.asImageBitmap()
        return android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(turn) }, true).asImageBitmap()
    }
}

/** [a]'s cover, about [side] pixels across; the small thumbnail until it is there. */
@Composable
internal fun rememberCover(vm: EditorViewModel, a: MediaAsset?, side: Int): ImageBitmap? {
    if (a == null) return null
    val c = LocalContext.current
    var big by remember(a.uri, side) { mutableStateOf(Covers.ready(a, side)) }
    LaunchedEffect(a.uri, side) { if (big == null) big = Covers.load(c, a, side) }
    big?.let { return it }
    vm.thumbs.version
    return vm.thumbs.get(a, 0L)
}

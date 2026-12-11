package com.quaderno.companion.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Generates and caches small PDF cover thumbnails (128px wide) directly from File or Uri
 * using Android's native PdfRenderer without loading huge PDFs into JVM heap memory.
 */
object PdfThumbnailCache {
    fun thumbDir(context: Context): File =
        File(context.cacheDir, "pdf_thumbs").apply { mkdirs() }

    private fun thumbFile(context: Context, remotePath: String): File {
        val hash = MessageDigest.getInstance("SHA-1")
            .digest(remotePath.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(thumbDir(context), "$hash.jpg")
    }

    fun getCachedThumbnail(context: Context, remotePath: String): Bitmap? {
        val f = thumbFile(context, remotePath)
        if (!f.exists()) return null
        return runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
    }

    suspend fun cacheThumbnailFromFile(
        context: Context,
        remotePath: String,
        pdfFile: File
    ) = withContext(Dispatchers.IO) {
        runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                renderFirstPageToThumb(context, remotePath, pfd)
            }
        }
    }

    suspend fun cacheThumbnailFromUri(
        context: Context,
        remotePath: String,
        uri: Uri
    ) = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                renderFirstPageToThumb(context, remotePath, pfd)
            }
        }
    }

    suspend fun cacheThumbnailFromPdfBytes(
        context: Context,
        remotePath: String,
        pdfBytes: ByteArray
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val tmp = File(context.cacheDir, "tmp_thumb_src_${System.nanoTime()}.pdf")
            try {
                tmp.writeBytes(pdfBytes)
                cacheThumbnailFromFile(context, remotePath, tmp)
            } finally {
                tmp.delete()
            }
        }
    }

    private fun renderFirstPageToThumb(
        context: Context,
        remotePath: String,
        pfd: ParcelFileDescriptor
    ) {
        PdfRenderer(pfd).use { renderer ->
            if (renderer.pageCount <= 0) return
            renderer.openPage(0).use { page ->
                val targetW = 128
                val aspect = if (page.width > 0) page.height.toFloat() / page.width.toFloat() else 1.414f
                val targetH = (targetW * aspect).toInt().coerceIn(96, 192)
                val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                thumbFile(context, remotePath).outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                }
                bmp.recycle()
            }
        }
    }
}

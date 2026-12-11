package com.quaderno.companion.converter

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import kotlin.math.min
import kotlin.math.roundToInt

enum class PdfCompressionMode(val key: String) {
    GRAYSCALE("grayscale"),
    COLOR("color");

    companion object {
        fun fromKey(key: String?): PdfCompressionMode = when (key?.lowercase()) {
            "color" -> COLOR
            else -> GRAYSCALE
        }
    }
}

data class PdfCompressResult(
    val pdfBytes: ByteArray,
    val originalSize: Int,
    val compressedSize: Int,
    val imagesRecompressed: Int
) {
    val wasReduced: Boolean get() = compressedSize < originalSize
}

/**
 * Compresses embedded raster images (PDImageXObject) inside a generated PDF while keeping all
 * vector text, lines, borders, and hyperlinks 100% sharp and untouched.
 *
 * - GRAYSCALE mode: converts embedded images to e-ink-optimized grayscale JPEG (max 150 DPI A4).
 * - COLOR mode: downscales oversized images and re-encodes as compact color JPEG.
 *
 * Always guarantees the returned PDF is never larger than the input and gracefully falls back
 * to the original bytes if any PDF structure cannot be re-encoded.
 */
object PdfCompressor {
    // 150 DPI A4 target bounds (Quaderno A4 Gen 2 screen is 1650x2200 @ 207 DPI)
    private const val MAX_IMG_W = 1240
    private const val MAX_IMG_H = 1650
    private const val GRAYSCALE_QUALITY = 0.65f
    private const val COLOR_QUALITY = 0.72f
    private const val MIN_ICON_DIM = 48
    private const val MIN_COLOR_STREAM_BYTES = 8 * 1024L
    private const val MIN_GRAY_STREAM_BYTES = 4 * 1024L
    private const val MIN_SOFTMASK_STREAM_BYTES = 40 * 1024L
    private const val MAX_FORM_DEPTH = 6

    fun compress(rawPdfBytes: ByteArray, mode: PdfCompressionMode): PdfCompressResult {
        val originalSize = rawPdfBytes.size
        if (originalSize == 0) {
            return PdfCompressResult(rawPdfBytes, 0, 0, 0)
        }

        return runCatching {
            val cache = IdentityHashMap<COSBase, PDImageXObject>()
            val skipped = IdentityHashMap<COSBase, Boolean>()
            var recompressedCount = 0

            PDDocument.load(rawPdfBytes).use { doc ->
                for (page in doc.pages) {
                    val res = page.resources ?: continue
                    recompressedCount += compressResources(
                        doc = doc,
                        resources = res,
                        mode = mode,
                        cache = cache,
                        skipped = skipped,
                        depth = 0
                    )
                }

                if (recompressedCount == 0) {
                    return@runCatching PdfCompressResult(rawPdfBytes, originalSize, originalSize, 0)
                }

                val out = ByteArrayOutputStream(originalSize / 2)
                doc.save(out)
                val outBytes = out.toByteArray()
                if (outBytes.size < originalSize) {
                    PdfCompressResult(
                        pdfBytes = outBytes,
                        originalSize = originalSize,
                        compressedSize = outBytes.size,
                        imagesRecompressed = recompressedCount
                    )
                } else {
                    PdfCompressResult(rawPdfBytes, originalSize, originalSize, 0)
                }
            }
        }.getOrElse {
            PdfCompressResult(rawPdfBytes, originalSize, originalSize, 0)
        }
    }

    private fun compressResources(
        doc: PDDocument,
        resources: PDResources,
        mode: PdfCompressionMode,
        cache: IdentityHashMap<COSBase, PDImageXObject>,
        skipped: IdentityHashMap<COSBase, Boolean>,
        depth: Int
    ): Int {
        if (depth > MAX_FORM_DEPTH) return 0
        var count = 0
        val names = runCatching { resources.xObjectNames?.toList().orEmpty() }.getOrDefault(emptyList())

        for (name in names) {
            val xObj = runCatching { resources.getXObject(name) }.getOrNull() ?: continue
            when (xObj) {
                is PDFormXObject -> {
                    val formRes = xObj.resources ?: continue
                    count += compressResources(doc, formRes, mode, cache, skipped, depth + 1)
                }
                is PDImageXObject -> {
                    val key = xObj.cosObject
                    val cached = cache[key]
                    if (cached != null) {
                        resources.put(name, cached)
                        count++
                        continue
                    }
                    if (skipped.containsKey(key)) continue

                    val replacement = recompressImage(doc, xObj, mode)
                    if (replacement != null) {
                        cache[key] = replacement
                        resources.put(name, replacement)
                        count++
                    } else {
                        skipped[key] = true
                    }
                }
            }
        }
        return count
    }

    private fun recompressImage(
        doc: PDDocument,
        img: PDImageXObject,
        mode: PdfCompressionMode
    ): PDImageXObject? {
        if (img.isStencil) return null
        if (img.width <= MIN_ICON_DIM && img.height <= MIN_ICON_DIM) return null

        val origLen = img.cosObject.length
        val hasSoftMask = runCatching { img.softMask != null }.getOrDefault(false)
        // Preserve small transparent overlays/logos over colored backgrounds; compress huge transparent PNGs
        if (hasSoftMask && origLen < MIN_SOFTMASK_STREAM_BYTES) return null

        val minBytes = if (mode == PdfCompressionMode.GRAYSCALE) MIN_GRAY_STREAM_BYTES else MIN_COLOR_STREAM_BYTES
        if (origLen in 1 until minBytes) return null

        val decoded = runCatching { img.image }.getOrNull() ?: return null
        var processed: Bitmap? = null
        return try {
            val srcW = decoded.width
            val srcH = decoded.height
            if (srcW <= 0 || srcH <= 0) return null

            val scale = min(
                1f,
                min(MAX_IMG_W.toFloat() / srcW.toFloat(), MAX_IMG_H.toFloat() / srcH.toFloat())
            )
            val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
            val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)

            processed = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(processed)
            // Flatten any transparency onto clean white background
            canvas.drawColor(Color.WHITE)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            if (mode == PdfCompressionMode.GRAYSCALE) {
                // Desaturate to pure grayscale + gentle contrast boost for crisp E-Ink readability
                val sat = ColorMatrix().apply { setSaturation(0f) }
                val contrast = 1.06f
                val translate = (-0.5f * contrast + 0.5f) * 255f
                val contrastMatrix = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                sat.postConcat(contrastMatrix)
                paint.colorFilter = ColorMatrixColorFilter(sat)
            }

            val dstRect = android.graphics.Rect(0, 0, dstW, dstH)
            canvas.drawBitmap(decoded, null, dstRect, paint)

            val quality = if (mode == PdfCompressionMode.GRAYSCALE) GRAYSCALE_QUALITY else COLOR_QUALITY
            val newXObj = JPEGFactory.createFromImage(doc, processed, quality)
            val newLen = newXObj.cosObject.length

            // Only replace when smaller (or equal/smaller in grayscale mode so grayscale conversion applies)
            val accept = if (origLen <= 0L) {
                true
            } else if (mode == PdfCompressionMode.GRAYSCALE) {
                newLen <= origLen
            } else {
                newLen < origLen
            }
            if (accept) newXObj else null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { processed?.recycle() }
            runCatching { decoded.recycle() }
        }
    }
}

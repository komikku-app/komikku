// KMK -->
package tachiyomi.core.common.util.system

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Build
import com.hippo.unifile.UniFile
import logcat.LogPriority
import okio.buffer
import okio.source
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.storage.nameWithoutExtension
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

object ImageCompressor {

    data class CompressionResult(
        val success: Boolean,
        val compressed: Boolean,
        val originalSize: Long,
        val finalSize: Long,
        val extension: String,
        val resultingFile: UniFile?,
    )

    fun getTargetCompressFormat(format: String, quality: Int): Pair<Bitmap.CompressFormat, String> {
        val avifFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { Bitmap.CompressFormat.valueOf("AVIF") }.getOrNull()
        } else {
            null
        }

        return if (avifFormat != null && format.equals("AVIF", ignoreCase = true)) {
            Pair(avifFormat, "avif")
        } else if (quality >= 100) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Pair(Bitmap.CompressFormat.WEBP_LOSSLESS, "webp")
            } else {
                @Suppress("DEPRECATION")
                Pair(Bitmap.CompressFormat.WEBP, "webp")
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Pair(Bitmap.CompressFormat.WEBP_LOSSY, "webp")
            } else {
                @Suppress("DEPRECATION")
                Pair(Bitmap.CompressFormat.WEBP, "webp")
            }
        }
    }

    /**
     * Checks if a file is already compressed with WebP or AVIF.
     */
    fun isAlreadyCompressed(file: File): Boolean {
        val ext = file.extension.lowercase()
        if (ext == "webp" || ext == "avif") return true
        return try {
            file.inputStream().buffered().use { stream ->
                val type = ImageUtil.findImageType(stream)
                type == ImageUtil.ImageType.WEBP || type == ImageUtil.ImageType.AVIF
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Checks if a UniFile is already compressed with WebP or AVIF.
     */
    fun isAlreadyCompressed(file: UniFile): Boolean {
        val ext = file.extension?.lowercase()
        if (ext == "webp" || ext == "avif") return true
        return try {
            val stream: InputStream? = file.openInputStream()
            stream?.use {
                val type = ImageUtil.findImageType(it)
                type == ImageUtil.ImageType.WEBP || type == ImageUtil.ImageType.AVIF
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Detects if the bitmap is grayscale / monochrome.
     * Uses a fast spatial sampling grid (32x32 points) for sub-millisecond execution.
     */
    fun isMonochrome(bitmap: Bitmap, sampleGridSize: Int = 32): Boolean {
        val stepX = max(1, bitmap.width / sampleGridSize)
        val stepY = max(1, bitmap.height / sampleGridSize)
        var totalColorDelta = 0L
        var sampleCount = 0

        for (x in 0 until bitmap.width step stepX) {
            for (y in 0 until bitmap.height step stepY) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF

                val maxDiff = max(abs(r - g), max(abs(r - b), abs(g - b)))
                totalColorDelta += maxDiff
                sampleCount++

                // Clear indication of color
                if (maxDiff > 14) {
                    return false
                }
            }
        }

        if (sampleCount == 0) return true
        return totalColorDelta.toDouble() / sampleCount < 3.5
    }

    /**
     * Converts a bitmap to pure neutral grayscale, which drops chrominance data in WebP/AVIF.
     */
    fun toGrayscale(src: Bitmap): Bitmap {
        val dest = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        drawGrayscale(src, dest)
        return dest
    }

    private fun applyGrayscaleOrCopy(src: Bitmap): Bitmap {
        if (src.isMutable) {
            drawGrayscale(src, src)
            return src
        }
        return toGrayscale(src)
    }

    private fun drawGrayscale(src: Bitmap, dest: Bitmap) {
        val canvas = Canvas(dest)
        val paint = Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        }
        canvas.drawBitmap(src, 0f, 0f, paint)
    }

    private fun isAnimatedStream(stream: InputStream): Boolean {
        return ImageUtil.isAnimatedAndSupported(stream.source().buffer())
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        var bytesRead = 0L
            private set

        override fun read(): Int {
            val value = super.read()
            if (value != -1) bytesRead++
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) bytesRead += count
            return count
        }
    }

    private fun createSkippedResult(file: UniFile?, size: Long, extension: String): CompressionResult {
        return CompressionResult(
            success = true,
            compressed = false,
            originalSize = size,
            finalSize = size,
            extension = extension,
            resultingFile = file,
        )
    }

    /**
     * Compresses a single standard File on disk.
     */
    fun compressFile(
        file: File,
        format: String = "WEBP",
        quality: Int = 80,
        autoGrayscale: Boolean = true,
    ): CompressionResult {
        val originalSize = file.length()
        val originalName = file.name
        val uniSource = UniFile.fromFile(file)

        val skippable = checkFileSkippable(file, uniSource, originalSize)
        if (skippable != null) return skippable

        val parentDir = file.parentFile ?: return createFallbackResult(uniSource, originalSize)
        val (compressFormat, targetExtension) = getTargetCompressFormat(format, quality)
        val baseName = file.nameWithoutExtension
        val tempFile = File(parentDir, "$baseName.${UUID.randomUUID()}.tmp_comp")

        return executeLocalCompression(
            file = file,
            tempFile = tempFile,
            targetFile = File(parentDir, "$baseName.$targetExtension"),
            targetExtension = targetExtension,
            compressFormat = compressFormat,
            quality = quality,
            autoGrayscale = autoGrayscale,
            originalSize = originalSize,
            originalName = originalName,
        )
    }

    private fun checkFileSkippable(file: File, uniSource: UniFile?, originalSize: Long): CompressionResult? {
        try {
            val isAnimated = file.inputStream().buffered().use(::isAnimatedStream)
            if (isAnimated) return createSkippedResult(uniSource, originalSize, file.extension)
        } catch (_: Exception) {
            // Ignore and proceed
        }
        if (isAlreadyCompressed(file)) {
            return createSkippedResult(uniSource, originalSize, file.extension)
        }
        return null
    }

    private fun executeLocalCompression(
        file: File,
        tempFile: File,
        targetFile: File,
        targetExtension: String,
        compressFormat: Bitmap.CompressFormat,
        quality: Int,
        autoGrayscale: Boolean,
        originalSize: Long,
        originalName: String,
    ): CompressionResult {
        var bitmap: Bitmap? = null
        var processedBitmap: Bitmap? = null
        val uniSource = UniFile.fromFile(file)

        return try {
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            bitmap = file.inputStream().buffered().use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            } ?: run {
                logcat(LogPriority.WARN) { "BitmapFactory.decodeStream returned NULL for $originalName" }
                tempFile.delete()
                return createFallbackResult(uniSource, originalSize)
            }

            processedBitmap = if (autoGrayscale && isMonochrome(bitmap)) {
                applyGrayscaleOrCopy(bitmap)
            } else {
                bitmap
            }

            val encodeSuccess = tempFile.outputStream().buffered().use { output ->
                processedBitmap.compress(compressFormat, quality.coerceIn(1, 100), output)
            }
            val compressedSize = tempFile.length()
            logcat(LogPriority.INFO) { "Encoded $originalName with $compressFormat q=$quality: encodeSuccess=$encodeSuccess, compressedSize=$compressedSize, originalSize=$originalSize" }

            if (encodeSuccess && compressedSize > 0 && compressedSize < originalSize) {
                commitLocalReplacement(file, tempFile, targetFile, compressedSize, originalSize, targetExtension)
            } else {
                tempFile.delete()
                createSkippedResult(uniSource, originalSize, file.extension)
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to compress image file: $originalName" }
            tempFile.delete()
            createFallbackResult(uniSource, originalSize)
        } finally {
            if (processedBitmap != null && processedBitmap != bitmap) {
                processedBitmap.recycle()
            }
            bitmap?.recycle()
        }
    }

    private fun commitLocalReplacement(
        sourceFile: File,
        tempFile: File,
        targetFile: File,
        compressedSize: Long,
        originalSize: Long,
        targetExtension: String,
    ): CompressionResult {
        if (!tempFile.exists() || tempFile.length() != compressedSize) {
            tempFile.delete()
            return createFallbackResult(UniFile.fromFile(sourceFile), originalSize)
        }

        // Same-directory renameTo atomically replaces targetFile on Android/POSIX without pre-deleting sourceFile.
        val renamed = tempFile.renameTo(targetFile)
        val verified = renamed && targetFile.exists() && targetFile.length() == compressedSize
        if (!verified) {
            logcat(LogPriority.ERROR) { "Failed to rename compressed temp file to ${targetFile.name}, keeping ${sourceFile.name}" }
            tempFile.delete()
            return createFallbackResult(UniFile.fromFile(sourceFile), originalSize)
        }

        if (sourceFile.canonicalPath != targetFile.canonicalPath) {
            sourceFile.delete()
        }

        return CompressionResult(
            success = true,
            compressed = true,
            originalSize = originalSize,
            finalSize = compressedSize,
            extension = targetExtension,
            resultingFile = UniFile.fromFile(targetFile),
        )
    }

    /**
     * Compresses a single image file on disk via UniFile.
     * Enforces atomic writes via a temporary file and guarantees no file bloat.
     */
    fun compressFile(
        file: UniFile,
        parentDir: UniFile? = null,
        format: String = "WEBP",
        quality: Int = 80,
        autoGrayscale: Boolean = true,
    ): CompressionResult {
        val filePath = file.filePath
        if (filePath != null) {
            val localFile = File(filePath)
            if (localFile.exists()) {
                return compressFile(localFile, format, quality, autoGrayscale)
            }
        }

        val originalSize = file.length()
        val originalName = file.name ?: return createFallbackResult(file, originalSize)

        val skippableResult = checkUniFileSkippable(file, originalSize)
        if (skippableResult != null) return skippableResult

        val effectiveParentDir = resolveEffectiveParentDir(file, parentDir) ?: run {
            logcat(LogPriority.WARN) { "Cannot find parent directory for UniFile: $originalName" }
            return createFallbackResult(file, originalSize)
        }

        val (compressFormat, targetExtension) = getTargetCompressFormat(format, quality)
        val baseName = file.nameWithoutExtension ?: originalName.substringBeforeLast('.')
        val tempFileName = "$baseName.${UUID.randomUUID()}.tmp_comp"
        val tempFile = effectiveParentDir.createFile(tempFileName) ?: run {
            logcat(LogPriority.WARN) { "Cannot create temp file $tempFileName in parent ${effectiveParentDir.name}" }
            return createFallbackResult(file, originalSize)
        }

        val ctx = UniFileCompressionContext(
            file = file,
            tempFile = tempFile,
            effectiveParentDir = effectiveParentDir,
            baseName = baseName,
            targetExtension = targetExtension,
            compressFormat = compressFormat,
            quality = quality,
            autoGrayscale = autoGrayscale,
            originalSize = originalSize,
            originalName = originalName,
        )
        return executeUniFileCompression(ctx)
    }

    private data class UniFileCompressionContext(
        val file: UniFile,
        val tempFile: UniFile,
        val effectiveParentDir: UniFile,
        val baseName: String,
        val targetExtension: String,
        val compressFormat: Bitmap.CompressFormat,
        val quality: Int,
        val autoGrayscale: Boolean,
        val originalSize: Long,
        val originalName: String,
    )

    private fun createFallbackResult(file: UniFile?, size: Long): CompressionResult {
        return CompressionResult(
            success = false,
            compressed = false,
            originalSize = size,
            finalSize = size,
            extension = file?.extension.orEmpty(),
            resultingFile = file,
        )
    }

    private fun checkUniFileSkippable(file: UniFile, originalSize: Long): CompressionResult? {
        try {
            val isAnimated = file.openInputStream()?.buffered()?.use(::isAnimatedStream) == true
            if (isAnimated) return createSkippedResult(file, originalSize, file.extension.orEmpty())
        } catch (_: Exception) {
            // Ignore and proceed
        }

        if (isAlreadyCompressed(file)) {
            return createSkippedResult(file, originalSize, file.extension.orEmpty())
        }
        return null
    }

    private fun resolveEffectiveParentDir(file: UniFile, parentDir: UniFile?): UniFile? {
        return parentDir
            ?: file.parentFile
            ?: file.filePath?.let { File(it).parentFile }?.let { UniFile.fromFile(it) }
    }

    private fun executeUniFileCompression(ctx: UniFileCompressionContext): CompressionResult {
        var bitmap: Bitmap? = null
        var processedBitmap: Bitmap? = null
        var effectiveOriginalSize = ctx.originalSize

        return try {
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            bitmap = ctx.file.openInputStream()?.let { raw ->
                CountingInputStream(raw).use { counting ->
                    val decoded = counting.buffered().use { buffered ->
                        BitmapFactory.decodeStream(buffered, null, options)
                    }
                    if (effectiveOriginalSize <= 0 && counting.bytesRead > 0) {
                        effectiveOriginalSize = counting.bytesRead
                    }
                    decoded
                }
            } ?: run {
                logcat(LogPriority.WARN) { "BitmapFactory.decodeStream returned NULL for ${ctx.originalName}" }
                ctx.tempFile.delete()
                return createFallbackResult(ctx.file, effectiveOriginalSize)
            }

            processedBitmap = if (ctx.autoGrayscale && isMonochrome(bitmap)) {
                applyGrayscaleOrCopy(bitmap)
            } else {
                bitmap
            }

            val compressedSize = writeBitmapToTemp(processedBitmap, ctx.tempFile, ctx.compressFormat, ctx.quality)
            logcat(LogPriority.INFO) { "Encoded ${ctx.originalName} with ${ctx.compressFormat} q=${ctx.quality}: compressedSize=$compressedSize, originalSize=$effectiveOriginalSize" }

            val isSmaller = effectiveOriginalSize > 0 && compressedSize < effectiveOriginalSize
            if (compressedSize > 0 && isSmaller) {
                commitUniFileReplacement(ctx, compressedSize, effectiveOriginalSize)
            } else {
                ctx.tempFile.delete()
                createSkippedResult(ctx.file, effectiveOriginalSize, ctx.file.extension.orEmpty())
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to compress image file: ${ctx.originalName}" }
            ctx.tempFile.delete()
            createFallbackResult(ctx.file, effectiveOriginalSize)
        } finally {
            if (processedBitmap != null && processedBitmap != bitmap) {
                processedBitmap.recycle()
            }
            bitmap?.recycle()
        }
    }

    private fun commitUniFileReplacement(
        ctx: UniFileCompressionContext,
        compressedSize: Long,
        effectiveOriginalSize: Long,
    ): CompressionResult {
        val targetFileName = "${ctx.baseName}.${ctx.targetExtension}"
        val sameName = targetFileName.equals(ctx.originalName, ignoreCase = true)
        val existingTarget = if (sameName) ctx.file else ctx.effectiveParentDir.findFile(targetFileName)
        val backupName = if (existingTarget != null) "$targetFileName.${UUID.randomUUID()}.bak" else null

        if (existingTarget != null && backupName != null && !existingTarget.renameTo(backupName)) {
            logcat(LogPriority.ERROR) { "Failed to move existing target $targetFileName to backup; keeping ${ctx.originalName}" }
            ctx.tempFile.delete()
            return createFallbackResult(ctx.file, effectiveOriginalSize)
        }

        val renamed = ctx.tempFile.renameTo(targetFileName)
        val finalFile = if (renamed) ctx.effectiveParentDir.findFile(targetFileName) else null
        if (finalFile == null) {
            logcat(LogPriority.ERROR) { "Failed to rename ${ctx.tempFile.name} to $targetFileName; restoring original" }
            if (existingTarget != null && backupName != null) {
                val restoredName = if (sameName) ctx.originalName else targetFileName
                existingTarget.renameTo(restoredName)
            }
            ctx.tempFile.delete()
            return createFallbackResult(ctx.file, effectiveOriginalSize)
        }

        if (sameName) {
            existingTarget?.delete()
        } else {
            existingTarget?.delete()
            ctx.file.delete()
        }

        return CompressionResult(
            success = true,
            compressed = true,
            originalSize = effectiveOriginalSize,
            finalSize = compressedSize,
            extension = ctx.targetExtension,
            resultingFile = finalFile,
        )
    }

    private fun writeBitmapToTemp(
        bitmap: Bitmap,
        tempFile: UniFile,
        compressFormat: Bitmap.CompressFormat,
        quality: Int,
    ): Long {
        var bytesWritten = 0L
        val encodeSuccess = tempFile.openOutputStream()?.buffered()?.use { rawOutput ->
            val countingOutput = object : FilterOutputStream(rawOutput) {
                override fun write(b: Int) {
                    out.write(b)
                    bytesWritten++
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    out.write(b, off, len)
                    bytesWritten += len
                }
            }
            bitmap.compress(compressFormat, quality.coerceIn(1, 100), countingOutput)
        } ?: false

        return if (encodeSuccess) {
            if (bytesWritten > 0) bytesWritten else tempFile.length()
        } else {
            -1L
        }
    }
}
// KMK <--

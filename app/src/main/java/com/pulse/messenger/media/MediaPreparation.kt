package com.pulse.messenger.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Presentation
import androidx.media3.transformer.Transformer
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Local, private media preparation. Original picker files are never modified. */
object MediaPreparation {
    data class PreparedFile(val file: File, val mimeType: String, val displayName: String, val originalBytes: Long)

    suspend fun prepareImage(
        context: Context,
        uri: Uri,
        rotationDegrees: Int = 0,
        cropMode: String = "original",
        brightness: Float = 0f,
        contrast: Float = 1f
    ): PreparedFile = withContext(Dispatchers.IO) {
        val originalSize = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L }.getOrDefault(-1L)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: error("Не удалось открыть изображение")
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "Формат изображения не поддерживается" }
        val maxDimension = 2048
        var sampleSize = 1
        while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > maxDimension) sampleSize *= 2
        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize.coerceAtLeast(1) }
        val source = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOptions) }
            ?: error("Не удалось декодировать изображение")
        val scale = minOf(1f, maxDimension.toFloat() / maxOf(source.width, source.height).coerceAtLeast(1))
        val resized = if (scale < 1f) Bitmap.createScaledBitmap(
            source,
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1),
            true
        ) else source
        val exifDegrees = runCatching {
            val orientation = context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        val oriented = if (exifDegrees == 0f && rotationDegrees % 360 == 0) resized else {
            Bitmap.createBitmap(resized, 0, 0, resized.width, resized.height,
                Matrix().apply { postRotate(exifDegrees + rotationDegrees.toFloat()) }, true)
        }
        val cropRect = when (cropMode) {
            "square" -> {
                val side = minOf(oriented.width, oriented.height)
                android.graphics.Rect((oriented.width-side)/2,(oriented.height-side)/2,(oriented.width+side)/2,(oriented.height+side)/2)
            }
            "portrait" -> {
                val target = 4f / 5f
                val sourceAspect = oriented.width.toFloat() / oriented.height.toFloat()
                if (sourceAspect > target) {
                    val width = (oriented.height * target).toInt().coerceAtLeast(1)
                    android.graphics.Rect((oriented.width-width)/2,0,(oriented.width+width)/2,oriented.height)
                } else {
                    val height = (oriented.width / target).toInt().coerceAtMost(oriented.height).coerceAtLeast(1)
                    android.graphics.Rect(0,(oriented.height-height)/2,oriented.width,(oriented.height+height)/2)
                }
            }
            else -> android.graphics.Rect(0,0,oriented.width,oriented.height)
        }
        val cropped = Bitmap.createBitmap(oriented, cropRect.left, cropRect.top, cropRect.width(), cropRect.height())
        val filtered = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
        val safeContrast = contrast.coerceIn(0.65f,1.45f)
        val safeBrightness = brightness.coerceIn(-0.25f,0.25f)
        val translate = (1f-safeContrast)*127.5f + safeBrightness*255f
        val colorMatrix = ColorMatrix(floatArrayOf(
            safeContrast,0f,0f,0f,translate,
            0f,safeContrast,0f,0f,translate,
            0f,0f,safeContrast,0f,translate,
            0f,0f,0f,1f,0f
        ))
        Canvas(filtered).drawBitmap(cropped,0f,0f,Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter=ColorMatrixColorFilter(colorMatrix) })
        val output = File(context.cacheDir, "pulse_image_${System.currentTimeMillis()}.jpg")
        FileOutputStream(output).use { stream ->
            check(filtered.compress(Bitmap.CompressFormat.JPEG, 84, stream)) { "Не удалось сжать изображение" }
        }
        source.recycle()
        if (resized !== source) resized.recycle()
        if (oriented !== source && oriented !== resized) oriented.recycle()
        if (cropped !== oriented && cropped !== resized && cropped !== source) cropped.recycle()
        filtered.recycle()
        PreparedFile(output, "image/jpeg", output.name, originalSize)
    }

    /** Downscales to at most 720p and normalizes video/audio to H.264/AAC MP4. */
    suspend fun prepareVideo(
        context: Context,
        uri: Uri,
        trimStartMs: Long = 0L,
        trimEndMs: Long? = null,
        verticalClip: Boolean = false
    ): PreparedFile {
        val originalSize = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L }.getOrDefault(-1L)
        }
        val output = File(context.cacheDir, "pulse_video_${System.currentTimeMillis()}.mp4")
        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(trimStartMs.coerceAtLeast(0L))
            .apply { if (trimEndMs != null && trimEndMs > trimStartMs) setEndPositionMs(trimEndMs) }
            .build()
        val source = MediaItem.Builder().setUri(uri).setClippingConfiguration(clipping).build()
        val presentation = if (verticalClip) {
            // Export an actual 9:16 frame, cropping the sides/top as required instead of
            // relying on a portrait PlayerView to crop a landscape source at playback time.
            Presentation.createForAspectRatio(9f / 16f, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        } else {
            Presentation.createForHeight(720)
        }
        val item = EditedMediaItem.Builder(source)
            .setEffects(Effects(emptyList(), listOf(presentation)))
            .build()
        suspendCancellableCoroutine<Unit> { continuation ->
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                    override fun onError(
                        composition: androidx.media3.transformer.Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        if (continuation.isActive) continuation.resumeWithException(exportException)
                    }
                })
                .build()
            continuation.invokeOnCancellation { runCatching { transformer.cancel() }; output.delete() }
            runCatching { transformer.start(item, output.absolutePath) }
                .onFailure { if (continuation.isActive) continuation.resumeWithException(it) }
        }
        check(output.isFile && output.length() > 0) { "Видеофайл не был подготовлен" }
        PreparedFile(output, "video/mp4", output.name, originalSize)
    }

    suspend fun readVideoDurationMs(context: Context, uri: Uri): Long = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally { runCatching { retriever.release() } }
    }

    suspend fun extractText(context: Context, uri: Uri, mimeType: String): String = withContext(Dispatchers.IO) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            if (mimeType.equals("application/pdf", true) || uri.lastPathSegment?.endsWith(".pdf", true) == true) {
                val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Не удалось открыть PDF")
                descriptor.use { pfd ->
                    val renderer = PdfRenderer(pfd)
                    renderer.use {
                        val pages = minOf(renderer.pageCount, 30)
                        buildString {
                            for (index in 0 until pages) {
                                renderer.openPage(index).use { page ->
                                    val scale = minOf(2f, 1800f / page.width.coerceAtLeast(1))
                                    val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    val recognized = try {
                                        recognize(recognizer, InputImage.fromBitmap(bitmap, 0))
                                    } finally { bitmap.recycle() }
                                    if (recognized.isNotBlank()) append("\n--- Страница ${index + 1} ---\n").append(recognized)
                                }
                            }
                        }
                    }
                }
            } else {
                val image = InputImage.fromFilePath(context, uri)
                recognize(recognizer, image)
            }
        } finally {
            recognizer.close()
        }
    }

    private suspend fun recognize(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        image: InputImage
    ): String = suspendCancellableCoroutine { continuation ->
        recognizer.process(image)
            .addOnSuccessListener { result -> if (continuation.isActive) continuation.resume(result.text) }
            .addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
    }
}

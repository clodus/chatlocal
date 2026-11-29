package com.example.localollama

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AttachmentProcessor(private val context: Context) {

    private val attachmentsDir = File(context.filesDir, "attachments").apply {
        if (!exists()) mkdirs()
    }
    private val pdfInitialized = AtomicBoolean(false)

    companion object {
        private const val MAX_EXTRACTED_CHARS = 3000
    }

    suspend fun processUri(uri: Uri): PendingAttachment = withContext(Dispatchers.IO) {
        val fileName = resolveFileName(uri) ?: "fichier_${System.currentTimeMillis()}"
        val mimeType = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT) ?: ""
        val lowerName = fileName.lowercase(Locale.ROOT)

        val isImage = mimeType.startsWith("image/") ||
                lowerName.endsWith(".jpg") ||
                lowerName.endsWith(".jpeg") ||
                lowerName.endsWith(".png") ||
                lowerName.endsWith(".webp") ||
                lowerName.endsWith(".bmp")

        if (isImage) {
            processImage(uri, fileName)
        } else {
            processDocument(uri, fileName, mimeType, lowerName)
        }
    }

    private suspend fun processImage(uri: Uri, fileName: String): PendingAttachment {
        val bitmap = decodeDownsampledBitmap(uri, maxDimension = 1600)
            ?: throw IllegalStateException("Impossible de décoder cette image.")

        val previewFile = File(attachmentsDir, "img_${System.currentTimeMillis()}.jpg")
        savePreviewBitmap(bitmap, previewFile, maxDimension = 720)

        val inputImage = InputImage.fromBitmap(bitmap, 0)

        // 1. Reconnaissance optique de caractères (OCR 100% hors-ligne)
        val ocrText = runOcrOnBitmap(bitmap)

        // 2. Détection d'objets et de scène visuelle (100% hors-ligne)
        val labelsList = runCatching {
            val options = ImageLabelerOptions.Builder()
                .setConfidenceThreshold(0.50f)
                .build()
            val labeler = ImageLabeling.getClient(options)
            val labels = labeler.process(inputImage).awaitResult()
            labeler.close()
            labels.take(6).map { label ->
                "${label.text} (${(label.confidence * 100).toInt()}%)"
            }
        }.getOrDefault(emptyList())

        val width = bitmap.width
        val height = bitmap.height

        val contextBuilder = StringBuilder()
        contextBuilder.append("[Image jointe : ").append(fileName)
            .append(" (").append(width).append("x").append(height).append(" px)]\n")

        if (labelsList.isNotEmpty()) {
            contextBuilder.append("Éléments visuels détectés : ")
                .append(labelsList.joinToString(", "))
                .append("\n")
        }

        if (ocrText.isNotBlank()) {
            val trimmedOcr = if (ocrText.length > MAX_EXTRACTED_CHARS) {
                ocrText.take(MAX_EXTRACTED_CHARS) + "\n...[texte tronqué]"
            } else {
                ocrText
            }
            contextBuilder.append("Texte détecté dans l'image (OCR) :\n")
                .append(trimmedOcr)
        } else {
            contextBuilder.append("Aucun texte imprimé détecté dans l'image.")
        }

        val summaryBadge = when {
            ocrText.isNotBlank() && labelsList.isNotEmpty() ->
                "Image analysée • OCR (${ocrText.length} car.) + ${labelsList.size} éléments"
            ocrText.isNotBlank() ->
                "Image analysée • Texte OCR extrait (${ocrText.length} car.)"
            labelsList.isNotEmpty() ->
                "Image analysée • ${labelsList.joinToString(", ").take(40)}"
            else ->
                "Image prête (${width}x${height})"
        }

        return PendingAttachment(
            name = fileName,
            type = AttachmentType.IMAGE,
            localPreviewPath = previewFile.absolutePath,
            extractedContext = contextBuilder.toString(),
            summaryBadge = summaryBadge
        )
    }

    private suspend fun processDocument(
        uri: Uri,
        fileName: String,
        mimeType: String,
        lowerName: String
    ): PendingAttachment {
        val rawText: String
        val docBadge: String

        when {
            mimeType == "application/pdf" || lowerName.endsWith(".pdf") -> {
                if (pdfInitialized.compareAndSet(false, true)) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                }
                var pageCount = 0
                val strippedText = context.contentResolver.openInputStream(uri)?.use { input ->
                    PDDocument.load(input).use { pdf ->
                        pageCount = pdf.numberOfPages
                        val maxPages = minOf(pageCount, 20)
                        val stripper = PDFTextStripper().apply {
                            startPage = 1
                            endPage = maxPages
                        }
                        stripper.getText(pdf).trim()
                    }
                } ?: throw IllegalStateException("Impossible d'ouvrir le fichier PDF.")

                if (strippedText.isNotBlank()) {
                    rawText = strippedText
                    docBadge = "PDF • ${pageCount} page(s)"
                } else {
                    val ocrPdfText = extractScannedPdfViaOcr(uri, maxPages = 3)
                    rawText = ocrPdfText
                    docBadge = "PDF scanné (OCR) • ${pageCount} page(s)"
                }
            }

            lowerName.endsWith(".docx") ||
                    mimeType == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> {
                rawText = extractDocxText(uri).trim()
                docBadge = "Document Word (.docx)"
            }

            else -> {
                rawText = readPlainText(uri).trim()
                val ext = fileName.substringAfterLast('.', "TXT").uppercase(Locale.ROOT).take(6)
                docBadge = "Fichier ${ext}"
            }
        }

        if (rawText.isBlank()) {
            throw IllegalStateException(
                "Aucun texte lisible n'a pu être extrait de ${fileName}."
            )
        }

        val wasTruncated = rawText.length > MAX_EXTRACTED_CHARS
        val clipped = if (wasTruncated) {
            rawText.take(MAX_EXTRACTED_CHARS) +
                    "\n...[Document tronqué à ${MAX_EXTRACTED_CHARS} caractères pour tenir dans la mémoire du LLM local]"
        } else {
            rawText
        }

        val formattedContext = "[Document joint : ${fileName} (${docBadge})]\nContenu extrait :\n${clipped}"
        val summary = "${docBadge} • ${rawText.length} caractères extraits"

        return PendingAttachment(
            name = fileName,
            type = AttachmentType.DOCUMENT,
            localPreviewPath = null,
            extractedContext = formattedContext,
            summaryBadge = summary
        )
    }

    private suspend fun runOcrOnBitmap(bitmap: Bitmap): String {
        return runCatching {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val visionText = recognizer.process(inputImage).awaitResult()
            recognizer.close()
            visionText.text.trim()
        }.getOrDefault("")
    }

    private suspend fun extractScannedPdfViaOcr(uri: Uri, maxPages: Int): String {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return ""
        val sb = StringBuilder()
        try {
            val renderer = PdfRenderer(pfd)
            try {
                val count = minOf(renderer.pageCount, maxPages)
                for (i in 0 until count) {
                    val page = renderer.openPage(i)
                    try {
                        val width = (page.width * 2).coerceIn(600, 1600)
                        val height = (page.height * 2).coerceIn(600, 2200)
                        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pageText = runOcrOnBitmap(bmp)
                        bmp.recycle()
                        if (pageText.isNotBlank()) {
                            sb.append("--- Page ").append(i + 1).append(" ---\n")
                                .append(pageText).append("\n")
                        }
                    } finally {
                        page.close()
                    }
                    if (sb.length >= MAX_EXTRACTED_CHARS) break
                }
            } finally {
                renderer.close()
            }
        } catch (_: Exception) {
            // Ignorer si le descripteur ne supporte pas le rendu natif
        } finally {
            runCatching { pfd.close() }
        }
        return sb.toString().trim()
    }

    private fun extractDocxText(uri: Uri): String {
        val sb = StringBuilder()
        context.contentResolver.openInputStream(uri)?.use { rawStream ->
            ZipInputStream(rawStream).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        val parser = Xml.newPullParser()
                        parser.setInput(zip, "UTF-8")
                        var event = parser.eventType
                        while (event != XmlPullParser.END_DOCUMENT) {
                            if (event == XmlPullParser.START_TAG && (parser.name == "t" || parser.name == "w:t")) {
                                sb.append(parser.nextText())
                            } else if (event == XmlPullParser.END_TAG && (parser.name == "p" || parser.name == "w:p")) {
                                sb.append('\n')
                            }
                            if (sb.length > MAX_EXTRACTED_CHARS * 2) break
                            event = parser.next()
                        }
                        break
                    }
                    entry = zip.nextEntry
                }
            }
        } ?: throw IllegalStateException("Impossible de lire le document .docx.")
        return sb.toString()
    }

    private fun readPlainText(uri: Uri): String {
        val sb = StringBuilder()
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                val buffer = CharArray(4096)
                var read: Int
                while (reader.read(buffer).also { read = it } != -1) {
                    sb.append(buffer, 0, read)
                    if (sb.length > MAX_EXTRACTED_CHARS * 3) break
                }
            }
        } ?: throw IllegalStateException("Impossible de lire le fichier texte.")
        return sb.toString()
    }

    private fun decodeDownsampledBitmap(uri: Uri, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOptions)
        } ?: return null

        val rotationDegrees = context.contentResolver.openInputStream(uri)?.use { exifStream ->
            runCatching {
                val exif = ExifInterface(exifStream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }.getOrDefault(0f)
        } ?: 0f

        return if (rotationDegrees != 0f) {
            val matrix = Matrix().apply { postRotate(rotationDegrees) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated != decoded) decoded.recycle()
            rotated
        } else {
            decoded
        }
    }

    private fun savePreviewBitmap(source: Bitmap, dest: File, maxDimension: Int) {
        val ratio = minOf(
            1f,
            maxDimension.toFloat() / maxOf(source.width, source.height).toFloat()
        )
        val targetW = (source.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).toInt().coerceAtLeast(1)
        val scaled = if (ratio < 1f) {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        } else {
            source
        }
        FileOutputStream(dest).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) {
                return cursor.getString(nameIndex)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { res ->
            if (cont.isActive) cont.resume(res)
        }
        addOnFailureListener { err ->
            if (cont.isActive) cont.resumeWithException(err)
        }
        addOnCanceledListener {
            cont.cancel()
        }
    }
}

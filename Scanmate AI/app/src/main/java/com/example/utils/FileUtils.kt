package com.example.utils

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

object FileUtils {
    fun createUniqueImageFile(context: Context): File {
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val imageFileName = "SCAN_${timeStamp}_"
        val storageDir = context.getExternalFilesDir("Scans")
        if (storageDir?.exists() == false) storageDir.mkdirs()
        return File.createTempFile(imageFileName, ".jpg", storageDir)
    }

    fun appFolder(context: Context, name: String): File? {
        val dir = context.getExternalFilesDir(name)
        if (dir?.exists() == false) dir.mkdirs()
        return dir
    }

    fun listManagedFiles(context: Context): List<File> {
        val folders = listOf("Scans", "PDFs", "QRCodes", "OCR", "Backups")
        return folders.flatMap { folder ->
            appFolder(context, folder)?.listFiles()?.filter { it.isFile } ?: emptyList()
        }.sortedByDescending { it.lastModified() }
    }

    fun shareFile(context: Context, file: File, mimeType: String = mimeTypeFor(file)) {
        if (!file.exists() || file.length() == 0L) {
            Toast.makeText(context, "File is missing or empty", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share File"))
    }

    fun openFile(context: Context, file: File, mimeType: String = mimeTypeFor(file)) {
        if (!file.exists() || file.length() == 0L) {
            Toast.makeText(context, "File is missing or empty", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(Intent.createChooser(intent, "Open with"))
        } catch (e: Exception) {
            Toast.makeText(context, "No app found to open this file", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareText(context: Context, text: String, title: String = "Share Text") {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(shareIntent, title))
    }

    fun copyUriToImageFile(context: Context, uri: Uri): File? {
        return try {
            val file = createUniqueImageFile(context)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            } ?: return null
            if (file.exists() && file.length() > 0L) file else null
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    suspend fun saveTextFile(context: Context, text: String, filename: String): File? = withContext(Dispatchers.IO) {
        try {
            val storageDir = appFolder(context, "OCR") ?: return@withContext null
            val safeName = filename.ifBlank { "OCR_${System.currentTimeMillis()}" }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val file = File(storageDir, if (safeName.endsWith(".txt")) safeName else "$safeName.txt")
            FileOutputStream(file).use { out -> out.write(text.toByteArray()) }
            file.takeIf { it.exists() && it.length() > 0L }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    suspend fun saveBitmapAsPng(context: Context, bitmap: Bitmap, filename: String): File? = withContext(Dispatchers.IO) {
        try {
            val storageDir = appFolder(context, "QRCodes") ?: return@withContext null
            val safeName = filename.ifBlank { "QR_${System.currentTimeMillis()}" }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val file = File(storageDir, if (safeName.endsWith(".png")) safeName else "$safeName.png")
            FileOutputStream(file).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return@withContext null
            }
            file.takeIf { it.exists() && it.length() > 0L }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun decodeSampledBitmap(path: String, reqWidth: Int = 1600, reqHeight: Int = 1600): Bitmap? {
        return try {
            val file = File(path)
            if (!file.exists() || file.length() == 0L) return null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            options.inSampleSize = calculateInSampleSize(options, reqWidth, reqHeight)
            options.inJustDecodeBounds = false
            options.inPreferredConfig = Bitmap.Config.ARGB_8888
            BitmapFactory.decodeFile(path, options)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return max(1, inSampleSize)
    }

    suspend fun generatePdf(context: Context, images: List<Bitmap>, filename: String): File? = withContext(Dispatchers.IO) {
        generatePdfInternal(context, images, filename)
    }

    suspend fun generatePdfFromPaths(
        context: Context,
        imagePaths: List<String>,
        filename: String,
        quality: PdfExportQuality = PdfExportQuality.BALANCED
    ): File? = withContext(Dispatchers.IO) {
        val targetSize = when (quality) {
            PdfExportQuality.SMALL -> 1200
            PdfExportQuality.BALANCED -> 1800
            PdfExportQuality.HIGH -> 2600
        }
        val validPaths = imagePaths.filter { path ->
            val file = File(path)
            file.exists() && file.length() > 0L
        }
        if (validPaths.isEmpty()) return@withContext null
        val bitmaps = validPaths.mapNotNull { decodeSampledBitmap(it, targetSize, targetSize) }
        generatePdfInternal(context, bitmaps, filename)
    }

    private fun generatePdfInternal(context: Context, images: List<Bitmap>, filename: String): File? {
        if (images.isEmpty()) return null
        val pdfDocument = PdfDocument()
        return try {
            val a4Width = 595
            val a4Height = 842
            val whitePaint = Paint().apply { color = android.graphics.Color.WHITE }

            var pageNumber = 0
            images.forEach { bitmap ->
                if (bitmap.width <= 0 || bitmap.height <= 0) return@forEach
                pageNumber += 1
                val aspectRatio = bitmap.height.toFloat() / bitmap.width.toFloat()
                var targetWidth = a4Width
                var targetHeight = (targetWidth * aspectRatio).toInt().coerceAtLeast(1)

                if (targetHeight > a4Height) {
                    targetHeight = a4Height
                    targetWidth = (targetHeight / aspectRatio).toInt().coerceAtLeast(1)
                }

                val pageInfo = PdfDocument.PageInfo.Builder(a4Width, a4Height, pageNumber).create()
                val page = pdfDocument.startPage(pageInfo)
                page.canvas.drawRect(0f, 0f, a4Width.toFloat(), a4Height.toFloat(), whitePaint)
                val left = (a4Width - targetWidth) / 2f
                val top = (a4Height - targetHeight) / 2f
                val scaledBitmap = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
                page.canvas.drawBitmap(scaledBitmap, left, top, null)
                if (scaledBitmap !== bitmap) scaledBitmap.recycle()
                pdfDocument.finishPage(page)
            }

            if (pageNumber == 0) return null

            val storageDir = appFolder(context, "PDFs") ?: return null
            val safeName = filename.ifBlank { "ScanMate_${System.currentTimeMillis()}" }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .removeSuffix(".pdf")
            val file = File(storageDir, "$safeName.pdf")
            FileOutputStream(file).use { outputStream -> pdfDocument.writeTo(outputStream) }
            file.takeIf { it.exists() && it.length() > 0L } ?: run {
                file.delete()
                null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        } finally {
            try {
                pdfDocument.close()
            } catch (_: Exception) {
            }
        }
    }

    fun mimeTypeFor(file: File): String = when (file.extension.lowercase(Locale.US)) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "txt" -> "text/plain"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }

    fun applyFilter(original: Bitmap, type: FilterType): Bitmap {
        val config = original.config ?: Bitmap.Config.ARGB_8888
        val result = Bitmap.createBitmap(original.width, original.height, config)
        val canvas = Canvas(result)
        val paint = Paint()

        val colorMatrix = ColorMatrix()
        when (type) {
            FilterType.ORIGINAL -> Unit
            FilterType.GRAYSCALE -> colorMatrix.setSaturation(0f)
            FilterType.BLACK_WHITE -> {
                colorMatrix.setSaturation(0f)
                val contrast = 2.4f
                val brightness = -180f
                colorMatrix.postConcat(ColorMatrix(floatArrayOf(
                    contrast, 0f, 0f, 0f, brightness,
                    0f, contrast, 0f, 0f, brightness,
                    0f, 0f, contrast, 0f, brightness,
                    0f, 0f, 0f, 1f, 0f
                )))
            }
            FilterType.BRIGHT -> {
                val contrast = 1.2f
                val brightness = 30f
                colorMatrix.set(floatArrayOf(
                    contrast, 0f, 0f, 0f, brightness,
                    0f, contrast, 0f, 0f, brightness,
                    0f, 0f, contrast, 0f, brightness,
                    0f, 0f, 0f, 1f, 0f
                ))
            }
        }

        paint.colorFilter = ColorMatrixColorFilter(colorMatrix)
        canvas.drawBitmap(original, 0f, 0f, paint)
        return result
    }
}

enum class FilterType {
    ORIGINAL, GRAYSCALE, BLACK_WHITE, BRIGHT
}

enum class PdfExportQuality(val label: String, val description: String) {
    SMALL("Small", "Lower memory and smaller files"),
    BALANCED("Balanced", "Recommended for normal documents"),
    HIGH("High", "Sharper output for important scans")
}

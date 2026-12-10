package com.relay.automation.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.relay.automation.model.ActionBlock
import com.relay.automation.model.TypedValue
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object MediaFileExecutors {
    private const val MAX_ZIP_ENTRIES = 200
    private const val MAX_UNZIP_BYTES = 50L * 1024L * 1024L // 50 MB total extraction cap
    private val safeFileNameRegex = Regex("[^a-zA-Z0-9_-]")

    internal fun isSafeZipEntry(destDir: File, entryName: String): Boolean {
        if (entryName.isBlank()) return false
        val destCanonical = destDir.canonicalFile
        val destPrefix = destCanonical.path + File.separator
        val outCanonical = File(destCanonical, entryName).canonicalFile
        return outCanonical.path.startsWith(destPrefix)
    }
    private fun toShareableUri(context: Context, file: File): String = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file).toString()
    }.getOrElse { Uri.fromFile(file).toString() }



    private fun relayRoot(context: Context): File {
        val dir = context.getExternalFilesDir("relay_files") ?: File(context.filesDir, "relay_files")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    internal fun resolveTargetFile(context: Context, rawPath: String): File {
        val root = relayRoot(context).canonicalFile
        val trimmed = rawPath.trim().removePrefix("/")
        val candidate = File(root, trimmed.ifBlank { "output.txt" }).canonicalFile
        val rootPrefix = root.path + File.separator
        if (candidate.path != root.path && !candidate.path.startsWith(rootPrefix)) {
            throw SecurityException("Path traversal blocked: file access is confined to Relay sandbox directory")
        }
        return candidate
    }

    fun executeFileOperation(context: Context, block: ActionBlock.FileOperation, ctx: ExecutionContext): TypedValue {
        val pathStr = ExpressionResolver.resolve(block.pathExpr, ctx)
        val content = ExpressionResolver.resolve(block.contentExpr, ctx)
        val target = resolveTargetFile(context, pathStr)
        return when (block.operation.uppercase(Locale.US)) {
            "READ" -> {
                if (!target.exists()) throw IllegalStateException("File not found: ${target.absolutePath}")
                TypedValue.Text(target.readText(Charsets.UTF_8))
            }
            "WRITE" -> {
                target.parentFile?.mkdirs()
                target.writeText(content, Charsets.UTF_8)
                TypedValue.FileUri(toShareableUri(context, target), "text/plain")
            }
            "APPEND" -> {
                target.parentFile?.mkdirs()
                target.appendText(content + "\n", Charsets.UTF_8)
                TypedValue.FileUri(toShareableUri(context, target), "text/plain")
            }
            "DELETE" -> {
                val ok = target.deleteRecursively()
                TypedValue.Bool(ok)
            }
            "LIST" -> {
                val dir = if (pathStr.isBlank()) relayRoot(context) else target
                val items = dir.listFiles()?.sortedBy { it.name }?.map { it.name }.orEmpty()
                TypedValue.ListVal(items)
            }
            "ZIP" -> {
                val outZip = File(relayRoot(context), "${target.nameWithoutExtension.ifBlank { "archive" }}.zip")
                ZipOutputStream(FileOutputStream(outZip)).use { zos ->
                    if (target.isDirectory) {
                        target.walkTopDown().filter { it.isFile }.forEach { f ->
                            val rel = f.relativeTo(target).path
                            zos.putNextEntry(ZipEntry(rel))
                            FileInputStream(f).use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    } else if (target.exists()) {
                        zos.putNextEntry(ZipEntry(target.name))
                        FileInputStream(target).use { it.copyTo(zos) }
                        zos.closeEntry()
                    } else {
                        throw IllegalStateException("Nothing to zip at ${target.absolutePath}")
                    }
                }
                TypedValue.FileUri(toShareableUri(context, outZip), "application/zip")
            }
            "UNZIP" -> {
                if (!target.exists()) throw IllegalStateException("Archive not found: ${target.absolutePath}")
                val destDir = File(relayRoot(context), target.nameWithoutExtension.ifBlank { "unzipped" }).canonicalFile
                destDir.mkdirs()
                val extracted = mutableListOf<String>()
                var entryCount = 0
                var totalBytes = 0L
                val buf = ByteArray(8192)
                ZipInputStream(FileInputStream(target)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        entryCount++
                        if (entryCount > MAX_ZIP_ENTRIES) {
                            throw SecurityException("Zip extraction blocked: exceeded $MAX_ZIP_ENTRIES entry limit")
                        }
                        if (!isSafeZipEntry(destDir, entry.name)) {
                            throw SecurityException("Zip Slip blocked: entry escapes extraction directory")
                        }
                        val outFile = File(destDir, entry.name).canonicalFile
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val read = zis.read(buf)
                                    if (read <= 0) break
                                    totalBytes += read
                                    if (totalBytes > MAX_UNZIP_BYTES) {
                                        throw SecurityException("Zip Bomb blocked: exceeded ${MAX_UNZIP_BYTES / (1024 * 1024)} MB extraction limit")
                                    }
                                    fos.write(buf, 0, read)
                                }
                            }
                            extracted.add(outFile.absolutePath)
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                TypedValue.ListVal(extracted)
            }
            else -> throw IllegalArgumentException("Unsupported file operation: ${block.operation}")
        }
    }

    private fun loadBitmapFromInput(context: Context, rawUriOrPath: String): Bitmap {
        val trimmed = rawUriOrPath.trim()
        if (trimmed.isBlank()) throw IllegalArgumentException("Image URI or file path is empty")
        val uri = when {
            trimmed.startsWith("content://") -> Uri.parse(trimmed)
            trimmed.startsWith("file://") -> {
                val rawPath = Uri.parse(trimmed).path.orEmpty()
                val root = relayRoot(context).canonicalFile
                val rootPrefix = root.path + File.separator
                val candidate = File(rawPath).canonicalFile
                if (!candidate.path.startsWith(rootPrefix)) {
                    throw SecurityException("Blocked file:// image outside Relay sandbox directory")
                }
                Uri.fromFile(candidate)
            }
            else -> Uri.fromFile(resolveTargetFile(context, trimmed))
        }
        val maxDim = 2048
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IllegalStateException("Could not decode image from $trimmed")
        return bmp
    }

    fun executeImageTransform(context: Context, block: ActionBlock.ImageTransform, ctx: ExecutionContext): TypedValue {
        val srcStr = ExpressionResolver.resolve(block.inputUriExpr, ctx)
        val src = loadBitmapFromInput(context, srcStr)
        val op = block.operation.uppercase(Locale.US)
        val resultBmp: Bitmap = when (op) {
            "RESIZE" -> {
                val targetW = block.width.coerceIn(64, 4096)
                val targetH = ((src.height.toFloat() / src.width.coerceAtLeast(1)) * targetW).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(src, targetW, targetH, true)
            }
            "CROP_SQUARE" -> {
                val side = minOf(src.width, src.height)
                val x = (src.width - side) / 2
                val y = (src.height - side) / 2
                Bitmap.createBitmap(src, x, y, side, side)
            }
            "GRAYSCALE" -> {
                val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                val paint = Paint().apply {
                    val cm = ColorMatrix().apply { setSaturation(0f) }
                    colorFilter = ColorMatrixColorFilter(cm)
                }
                canvas.drawBitmap(src, 0f, 0f, paint)
                out
            }
            else -> src
        }

        val (format, ext, mime) = when (op) {
            "CONVERT_PNG" -> Triple(Bitmap.CompressFormat.PNG, "png", "image/png")
            "CONVERT_WEBP" -> Triple(Bitmap.CompressFormat.WEBP_LOSSY, "webp", "image/webp")
            else -> Triple(Bitmap.CompressFormat.JPEG, "jpg", "image/jpeg")
        }

        val imgDir = File(relayRoot(context), "images").apply { mkdirs() }
        val outFile = File(imgDir, "relay_${System.currentTimeMillis()}.$ext")
        FileOutputStream(outFile).use { fos ->
            resultBmp.compress(format, block.quality.coerceIn(10, 100), fos)
        }
        if (resultBmp !== src) resultBmp.recycle()
        src.recycle()
        return TypedValue.FileUri(toShareableUri(context, outFile), mime)
    }

    fun executeMakePdf(context: Context, block: ActionBlock.MakePdf, ctx: ExecutionContext): TypedValue {
        val title = ExpressionResolver.resolve(block.titleExpr, ctx).ifBlank { "Relay Document" }
        val content = ExpressionResolver.resolve(block.contentExpr, ctx)
        val pdfDir = File(relayRoot(context), "pdfs").apply { mkdirs() }
        val safeName = title.replace(safeFileNameRegex, "_").take(40).ifBlank { "relay_doc" }
        val outFile = File(pdfDir, "${safeName}_${System.currentTimeMillis()}.pdf")

        val doc = PdfDocument()
        try {
            val pageW = 595
            val pageH = 842
            val margin = 42f
            if (block.isImageUri) {
                val bmp = loadBitmapFromInput(context, content)
                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, 1).create()
                val page = doc.startPage(pageInfo)
                val maxW = pageW - margin * 2
                val maxH = pageH - margin * 2
                val scale = minOf(maxW / bmp.width.coerceAtLeast(1), maxH / bmp.height.coerceAtLeast(1), 1f)
                val drawW = (bmp.width * scale).toInt()
                val drawH = (bmp.height * scale).toInt()
                val scaled = Bitmap.createScaledBitmap(bmp, drawW.coerceAtLeast(1), drawH.coerceAtLeast(1), true)
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawBitmap(scaled, margin, margin, null)
                doc.finishPage(page)
                if (scaled !== bmp) scaled.recycle()
                bmp.recycle()
            } else {
                val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = 18f
                    isFakeBoldText = true
                }
                val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.DKGRAY
                    textSize = 11.5f
                }
                val maxLineWidth = pageW - margin * 2
                val wrappedLines = mutableListOf<String>()
                for (paragraph in content.split("\n")) {
                    if (paragraph.isBlank()) {
                        wrappedLines.add("")
                        continue
                    }
                    var current = ""
                    for (word in paragraph.split(" ")) {
                        val candidate = if (current.isEmpty()) word else "$current $word"
                        if (bodyPaint.measureText(candidate) <= maxLineWidth) {
                            current = candidate
                        } else {
                            if (current.isNotEmpty()) wrappedLines.add(current)
                            current = word
                        }
                    }
                    if (current.isNotEmpty()) wrappedLines.add(current)
                }

                var pageNum = 1
                var lineIdx = 0
                while (lineIdx < wrappedLines.size || pageNum == 1) {
                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create()
                    val page = doc.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    var y = margin + 16f
                    if (pageNum == 1) {
                        canvas.drawText(title, margin, y, titlePaint)
                        y += 28f
                    }
                    while (lineIdx < wrappedLines.size && y < pageH - margin) {
                        canvas.drawText(wrappedLines[lineIdx], margin, y, bodyPaint)
                        y += 16f
                        lineIdx++
                    }
                    doc.finishPage(page)
                    pageNum++
                    if (lineIdx >= wrappedLines.size) break
                }
            }
            FileOutputStream(outFile).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return TypedValue.FileUri(toShareableUri(context, outFile), "application/pdf")
    }

    suspend fun executeOcr(context: Context, block: ActionBlock.OcrExtractText, ctx: ExecutionContext): TypedValue {
        val raw = ExpressionResolver.resolve(block.imageUriExpr, ctx)
        val bmp = loadBitmapFromInput(context, raw)
        val image = InputImage.fromBitmap(bmp, 0)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            val text = suspendCancellableCoroutine<String> { cont ->
                recognizer.process(image)
                    .addOnSuccessListener { visionText -> cont.resume(visionText.text) }
                    .addOnFailureListener { e -> cont.resumeWithException(e) }
            }
            TypedValue.Text(text)
        } finally {
            recognizer.close()
            bmp.recycle()
        }
    }
}

package com.example.imgpdfzip

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import androidx.exifinterface.media.ExifInterface
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min

data class Item(val id: Long, val uri: Uri, val rotation: Int)

/** ملف داخل الأرشيف: المسار داخل الـ ZIP + مصدره */
data class ZipFile(val path: String, val uri: Uri, val size: Long)

/** عنصر اختاره المستخدم (ملف أو مجلد) */
data class ZipSrc(val name: String, val files: List<ZipFile>) {
    val size get() = files.sumOf { it.size }
}

object Util {
    private const val FOLDER = "ImagesPDF"

    fun exifDegrees(ctx: Context, uri: Uri): Int = try {
        ctx.contentResolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                6 -> 90; 3 -> 180; 8 -> 270; else -> 0
            }
        } ?: 0
    } catch (e: Exception) { 0 }

    /** تحميل صورة بحجم مصغّر مع تصحيح EXIF وتطبيق تدوير المستخدم */
    fun load(ctx: Context, uri: Uri, userRotation: Int, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        val deg = (exifDegrees(ctx, uri) + userRotation) % 360
        if (deg != 0) {
            val m = Matrix().apply { postRotate(deg.toFloat()) }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }
        return bmp
    }

    private fun saveToDownloads(ctx: Context, name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("تعذّر إنشاء الملف")
        ctx.contentResolver.openOutputStream(uri)!!.use(write)
        return uri
    }

    fun createPdf(ctx: Context, items: List<Item>, name: String, maxDim: Int): Uri {
        val doc = PdfDocument()
        var n = 0
        for (it in items) {
            val bmp = load(ctx, it.uri, it.rotation, maxDim) ?: continue
            val landscape = bmp.width > bmp.height
            val w = if (landscape) 842 else 595
            val h = if (landscape) 595 else 842
            val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, ++n).create())
            val s = min(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
            val dw = bmp.width * s
            val dh = bmp.height * s
            val l = (w - dw) / 2
            val t = (h - dh) / 2
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawBitmap(bmp, null, RectF(l, t, l + dw, t + dh), Paint(Paint.FILTER_BITMAP_FLAG))
            doc.finishPage(page)
            bmp.recycle()
        }
        if (n == 0) { doc.close(); error("لا توجد صور صالحة") }
        return try {
            saveToDownloads(ctx, ensureExt(name, "pdf"), "application/pdf") { doc.writeTo(it) }
        } finally { doc.close() }
    }

    fun createZip(ctx: Context, srcs: List<ZipSrc>, name: String): Uri {
        val used = HashSet<String>()
        return saveToDownloads(ctx, ensureExt(name, "zip"), "application/zip") { out ->
            ZipOutputStream(out.buffered()).use { zip ->
                for (f in srcs.flatMap { it.files }) {
                    var p = f.path; var i = 1
                    while (!used.add(p)) p = "(${i++}) ${f.path}"
                    zip.putNextEntry(ZipEntry(p))
                    ctx.contentResolver.openInputStream(f.uri)?.use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    fun ensureExt(name: String, ext: String): String {
        val n = name.trim().ifEmpty { "output" }
        return if (n.endsWith(".$ext", true)) n else "$n.$ext"
    }

    fun sizeOf(ctx: Context, uri: Uri): Long = try {
        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0
    } catch (e: Exception) { 0 }

    fun fmt(bytes: Long): String = when {
        bytes >= 1 shl 20 -> "%.2f MB".format(bytes / 1048576.0)
        bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    fun scanFile(ctx: Context, uri: Uri): ZipSrc? {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                val size = c.getLong(c.getColumnIndexOrThrow(OpenableColumns.SIZE))
                return ZipSrc(name, listOf(ZipFile(name, uri, size)))
            }
        }
        return null
    }

    fun scanTree(ctx: Context, uri: Uri): ZipSrc? {
        val root = DocumentFile.fromTreeUri(ctx, uri) ?: return null
        val out = ArrayList<ZipFile>()
        fun walk(d: DocumentFile, prefix: String) {
            for (f in d.listFiles()) {
                val nm = f.name ?: continue
                if (f.isDirectory) walk(f, "$prefix$nm/") else out.add(ZipFile("$prefix$nm", f.uri, f.length()))
            }
        }
        val rn = root.name ?: "folder"
        walk(root, "$rn/")
        return ZipSrc("📁 $rn", out)
    }
}

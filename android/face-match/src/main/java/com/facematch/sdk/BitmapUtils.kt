package com.facematch.sdk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

object BitmapUtils {
    private const val MAX_SOURCE_BYTES = 64L * 1024L * 1024L
    private const val MAX_DECODED_DIMENSION = 4096
    private const val MAX_DECODED_PIXELS = 8L * 1024L * 1024L

    fun decode(context: Context, uriString: String): Bitmap {
        require(uriString.isNotBlank()) { "Image URI must not be empty" }
        val uri = validateUri(context, Uri.parse(uriString))
        validateKnownSize(context, uri)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(context, uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) {
            "Unsupported or unreadable image"
        }

        var sampleSize = 1
        while (
            bounds.outWidth / sampleSize > MAX_DECODED_DIMENSION ||
            bounds.outHeight / sampleSize > MAX_DECODED_DIMENSION ||
            (bounds.outWidth.toLong() / sampleSize) * (bounds.outHeight.toLong() / sampleSize) > MAX_DECODED_PIXELS
        ) {
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = open(context, uri).use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
                ?: throw IllegalArgumentException("Unsupported or unreadable image")
        }
        val orientation = runCatching {
            open(context, uri).use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return orient(bitmap, orientation)
    }

    private fun validateUri(context: Context, uri: Uri): Uri {
        return when (uri.scheme?.lowercase()) {
            "content" -> {
                require(!uri.authority.isNullOrBlank()) { "Content URI must include an authority" }
                uri
            }
            "android.resource" -> uri
            "file" -> {
                val path = requireNotNull(uri.path) { "File URI must include a path" }
                val target = File(path).canonicalFile
                val allowedRoots = listOf(
                    context.filesDir,
                    context.cacheDir,
                    context.noBackupFilesDir,
                    context.codeCacheDir
                ).map { it.canonicalFile }
                require(allowedRoots.any { root ->
                    target == root || target.path.startsWith(root.path + File.separator)
                }) { "File URI must point to app-private storage" }
                Uri.fromFile(target)
            }
            else -> throw IllegalArgumentException(
                "Only content://, android.resource://, and app-private file:// images are supported"
            )
        }
    }

    private fun validateKnownSize(context: Context, uri: Uri) {
        val length = when (uri.scheme?.lowercase()) {
            "file" -> File(requireNotNull(uri.path)).length()
            "content", "android.resource" -> runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            }.getOrNull() ?: -1L
            else -> -1L
        }
        require(length <= 0L || length <= MAX_SOURCE_BYTES) { "Image file is too large" }
    }

    private fun open(context: Context, uri: Uri): InputStream {
        return when (uri.scheme?.lowercase()) {
            "content", "android.resource" -> context.contentResolver.openInputStream(uri)
            "file" -> FileInputStream(File(requireNotNull(uri.path)))
            null, "" -> FileInputStream(File(uri.toString()))
            else -> throw IllegalArgumentException("Only local content:// and file:// images are supported")
        } ?: throw IllegalArgumentException("Unable to open image: $uri")
    }

    private fun orient(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return source
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            .also { if (it !== source) source.recycle() }
    }

    fun rotateDegrees(source: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return source
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            .also { if (it !== source) source.recycle() }
    }

    fun mirrorHorizontal(source: Bitmap): Bitmap {
        val matrix = Matrix().apply { preScale(-1f, 1f) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            .also { if (it !== source) source.recycle() }
    }
}

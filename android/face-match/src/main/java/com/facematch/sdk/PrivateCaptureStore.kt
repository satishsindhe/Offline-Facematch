package com.facematch.sdk

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.UUID

/** Strictly scoped lifecycle management for temporary biometric captures. */
object PrivateCaptureStore {
    private const val DIRECTORY = "face-match"
    private const val PREFIX = "capture-"
    private const val SUFFIX = ".jpg"

    fun create(context: Context): File {
        val directory = directory(context)
        if (!directory.exists() && !directory.mkdirs()) {
            throw FaceMatchException("E_CAPTURE_FILE", "Unable to create the capture directory")
        }
        require(directory.isDirectory) { "Private capture path is not a directory" }
        return File(directory, "$PREFIX${UUID.randomUUID()}$SUFFIX")
    }

    fun deleteIfOwned(context: Context, uriString: String): Boolean {
        val uri = Uri.parse(uriString)
        if (uri.scheme?.lowercase() != "file") return false
        val path = uri.path ?: return false
        val directory = directory(context).canonicalFile
        val target = File(path).canonicalFile
        if (target.parentFile != directory || !isCapture(target)) return false
        return !target.exists() || target.delete()
    }

    fun clear(context: Context) {
        val directory = directory(context).canonicalFile
        val files = directory.listFiles() ?: return
        files.forEach { candidate ->
            runCatching {
                val target = candidate.canonicalFile
                if (target.parentFile == directory && target.isFile && isCapture(target)) {
                    target.delete()
                }
            }
        }
    }

    private fun directory(context: Context) = File(context.cacheDir, DIRECTORY)

    private fun isCapture(file: File) =
        file.name.startsWith(PREFIX) && file.name.endsWith(SUFFIX)
}

package com.tosho.gofilebot

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException

/**
 * Where finished downloads live. A download is first written to a temporary file inside the app,
 * then copied to its final home and the temporary file is removed:
 *  - "public": the phone's Movies/ToshoDrops folder (Downloads/ToshoDrops for non-video files).
 *    These files are the user's own: they do not count as app data and survive an uninstall.
 *  - "custom": a folder the user picked (any drive, SD card ...).
 * A saved file is remembered by its "path": a normal file path, or a content:// address.
 */
object Storage {
    const val MODE_PUBLIC = "public"
    const val MODE_CUSTOM = "custom"

    fun isContent(path: String) = path.startsWith("content://")

    fun uriOf(path: String): Uri = when {
        path.startsWith("http", ignoreCase = true) || isContent(path) -> Uri.parse(path)
        else -> Uri.fromFile(File(path))
    }

    fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mkv" -> "video/x-matroska"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "ts" -> "video/mp2t"
            "flv" -> "video/x-flv"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    fun isVideoName(name: String) = mimeOf(name).startsWith("video/")

    /** Short text for the settings screen. */
    fun describe(mode: String, treeUri: String): String =
        if (mode == MODE_CUSTOM && treeUri.isNotBlank()) {
            val id = try {
                DocumentsContract.getTreeDocumentId(Uri.parse(treeUri))
            } catch (e: Exception) {
                treeUri
            }
            Uri.decode(id).replace(':', '/')
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Movies/ToshoDrops"
        } else {
            "App folder (Android 9 and older)"
        }

    /**
     * Copies [source] to its final place and returns the saved path. The caller deletes [source].
     * Never returns the source itself. Throws IOException when the place is not available.
     */
    fun publish(context: Context, source: File, displayName: String, mode: String, treeUri: String): Pair<String, String> {
        val resolver = context.contentResolver
        val mime = mimeOf(displayName)

        if (mode == MODE_CUSTOM && treeUri.isNotBlank()) {
            val tree = Uri.parse(treeUri)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val doc = DocumentsContract.createDocument(resolver, parent, mime, displayName)
                ?: throw IOException("Could not create the file in the chosen folder")
            copyTo(context, source, doc)
            return doc.toString() to (nameOf(context, doc.toString()) ?: displayName)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val video = mime.startsWith("video/")
            val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, (if (video) "Movies/" else "Download/") + "ToshoDrops")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: throw IOException("Could not create the file in Movies")
            try {
                copyTo(context, source, uri)
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (e: Exception) {
                try { resolver.delete(uri, null, null) } catch (_: Exception) { }
                throw if (e is IOException) e else IOException(e.localizedMessage ?: "Save failed")
            }
            return uri.toString() to (nameOf(context, uri.toString()) ?: displayName)
        }

        throw IOException("Public storage needs Android 10 or newer")
    }

    /** Copies a saved file (path or content address) into a chosen folder. Returns the new path and name. */
    fun copyToTree(context: Context, path: String, treeUri: String, displayName: String): Pair<String, String> {
        val resolver = context.contentResolver
        val tree = Uri.parse(treeUri)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(resolver, parent, mimeOf(displayName), displayName)
            ?: throw IOException("Could not create the file in the chosen folder")
        try {
            val input = if (isContent(path)) resolver.openInputStream(Uri.parse(path)) else File(path).inputStream()
            val out = resolver.openOutputStream(doc, "w") ?: throw IOException("Could not open the destination")
            (input ?: throw IOException("Could not read the file")).use { i -> out.use { o -> i.copyTo(o, 256 * 1024) } }
        } catch (e: Exception) {
            try { DocumentsContract.deleteDocument(resolver, doc) } catch (_: Exception) { }
            throw if (e is IOException) e else IOException(e.localizedMessage ?: "Move failed")
        }
        return doc.toString() to (nameOf(context, doc.toString()) ?: displayName)
    }

    private fun copyTo(context: Context, source: File, dest: Uri) {
        val out = context.contentResolver.openOutputStream(dest, "w") ?: throw IOException("Could not open the destination")
        out.use { o -> source.inputStream().use { it.copyTo(o, 256 * 1024) } }
    }

    /** The file name Android knows this saved file by (null when it can't be read). */
    fun nameOf(context: Context, path: String): String? {
        if (!isContent(path)) return File(path).name
        return try {
            context.contentResolver.query(Uri.parse(path), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Exception) {
            null
        }
    }

    fun exists(context: Context, path: String): Boolean {
        if (!isContent(path)) return File(path).exists()
        return try {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(path), "r")?.use { true } ?: false
        } catch (e: Exception) {
            false
        }
    }

    fun delete(context: Context, path: String): Boolean {
        if (!isContent(path)) return File(path).delete()
        val uri = Uri.parse(path)
        return try {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            } else {
                context.contentResolver.delete(uri, null, null) > 0
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Returns the new path, or throws IOException with a readable reason. */
    fun rename(context: Context, path: String, newName: String): String {
        if (!isContent(path)) {
            val old = File(path)
            val target = File(old.parentFile, newName)
            if (target.exists()) throw IOException("A file with that name already exists")
            if (!old.renameTo(target)) throw IOException("Rename failed")
            return target.absolutePath
        }
        val uri = Uri.parse(path)
        try {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                return DocumentsContract.renameDocument(context.contentResolver, uri, newName)?.toString()
                    ?: throw IOException("Rename failed")
            }
            val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
            if (context.contentResolver.update(uri, values, null, null) < 1) throw IOException("Rename failed")
            return path
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Rename failed (" + (e.localizedMessage ?: "not allowed") + ")")
        }
    }
}

package com.sigma.tunedl.core

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File

object LibraryStore {

    fun tempDir(context: Context): File {
        val base = context.getExternalFilesDir("downloads") ?: File(context.filesDir, "downloads")
        return File(base, "tmp").apply { mkdirs() }
    }

    fun snapshot(dir: File): Set<String> =
        dir.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toSet()

    fun clearDir(dir: File) {
        dir.listFiles()?.forEach { it.deleteRecursively() }
    }

    /** All finished media files currently in [dir] (fallback when yt-dlp skips). */
    fun findMediaFiles(dir: File): List<File> {
        val imageExts = setOf("jpg", "jpeg", "png", "webp", "bmp")
        return dir.walkTopDown()
            .filter { it.isFile }
            .filter { f ->
                val n = f.name
                !n.endsWith(".part") && !n.endsWith(".ytdl") && !n.contains(".part-") &&
                    !n.endsWith(".description") && !n.endsWith(".info.json") &&
                    f.extension.lowercase() !in imageExts
            }
            .sortedBy { it.lastModified() }
            .toList()
    }

    fun findNewFiles(dir: File, before: Set<String>): List<File> =
        dir.walkTopDown()
            .filter { it.isFile && it.absolutePath !in before }
            .filter { f ->
                val n = f.name
                !n.endsWith(".part") && !n.endsWith(".ytdl") && !n.contains(".part-") &&
                    !n.endsWith(".description") && !n.endsWith(".info.json")
            }
            .sortedBy { it.lastModified() }
            .toList()

    fun mimeFor(file: File, isVideo: Boolean): String {
        val ext = file.extension.lowercase()
        mimeByExtension(ext, isVideo)?.let { return it }
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        return if (isVideo) "video/*" else "audio/*"
    }

    /** Copies finished yt-dlp files into the user-chosen save location. Returns content URIs. */
    fun saveFiles(
        context: Context,
        files: List<File>,
        settings: AppSettings,
        isVideo: Boolean,
    ): List<String> {
        val uris = mutableListOf<String>()
        for (file in files) {
            val uri = saveOne(context, file, settings, isVideo)
            uris += uri.toString()
            runCatching { file.delete() }
        }
        return uris
    }

    private fun saveOne(context: Context, file: File, settings: AppSettings, isVideo: Boolean): Uri {
        val mime = mimeFor(file, isVideo)
        val custom = settings.customTreeUri?.takeIf { settings.saveRoot == SaveRoot.CUSTOM }
        if (custom != null) {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(custom))
                ?: throw IllegalStateException("Custom folder is no longer available — pick it again in Settings")
            val dest = tree.createFile(mime, file.name)
                ?: throw IllegalStateException("Could not create file in custom folder")
            context.contentResolver.openOutputStream(dest.uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } ?: throw IllegalStateException("Could not open custom folder file for writing")
            return dest.uri
        }
        val root = settings.saveRoot.mediaStoreRoot ?: "Music"
        val relativePath = "${root}/${sanitizeFolderName(settings.folderName)}/"
        val collection = collectionFor(mime, root, isVideo)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        // Some OEM MediaStore implementations reject certain mime types in
        // the Audio/Video collections (e.g. Samsung: "Unsupported MIME type
        // audio/webm"). Fall back to the Downloads collection, which accepts
        // any mime as owner, before giving up.
        val attempts = mutableListOf<Pair<Uri, String>>()
        attempts += collection to mime
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            collection != MediaStore.Downloads.EXTERNAL_CONTENT_URI
        ) {
            attempts += MediaStore.Downloads.EXTERNAL_CONTENT_URI to mime
        }
        if (!isVideo) {
            attempts += MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "audio/ogg"
        }
        var lastError: Exception? = null
        for ((attemptCollection, attemptMime) in attempts) {
            values.put(MediaStore.MediaColumns.MIME_TYPE, attemptMime)
            val uri = try {
                context.contentResolver.insert(attemptCollection, values)
            } catch (e: IllegalArgumentException) {
                lastError = e
                continue
            }
            if (uri == null) continue
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                } ?: error("no output stream")
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                context.contentResolver.update(uri, done, null, null)
                return uri
            } catch (e: Exception) {
                lastError = e
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
        }
        throw IllegalStateException(
            "MediaStore insert failed (collection=$collection mime=$mime path=$relativePath)",
            lastError,
        )
    }

    /** Saves a .lrc/.txt sidecar next to where the track lands. */
    fun saveTextFile(
        context: Context,
        baseName: String,
        extension: String,
        content: String,
        settings: AppSettings,
    ): String? {
        val safeBase = sanitizeFileName(baseName.removeSuffix(".${extension}"))
        val fileName = "$safeBase.$extension"
        val custom = settings.customTreeUri?.takeIf { settings.saveRoot == SaveRoot.CUSTOM }
        if (custom != null) {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(custom)) ?: return null
            val dest = tree.createFile("text/plain", fileName) ?: return null
            context.contentResolver.openOutputStream(dest.uri)?.use {
                it.write(content.toByteArray(Charsets.UTF_8))
            } ?: return null
            return dest.uri.toString()
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val dir = File(context.getExternalFilesDir("lyrics") ?: context.filesDir, "lyrics")
                .apply { mkdirs() }
            val f = File(dir, fileName)
            f.writeText(content)
            return Uri.fromFile(f).toString()
        }
        val root = settings.saveRoot.mediaStoreRoot ?: "Music"
        val relativePath = "${root}/${sanitizeFolderName(settings.folderName)}/"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return null
        context.contentResolver.openOutputStream(uri)?.use {
            it.write(content.toByteArray(Charsets.UTF_8))
        } ?: return null
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        context.contentResolver.update(uri, done, null, null)
        return uri.toString()
    }

    private fun collectionFor(mime: String, root: String, isVideo: Boolean): Uri {
        // Keep mime, collection and RELATIVE_PATH consistent: OEM MediaStore
        // implementations reject e.g. video files under a Music/ path in the
        // Video collection. The Downloads collection (API 29+) accepts any
        // mime under any relative path we choose as owner.
        val downloadsOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        return when {
            root == Environment.DIRECTORY_DOWNLOADS && downloadsOk ->
                MediaStore.Downloads.EXTERNAL_CONTENT_URI
            isVideo && root == Environment.DIRECTORY_MOVIES ->
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            isVideo && downloadsOk ->
                MediaStore.Downloads.EXTERNAL_CONTENT_URI
            isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
    }

    fun listLibrary(context: Context, settings: AppSettings): List<LibraryItem> {
        val folder = sanitizeFolderName(settings.folderName)
        val items = mutableListOf<LibraryItem>()

        fun query(
            collection: Uri,
            isAudio: Boolean,
        ) {
            val hasDuration = true
            val columns = if (isAudio) {
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.TITLE,
                    MediaStore.MediaColumns.MIME_TYPE,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.Audio.Media.DURATION,
                    MediaStore.MediaColumns.DATE_ADDED,
                    MediaStore.Audio.Media.ALBUM_ID,
                )
            } else {
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.TITLE,
                    MediaStore.MediaColumns.MIME_TYPE,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.Video.Media.DURATION,
                    MediaStore.MediaColumns.DATE_ADDED,
                )
            }
            runCatching {
                context.contentResolver.query(
                    collection,
                    columns,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR " +
                        "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf("%/${folder}/%", "%/${folder}"),
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC",
                )?.use { c ->
                    while (c.moveToNext()) {
                        val idIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                        val id = c.getLong(idIdx)
                        val uri = ContentUris.withAppendedId(collection, id)
                        val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                        val titleIdx = c.getColumnIndex(MediaStore.MediaColumns.TITLE)
                        val mimeIdx = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                        val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        val durIdx = c.getColumnIndex(MediaStore.Audio.Media.DURATION)
                        val dateIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                        val albumIdx = if (isAudio) c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID) else -1
                        val displayName = if (nameIdx >= 0) c.getString(nameIdx) ?: "file" else "file"
                        items += LibraryItem(
                            uriString = uri.toString(),
                            displayName = displayName,
                            title = if (titleIdx >= 0) c.getString(titleIdx) ?: displayName else displayName,
                            mimeType = if (mimeIdx >= 0) c.getString(mimeIdx) else null,
                            sizeBytes = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L,
                            durationMs = if (hasDuration && durIdx >= 0) c.getLong(durIdx) else 0L,
                            albumId = if (albumIdx >= 0) c.getLong(albumIdx) else null,
                            isCustomTree = false,
                            addedAtSec = if (dateIdx >= 0) c.getLong(dateIdx) else 0L,
                        )
                    }
                }
            }
        }

        query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, isAudio = true)
        query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, isAudio = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, isAudio = false) }
        }

        val custom = settings.customTreeUri?.takeIf { settings.saveRoot == SaveRoot.CUSTOM }
        if (custom != null) {
            runCatching {
                val tree = DocumentFile.fromTreeUri(context, Uri.parse(custom))
                if (tree != null) {
                    fun walk(node: DocumentFile, depth: Int) {
                        if (depth > 3) return
                        for (child in node.listFiles()) {
                            if (child.isDirectory) {
                                walk(child, depth + 1)
                            } else if (child.isFile) {
                                val mime = child.type
                                if (mime == null || !(mime.startsWith("audio") || mime.startsWith("video"))) continue
                                if (items.any { it.uriString == child.uri.toString() }) continue
                                items += LibraryItem(
                                    uriString = child.uri.toString(),
                                    displayName = child.name ?: "file",
                                    title = (child.name ?: "file").substringBeforeLast('.'),
                                    mimeType = mime,
                                    sizeBytes = child.length(),
                                    durationMs = probeDuration(context, child.uri),
                                    albumId = null,
                                    isCustomTree = true,
                                    addedAtSec = child.lastModified() / 1000,
                                )
                            }
                        }
                    }
                    walk(tree, 0)
                }
            }
        }

        return items
            .distinctBy { it.uriString }
            .sortedByDescending { it.addedAtSec }
    }

    private fun probeDuration(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return runCatching {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        }.getOrDefault(0L).also { retriever.release() }
    }

    fun deleteItem(context: Context, item: LibraryItem): Boolean {
        val uri = Uri.parse(item.uriString)
        return runCatching {
            if (item.isCustomTree) {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            } else {
                context.contentResolver.delete(uri, null, null) > 0
            }
        }.getOrDefault(false)
    }

    fun clearTemp(context: Context) {
        runCatching { tempDir(context).listFiles()?.forEach { it.deleteRecursively() } }
        runCatching {
            (context.getExternalFilesDir("lyrics") ?: File(context.filesDir, "lyrics"))
                .listFiles()?.forEach { it.delete() }
        }
    }
}

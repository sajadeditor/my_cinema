package com.cinelan.tv.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object LocalUsbScanner {
    private val VIDEO_EXTS = setOf("mkv", "mp4", "avi", "mov", "webm", "ts", "m4v", "wmv")

    private fun cleanName(name: String): String =
        name.substringBeforeLast('.').replace('.', ' ').replace('_', ' ').trim().ifBlank { name }

    suspend fun scanMediaStoreAndMounts(context: Context): List<MovieItem> = withContext(Dispatchers.IO) {
        val found = mutableListOf<MovieItem>()
        val seenPaths = mutableSetOf<String>()
        var nextId = -1

        // 1. Safe MediaStore query (works on most Android TV devices with READ_MEDIA_VIDEO / READ_EXTERNAL_STORAGE)
        try {
            val cols = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION
            )
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                cols,
                null,
                null,
                "${MediaStore.Video.Media.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                var count = 0
                while (cursor.moveToNext() && count < 200) {
                    val mediaId = cursor.getLong(idIdx)
                    val displayName = cursor.getString(nameIdx) ?: continue
                    val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mediaId).toString()
                    if (seenPaths.add(contentUri)) {
                        found.add(
                            MovieItem(
                                id = nextId--,
                                title = cleanName(displayName),
                                originalTitle = displayName,
                                year = null,
                                rating = "USB",
                                duration = "",
                                genres = "هارد اکسترنال TV",
                                overview = "پخش مستقیم از حافظه متصل به تلویزیون",
                                quality = displayName.substringAfterLast('.', "VIDEO").uppercase(),
                                folderPath = "USB TV",
                                videoFile = displayName,
                                filePath = contentUri,
                                sourceType = "tv_usb",
                                sourceName = "حافظه TV / USB",
                                hasPersianSub = false,
                                favorite = false,
                                watchLater = false,
                                watched = false,
                                progress = 0,
                                available = true,
                                subtitles = emptyList()
                            )
                        )
                        count++
                    }
                }
            }
        } catch (_: Exception) {}

        // 2. Also inspect mounted removable volumes under /storage safely
        try {
            val storageRoot = File("/storage")
            val volumes = storageRoot.listFiles()?.filter {
                it.isDirectory && it.name !in setOf("emulated", "self", "knox-emulated")
            } ?: emptyList()

            fun walkFile(dir: File, depth: Int) {
                if (depth > 3 || found.size >= 300) return
                val list = try { dir.listFiles() } catch (_: Exception) { null } ?: return
                for (f in list) {
                    if (f.isDirectory) {
                        if (!f.name.startsWith(".") && f.name != "Android") walkFile(f, depth + 1)
                    } else {
                        val ext = f.extension.lowercase()
                        if (ext in VIDEO_EXTS) {
                            val uriStr = Uri.fromFile(f).toString()
                            if (seenPaths.add(uriStr)) {
                                found.add(
                                    MovieItem(
                                        id = nextId--,
                                        title = cleanName(f.name),
                                        originalTitle = f.name,
                                        year = null,
                                        rating = "USB",
                                        duration = "",
                                        genres = "هارد اکسترنال TV",
                                        overview = "پخش مستقیم از ${dir.name}",
                                        quality = ext.uppercase(),
                                        folderPath = dir.absolutePath,
                                        videoFile = f.name,
                                        filePath = uriStr,
                                        sourceType = "tv_usb",
                                        sourceName = "هارد USB",
                                        hasPersianSub = false,
                                        favorite = false,
                                        watchLater = false,
                                        watched = false,
                                        progress = 0,
                                        available = true,
                                        subtitles = emptyList()
                                    )
                                )
                            }
                        }
                    }
                }
            }
            for (vol in volumes) {
                walkFile(vol, 0)
            }
        } catch (_: Exception) {}

        found.sortedBy { it.title.lowercase() }
    }

    suspend fun scanTree(context: Context, treeUri: Uri): List<MovieItem> = withContext(Dispatchers.IO) {
        val root = try { DocumentFile.fromTreeUri(context, treeUri) } catch (_: Exception) { null }
            ?: return@withContext emptyList()
        val found = mutableListOf<MovieItem>()
        var nextId = -1000
        fun walk(dir: DocumentFile, depth: Int) {
            if (depth > 3 || found.size >= 300) return
            val children = try { dir.listFiles() } catch (_: Exception) { emptyArray() }
            for (f in children) {
                if (f.isDirectory) {
                    walk(f, depth + 1)
                } else {
                    val name = f.name ?: continue
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext in VIDEO_EXTS) {
                        found.add(
                            MovieItem(
                                id = nextId--,
                                title = cleanName(name),
                                originalTitle = name,
                                year = null,
                                rating = "USB",
                                duration = "",
                                genres = "هارد اکسترنال TV",
                                overview = "پخش مستقیم از هارد اکسترنال متصل به تلویزیون",
                                quality = ext.uppercase(),
                                folderPath = dir.name ?: "USB",
                                videoFile = name,
                                filePath = f.uri.toString(),
                                sourceType = "tv_usb",
                                sourceName = "هارد USB تلویزیون",
                                hasPersianSub = false,
                                favorite = false,
                                watchLater = false,
                                watched = false,
                                progress = 0,
                                available = true,
                                subtitles = emptyList()
                            )
                        )
                    }
                }
            }
        }
        walk(root, 0)
        found.sortedBy { it.title.lowercase() }
    }
}

package com.cinelan.tv.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object LocalUsbScanner {
    private val VIDEO_EXTS = setOf("mkv", "mp4", "avi", "mov", "webm", "ts", "m4v", "wmv")

    suspend fun scanTree(context: Context, treeUri: Uri): List<MovieItem> = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext emptyList()
        val found = mutableListOf<MovieItem>()
        var nextId = -1
        fun walk(dir: DocumentFile, depth: Int) {
            if (depth > 4) return
            val children = try { dir.listFiles() } catch (_: Exception) { emptyArray() }
            for (f in children) {
                if (f.isDirectory) {
                    walk(f, depth + 1)
                } else {
                    val name = f.name ?: continue
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext in VIDEO_EXTS) {
                        val cleanTitle = name.substringBeforeLast('.')
                            .replace('.', ' ')
                            .replace('_', ' ')
                            .trim()
                        found.add(
                            MovieItem(
                                id = nextId--,
                                title = cleanTitle.ifBlank { name },
                                originalTitle = name,
                                year = null,
                                rating = "USB",
                                duration = "",
                                genres = "هارد اکسترنال TV",
                                overview = "پخش مستقیم از حافظه USB متصل به تلویزیون",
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

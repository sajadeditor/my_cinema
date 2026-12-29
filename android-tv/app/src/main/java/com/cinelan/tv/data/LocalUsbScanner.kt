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
    private val SERIES_PATTERNS = listOf(
        Regex("^(.*?)[._\\s-]+S(\\d{1,2})[._\\s-]*E(\\d{1,3})\\b", RegexOption.IGNORE_CASE),
        Regex("^(.*?)[._\\s-]+(\\d{1,2})x(\\d{1,3})\\b", RegexOption.IGNORE_CASE)
    )
    private val NOISE_RE = Regex(
        "\\b(2160p|4k|1080p|720p|480p|hdr|web-dl|webdl|webrip|bluray|brrip|bdrip|x264|x265|hevc|farsi|dubbed|subbed|softsub|film2media|digimoviez|zarfilm|valamovie|mobomovies|avamovie|hexdownload)\\b",
        RegexOption.IGNORE_CASE
    )
    private val YEAR_RE = Regex("\\b(19\\d{2}|20\\d{2})\\b")

    data class ParsedInfo(
        val title: String,
        val originalTitle: String,
        val year: Int?,
        val mediaType: String,
        val seriesName: String,
        val seasonNumber: Int?,
        val episodeNumber: Int?
    )

    fun parseFilename(rawName: String): ParsedInfo {
        val stem = rawName.substringBeforeLast('.')
        for (pat in SERIES_PATTERNS) {
            val m = pat.find(stem)
            if (m != null) {
                val showRaw = m.groupValues[1].replace('.', ' ').replace('_', ' ')
                val show = NOISE_RE.replace(YEAR_RE.replace(showRaw, ""), "")
                    .replace(Regex("\\s{2,}"), " ").trim().ifBlank { "سریال ناشناخته" }
                val season = m.groupValues[2].toIntOrNull()
                val ep = m.groupValues[3].toIntOrNull()
                val title = if (season != null && ep != null) {
                    "$show - S${season.toString().padStart(2, '0')}E${ep.toString().padStart(2, '0')}"
                } else show
                return ParsedInfo(title, show, null, "series", show, season, ep)
            }
        }
        val cleanedWithDots = stem.replace(Regex("[._\\[\\]()-]+"), " ")
        val yearMatch = YEAR_RE.find(cleanedWithDots)
        val year = yearMatch?.groupValues?.get(1)?.toIntOrNull()
        val beforeYear = if (yearMatch != null) cleanedWithDots.substring(0, yearMatch.range.first) else cleanedWithDots
        val clean = NOISE_RE.replace(beforeYear, "").replace(Regex("\\s{2,}"), " ").trim().ifBlank { stem }
        return ParsedInfo(clean, clean, year, "movie", "", null, null)
    }

    suspend fun scanMediaStoreAndMounts(context: Context): List<MovieItem> = withContext(Dispatchers.IO) {
        val found = mutableListOf<MovieItem>()
        val seenPaths = mutableSetOf<String>()
        var nextId = -1

        // 1. Safe MediaStore query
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
                while (cursor.moveToNext() && count < 300) {
                    val mediaId = cursor.getLong(idIdx)
                    val displayName = cursor.getString(nameIdx) ?: continue
                    val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mediaId).toString()
                    if (seenPaths.add(contentUri)) {
                        val parsed = parseFilename(displayName)
                        found.add(
                            MovieItem(
                                id = nextId--,
                                title = parsed.title,
                                originalTitle = parsed.originalTitle,
                                year = parsed.year,
                                rating = "",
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
                                subtitles = emptyList(),
                                mediaType = parsed.mediaType,
                                seriesName = parsed.seriesName,
                                seasonNumber = parsed.seasonNumber,
                                episodeNumber = parsed.episodeNumber
                            )
                        )
                        count++
                    }
                }
            }
        } catch (_: Exception) {}

        // 2. Mounted removable volumes under /storage
        try {
            val storageRoot = File("/storage")
            val volumes = storageRoot.listFiles()?.filter {
                it.isDirectory && it.name !in setOf("emulated", "self", "knox-emulated")
            } ?: emptyList()

            fun walkFile(dir: File, depth: Int) {
                if (depth > 3 || found.size >= 400) return
                val list = try { dir.listFiles() } catch (_: Exception) { null } ?: return
                for (f in list) {
                    if (f.isDirectory) {
                        if (!f.name.startsWith(".") && f.name != "Android") walkFile(f, depth + 1)
                    } else {
                        val ext = f.extension.lowercase()
                        if (ext in VIDEO_EXTS) {
                            val uriStr = Uri.fromFile(f).toString()
                            if (seenPaths.add(uriStr)) {
                                val parsed = parseFilename(f.name)
                                found.add(
                                    MovieItem(
                                        id = nextId--,
                                        title = parsed.title,
                                        originalTitle = parsed.originalTitle,
                                        year = parsed.year,
                                        rating = "",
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
                                        subtitles = emptyList(),
                                        mediaType = parsed.mediaType,
                                        seriesName = parsed.seriesName,
                                        seasonNumber = parsed.seasonNumber,
                                        episodeNumber = parsed.episodeNumber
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
            if (depth > 3 || found.size >= 400) return
            val children = try { dir.listFiles() } catch (_: Exception) { emptyArray() }
            for (f in children) {
                if (f.isDirectory) {
                    walk(f, depth + 1)
                } else {
                    val name = f.name ?: continue
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext in VIDEO_EXTS) {
                        val parsed = parseFilename(name)
                        found.add(
                            MovieItem(
                                id = nextId--,
                                title = parsed.title,
                                originalTitle = parsed.originalTitle,
                                year = parsed.year,
                                rating = "",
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
                                subtitles = emptyList(),
                                mediaType = parsed.mediaType,
                                seriesName = parsed.seriesName,
                                seasonNumber = parsed.seasonNumber,
                                episodeNumber = parsed.episodeNumber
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

package com.cinelan.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ApiClient(var baseUrl: String, var pairingToken: String) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun authed(builder: Request.Builder): Request =
        builder.addHeader("X-CineLAN-Token", pairingToken).build()

    fun signedMediaUrl(path: String): String {
        val enc = URLEncoder.encode(pairingToken, "UTF-8")
        return "$baseUrl$path?token=$enc"
    }

    suspend fun fetchMovies(): List<MovieItem> = withContext(Dispatchers.IO) {
        val req = authed(Request.Builder().url("$baseUrl/api/movies"))
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val arr = JSONArray(resp.body?.string() ?: "[]")
            List(arr.length()) { i -> parseMovie(arr.getJSONObject(i)) }
        }
    }

    suspend fun searchPersianSubtitles(movieId: Int): List<SubSearchResult> = withContext(Dispatchers.IO) {
        val req = authed(
            Request.Builder()
                .url("$baseUrl/api/movies/$movieId/subtitles/search")
                .post("{}".toRequestBody(jsonType))
        )
        http.newCall(req).execute().use { resp ->
            val obj = JSONObject(resp.body?.string() ?: "{}")
            val arr = obj.optJSONArray("results") ?: JSONArray()
            List(arr.length()) { i ->
                val r = arr.getJSONObject(i)
                SubSearchResult(
                    fileId = r.getInt("file_id"),
                    fileName = r.optString("file_name"),
                    release = r.optString("release"),
                    downloadCount = r.optInt("download_count"),
                    hashMatch = r.optBoolean("moviehash_match")
                )
            }
        }
    }

    suspend fun downloadPersianSubtitle(movieId: Int, fileId: Int): String = withContext(Dispatchers.IO) {
        val body = JSONObject().put("file_id", fileId).toString().toRequestBody(jsonType)
        val req = authed(Request.Builder().url("$baseUrl/api/movies/$movieId/subtitles/download").post(body))
        http.newCall(req).execute().use { resp ->
            JSONObject(resp.body?.string() ?: "{}").optString("file_name", "fa.srt")
        }
    }

    private fun parseMovie(o: JSONObject): MovieItem {
        val subsArr = o.optJSONArray("subtitles") ?: JSONArray()
        val subs = List(subsArr.length()) { idx ->
            val s = subsArr.getJSONObject(idx)
            SubtitleItem(
                id = s.getInt("id"),
                fileName = s.optString("file_name"),
                language = s.optString("language"),
                encoding = s.optString("encoding"),
                source = s.optString("source")
            )
        }
        return MovieItem(
            id = o.getInt("id"),
            title = o.optString("title"),
            originalTitle = o.optString("original_title"),
            year = if (o.isNull("year")) null else o.optInt("year"),
            rating = o.optString("rating"),
            duration = o.optString("duration"),
            genres = o.optString("genres"),
            overview = o.optString("overview"),
            quality = o.optString("quality"),
            folderPath = o.optString("folder_path"),
            videoFile = o.optString("video_file"),
            filePath = o.optString("file_path"),
            sourceType = o.optString("source_type", "pc"),
            sourceName = o.optString("source_name", "PC-HOME"),
            hasPersianSub = o.optInt("has_persian_sub", 0) == 1,
            favorite = o.optInt("favorite", 0) == 1,
            watchLater = o.optInt("watch_later", 0) == 1,
            watched = o.optInt("watched", 0) == 1,
            progress = o.optInt("progress", 0),
            available = o.optBoolean("available", false),
            subtitles = subs
        )
    }
}

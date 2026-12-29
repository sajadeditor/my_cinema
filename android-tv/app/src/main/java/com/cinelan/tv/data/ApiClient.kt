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

data class PairSession(val requestId: String, val code: String, val expiresIn: Int)

class ApiClient(var baseUrl: String, var pairingToken: String) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun authed(builder: Request.Builder): Request =
        builder.addHeader("X-CineLAN-Token", pairingToken).build()

    fun signedMediaUrl(path: String): String {
        val enc = URLEncoder.encode(pairingToken, "UTF-8")
        return "$baseUrl$path?token=$enc"
    }

    suspend fun requestPairing(deviceName: String = "Android TV"): PairSession = withContext(Dispatchers.IO) {
        val body = JSONObject().put("device_name", deviceName).toString().toRequestBody(jsonType)
        val req = Request.Builder().url("$baseUrl/api/pair/request").post(body).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val obj = JSONObject(resp.body?.string() ?: "{}")
            PairSession(obj.getString("request_id"), obj.getString("code"), obj.optInt("expires_in", 300))
        }
    }

    suspend fun checkPairingStatus(requestId: String): Pair<String, String?> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$baseUrl/api/pair/status/$requestId").get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val obj = JSONObject(resp.body?.string() ?: "{}")
            val st = obj.optString("status", "pending")
            val tok = if (obj.isNull("pairing_token")) null else obj.optString("pairing_token", "")
            Pair(st, tok)
        }
    }

    suspend fun fetchMovies(): List<MovieItem> = withContext(Dispatchers.IO) {
        val req = authed(Request.Builder().url("$baseUrl/api/movies"))
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val arr = JSONArray(resp.body?.string() ?: "[]")
            List(arr.length()) { i -> parseMovie(arr.getJSONObject(i)) }
        }
    }

    suspend fun fetchSources(): List<SourceItem> = withContext(Dispatchers.IO) {
        val req = authed(Request.Builder().url("$baseUrl/api/sources"))
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            val arr = JSONArray(resp.body?.string() ?: "[]")
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                SourceItem(o.getInt("id"), o.optString("name"), o.optString("path"), o.optString("source_type", "pc"))
            }
        }
    }

    suspend fun fetchCollections(): List<CollectionItem> = withContext(Dispatchers.IO) {
        val req = authed(Request.Builder().url("$baseUrl/api/collections"))
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            val arr = JSONArray(resp.body?.string() ?: "[]")
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                CollectionItem(o.getInt("id"), o.optString("name"), o.optInt("movie_count", 0))
            }
        }
    }

    suspend fun createCollection(name: String): Unit = withContext(Dispatchers.IO) {
        val body = JSONObject().put("name", name).toString().toRequestBody(jsonType)
        val req = authed(Request.Builder().url("$baseUrl/api/collections").post(body))
        http.newCall(req).execute().use { }
    }

    suspend fun toggleMovieCollection(movieId: Int, collectionId: Int, add: Boolean): Unit = withContext(Dispatchers.IO) {
        val b = Request.Builder().url("$baseUrl/api/movies/$movieId/collections/$collectionId")
        val req = authed(if (add) b.post("{}".toRequestBody(jsonType)) else b.delete())
        http.newCall(req).execute().use { }
    }

    suspend fun patchMovie(movieId: Int, updates: JSONObject): Unit = withContext(Dispatchers.IO) {
        val req = authed(Request.Builder().url("$baseUrl/api/movies/$movieId").patch(updates.toString().toRequestBody(jsonType)))
        http.newCall(req).execute().use { }
    }

    suspend fun fetchTmdbMetadata(movieId: Int): Unit = withContext(Dispatchers.IO) {
        val req = authed(Request.Builder().url("$baseUrl/api/movies/$movieId/fetch-metadata").post("{}".toRequestBody(jsonType)))
        http.newCall(req).execute().use { }
    }

    suspend fun searchPersianSubtitles(movieId: Int): List<SubSearchResult> = withContext(Dispatchers.IO) {
        val req = authed(Request.Builder().url("$baseUrl/api/movies/$movieId/subtitles/search").post("{}".toRequestBody(jsonType)))
        http.newCall(req).execute().use { resp ->
            val obj = JSONObject(resp.body?.string() ?: "{}")
            val arr = obj.optJSONArray("results") ?: JSONArray()
            List(arr.length()) { i ->
                val r = arr.getJSONObject(i)
                SubSearchResult(r.getInt("file_id"), r.optString("file_name"), r.optString("release"), r.optInt("download_count"), r.optBoolean("moviehash_match"))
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


    suspend fun fetchSeriesMetadata(seriesName: String): Unit = withContext(Dispatchers.IO) {
        val body = JSONObject().put("series_name", seriesName).toString().toRequestBody(jsonType)
        val req = authed(Request.Builder().url("$baseUrl/api/series/fetch-metadata").post(body))
        http.newCall(req).execute().use { }
    }

    suspend fun syncTvUsbFiles(files: List<MovieItem>, deviceId: String = "android-tv-usb", deviceName: String = "هارد اکسترنال TV"): List<MovieItem> = withContext(Dispatchers.IO) {
        val arr = JSONArray()
        for (f in files.take(400)) {
            arr.put(
                JSONObject()
                    .put("file_name", f.videoFile)
                    .put("uri", f.filePath)
                    .put("folder_name", f.folderPath)
                    .put("file_size", 0)
            )
        }
        val payload = JSONObject()
            .put("device_id", deviceId)
            .put("device_name", deviceName)
            .put("files", arr)
        val req = authed(Request.Builder().url("$baseUrl/api/tv_usb/sync").post(payload.toString().toRequestBody(jsonType)))
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext files
            val obj = JSONObject(resp.body?.string() ?: "{}")
            val items = obj.optJSONArray("items") ?: return@withContext files
            List(items.length()) { i -> parseMovie(items.getJSONObject(i)) }
        }
    }

    private fun parseMovie(o: JSONObject): MovieItem {
        val subsArr = o.optJSONArray("subtitles") ?: JSONArray()
        val subs = List(subsArr.length()) { idx ->
            val s = subsArr.getJSONObject(idx)
            SubtitleItem(s.getInt("id"), s.optString("file_name"), s.optString("language"), s.optString("encoding"), s.optString("source"))
        }
        val colArr = o.optJSONArray("collection_ids") ?: JSONArray()
        val colIds = List(colArr.length()) { idx -> colArr.getInt(idx) }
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
            subtitles = subs,
            collectionIds = colIds,
            mediaType = o.optString("media_type", "movie"),
            seriesName = o.optString("series_name", ""),
            seasonNumber = if (o.isNull("season_number")) null else o.optInt("season_number"),
            episodeNumber = if (o.isNull("episode_number")) null else o.optInt("episode_number"),
            customCategory = o.optString("custom_category", "")
        )
    }
}

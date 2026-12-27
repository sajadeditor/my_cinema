package com.cinelan.tv.data

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.ChannelLogoUtils
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import com.cinelan.tv.MainActivity
import com.cinelan.tv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object TvChannelHelper {
    private const val CHANNEL_INTERNAL_ID = "my_movie_home_channel"
    private const val CHANNEL_NAME = "My Movie"

    suspend fun syncHomeChannel(context: Context, apiClient: ApiClient, movies: List<MovieItem>) =
        withContext(Dispatchers.IO) {
            if (movies.isEmpty()) return@withContext
            try {
                val cr = context.contentResolver
                val channelId = getOrCreateChannelId(context) ?: return@withContext

                // Replace old preview items safely
                cr.delete(
                    TvContractCompat.buildPreviewProgramsUriForChannel(channelId),
                    null,
                    null
                )

                val items = movies.filter { it.sourceType != "tv_usb" }.take(12)
                for (m in items) {
                    val launchUri = Uri.parse("mymovie://play?movieId=${m.id}")
                    val posterUri = Uri.parse(apiClient.signedMediaUrl("/poster/${m.id}"))
                    val program = PreviewProgram.Builder()
                        .setChannelId(channelId)
                        .setType(TvContractCompat.PreviewPrograms.TYPE_MOVIE)
                        .setTitle(m.title)
                        .setDescription(m.overview.ifBlank { "${m.sourceName} · ${m.quality}" })
                        .setPosterArtUri(posterUri)
                        .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9)
                        .setIntentUri(launchUri)
                        .setInternalProviderId("movie_${m.id}")
                        .build()
                    cr.insert(TvContractCompat.PreviewPrograms.CONTENT_URI, program.toContentValues())
                }
            } catch (_: Exception) {
                // Non-fatal on TV launchers that restrict EPG writes
            }
        }

    private fun getOrCreateChannelId(context: Context): Long? {
        val cr = context.contentResolver
        val projection = arrayOf(
            TvContractCompat.Channels._ID,
            TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID
        )
        cr.query(TvContractCompat.Channels.CONTENT_URI, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val pid = cursor.getString(1)
                if (pid == CHANNEL_INTERNAL_ID) {
                    return cursor.getLong(0)
                }
            }
        }

        val appIntent = Intent(context, MainActivity::class.java)
        val channel = Channel.Builder()
            .setType(TvContractCompat.Channels.TYPE_PREVIEW)
            .setDisplayName(CHANNEL_NAME)
            .setAppLinkIntent(appIntent)
            .setInternalProviderId(CHANNEL_INTERNAL_ID)
            .build()

        val uri = cr.insert(TvContractCompat.Channels.CONTENT_URI, channel.toContentValues()) ?: return null
        val id = ContentUris.parseId(uri)
        try {
            val logo = BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher)
            if (logo != null) ChannelLogoUtils.storeChannelLogo(context, id, logo)
            TvContractCompat.requestChannelBrowsable(context, id)
        } catch (_: Exception) {}
        return id
    }
}

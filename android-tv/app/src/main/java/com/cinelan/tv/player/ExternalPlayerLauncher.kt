package com.cinelan.tv.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

enum class ExternalPlayer(val label: String, val pkg: String) {
    VLC("VLC Media Player", "org.videolan.vlc"),
    MX("MX Player", "com.mxtech.videoplayer.ad"),
    NOVA("Nova Video Player", "org.courville.nova"),
    JUST("Just Player", "com.brouken.player")
}

object ExternalPlayerLauncher {
    private val ALLOWED_SCHEMES = setOf("http", "https", "content", "file")

    fun play(context: Context, videoUrl: String, subtitleUrl: String?, title: String, player: ExternalPlayer) {
        val videoUri = Uri.parse(videoUrl)
        if (videoUri.scheme?.lowercase() !in ALLOWED_SCHEMES) {
            Toast.makeText(context, "آدرس ویدیو نامعتبر است", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(videoUri, "video/*")
            setPackage(player.pkg)
            putExtra("title", title.take(180))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!subtitleUrl.isNullOrBlank()) {
                val subUri = Uri.parse(subtitleUrl)
                if (subUri.scheme?.lowercase() in ALLOWED_SCHEMES) {
                    putExtra("subtitles_location", subUri)
                    putExtra("subs", arrayOf(subUri))
                    putExtra("subs.enable", arrayOf(subUri))
                }
            }
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "پلیر ${player.label} نصب نیست", Toast.LENGTH_LONG).show()
        }
    }
}

package com.cinelan.tv

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import com.cinelan.tv.data.ApiClient
import com.cinelan.tv.data.MdnsDiscovery
import com.cinelan.tv.ui.CineLanTvApp

class MainActivity : ComponentActivity() {
    private var mdns: MdnsDiscovery? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Strict 20 MB disk cache to protect limited Android TV storage
        val slimLoader = ImageLoader.Builder(this)
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("mymovie_img"))
                    .maxSizeBytes(20L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .build()
        Coil.setImageLoader(slimLoader)

        val prefs = getSharedPreferences("cinelan_prefs", Context.MODE_PRIVATE)
        val savedUrl = prefs.getString("server_url", "http://192.168.1.4:8096") ?: "http://192.168.1.4:8096"
        val savedToken = prefs.getString("pairing_token", "") ?: ""
        val savedUsbUri = prefs.getString("tv_usb_tree_uri", null)
        val initialMovieId = intent?.data?.getQueryParameter("movieId")?.toIntOrNull()

        setContent {
            var serverUrl by remember { mutableStateOf(savedUrl) }
            var pairingToken by remember { mutableStateOf(savedToken) }
            var usbTreeUri by remember { mutableStateOf(savedUsbUri) }
            var online by remember { mutableStateOf(false) }
            val client = remember(serverUrl, pairingToken) { ApiClient(serverUrl, pairingToken) }

            DisposableEffect(Unit) {
                mdns = MdnsDiscovery(this@MainActivity) { foundUrl ->
                    serverUrl = foundUrl
                    online = true
                    prefs.edit().putString("server_url", foundUrl).apply()
                }.also { it.start() }
                onDispose { mdns?.stop() }
            }

            CineLanTvApp(
                apiClient = client,
                serverOnline = online,
                savedUsbTreeUri = usbTreeUri,
                initialMovieId = initialMovieId,
                onSaveConnection = { newUrl, newToken ->
                    val cleanedUrl = newUrl.trim().trimEnd('/')
                    val cleanedToken = newToken.trim()
                    serverUrl = cleanedUrl
                    pairingToken = cleanedToken
                    prefs.edit()
                        .putString("server_url", cleanedUrl)
                        .putString("pairing_token", cleanedToken)
                        .apply()
                },
                onSaveUsbTreeUri = { uriStr ->
                    usbTreeUri = uriStr
                    prefs.edit().putString("tv_usb_tree_uri", uriStr).apply()
                }
            )
        }
    }
}

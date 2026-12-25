package com.cinelan.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cinelan.tv.data.ApiClient
import com.cinelan.tv.data.MovieItem
import com.cinelan.tv.player.ExternalPlayer
import com.cinelan.tv.player.ExternalPlayerLauncher
import kotlinx.coroutines.launch

@Composable
fun CineLanTvApp(apiClient: ApiClient, serverOnline: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var movies by remember { mutableStateOf<List<MovieItem>>(emptyList()) }
    var focused by remember { mutableStateOf<MovieItem?>(null) }
    var statusMsg by remember { mutableStateOf("در حال اتصال به سرور خانگی...") }
    var selectedPlayer by remember { mutableStateOf(ExternalPlayer.VLC) }

    fun reload() {
        scope.launch {
            try {
                val list = apiClient.fetchMovies()
                movies = list
                if (focused == null && list.isNotEmpty()) focused = list.first()
                statusMsg = if (list.isEmpty()) "کتالوگ خالی است — از پنل کامپیوتر اسکن کنید" else ""
            } catch (_: Exception) {
                statusMsg = "کامپیوتر خاموش یا در دسترس نیست (${apiClient.baseUrl})"
            }
        }
    }

    LaunchedEffect(apiClient.baseUrl) { reload() }

    Box(modifier = Modifier.fillMaxSize().background(CineLanColors.Obsidian)) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 22.dp)) {
            // Floating Glass Pill Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("CineLAN TV", color = CineLanColors.Crystal, fontSize = 20.sp, fontWeight = FontWeight.Black)
                Text(
                    text = if (serverOnline) "● متصل به PC-HOME" else "● حالت آفلاین",
                    color = if (serverOnline) CineLanColors.Online else CineLanColors.PcDown,
                    fontSize = 12.sp
                )
            }

            Spacer(Modifier.height(18.dp))

            // Hero Stage
            focused?.let { m ->
                Column(modifier = Modifier.fillMaxWidth(0.75f)) {
                    Text(
                        text = "${m.sourceName} · ${m.year ?: ""} · ${m.quality} · ★ ${m.rating}",
                        color = CineLanColors.Gold,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(m.title, color = CineLanColors.Crystal, fontSize = 36.sp, fontWeight = FontWeight.Black)
                    if (m.overview.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(m.overview, color = CineLanColors.Muted, fontSize = 13.sp, maxLines = 2)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = {
                                val videoUrl = "${apiClient.baseUrl}/stream/${m.id}"
                                val faSub = m.subtitles.firstOrNull { it.language == "fa" } ?: m.subtitles.firstOrNull()
                                val subUrl = faSub?.let { "${apiClient.baseUrl}/subtitle/${it.id}" }
                                ExternalPlayerLauncher.play(context, videoUrl, subUrl, m.title, selectedPlayer)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CineLanColors.Crystal, contentColor = CineLanColors.Obsidian),
                            shape = RoundedCornerShape(50)
                        ) { Text("پخش با ${selectedPlayer.label}", fontWeight = FontWeight.Bold) }

                        if (!m.hasPersianSub) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        try {
                                            val hits = apiClient.searchPersianSubtitles(m.id)
                                            if (hits.isNotEmpty()) {
                                                apiClient.downloadPersianSubtitle(m.id, hits.first().fileId)
                                                statusMsg = "زیرنویس فارسی دانلود شد"
                                                reload()
                                            } else {
                                                statusMsg = "زیرنویس فارسی پیدا نشد"
                                            }
                                        } catch (_: Exception) {
                                            statusMsg = "خطا در جستجوی زیرنویس فارسی"
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(50)
                            ) { Text("دانلود زیرنویس فارسی", color = CineLanColors.Gold) }
                        }
                    }
                }
            } ?: Text(statusMsg, color = CineLanColors.Muted, fontSize = 14.sp)

            Spacer(Modifier.weight(1f))

            if (statusMsg.isNotBlank()) {
                Text(statusMsg, color = CineLanColors.Gold, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
            }

            // 16:9 Cinema Shelf
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(movies, key = { it.id }) { m ->
                    val isSel = focused?.id == m.id
                    Box(
                        modifier = Modifier
                            .width(220.dp)
                            .height(124.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(if (isSel) 2.dp else 1.dp, if (isSel) Color.White else Color(0x22FFFFFF), RoundedCornerShape(14.dp))
                            .background(CineLanColors.SurfaceGlass)
                            .clickable { focused = m }
                    ) {
                        AsyncImage(
                            model = "${apiClient.baseUrl}/poster/${m.id}",
                            contentDescription = m.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .background(Color(0xB3050608))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(m.title, color = Color.White, fontSize = 12.sp, maxLines = 1, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

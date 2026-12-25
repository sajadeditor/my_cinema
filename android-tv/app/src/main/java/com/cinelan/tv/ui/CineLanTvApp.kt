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
fun CineLanTvApp(
    apiClient: ApiClient,
    serverOnline: Boolean,
    onSaveConnection: (String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var movies by remember { mutableStateOf<List<MovieItem>>(emptyList()) }
    var focused by remember { mutableStateOf<MovieItem?>(null) }
    var statusMsg by remember { mutableStateOf("در حال اتصال به سرور خانگی...") }
    var selectedPlayer by remember { mutableStateOf(ExternalPlayer.VLC) }
    var showSettings by remember { mutableStateOf(false) }

    var urlInput by remember(apiClient.baseUrl) { mutableStateOf(apiClient.baseUrl) }
    var tokenInput by remember(apiClient.pairingToken) { mutableStateOf(apiClient.pairingToken) }

    fun reload() {
        scope.launch {
            try {
                if (apiClient.pairingToken.isBlank()) {
                    statusMsg = "لطفاً توکن جفت‌سازی را از داشبورد کامپیوتر (http://127.0.0.1:8096) در تنظیمات اتصال وارد کنید"
                    showSettings = true
                    return@launch
                }
                val list = apiClient.fetchMovies()
                movies = list
                if (focused == null && list.isNotEmpty()) focused = list.first()
                statusMsg = if (list.isEmpty()) "کتالوگ خالی است — از پنل کامپیوتر اسکن کنید" else ""
            } catch (e: Exception) {
                val msg = e.message ?: ""
                statusMsg = when {
                    msg.contains("HTTP 401") -> {
                        showSettings = true
                        "توکن جفت‌سازی نامعتبر است — از داشبورد کامپیوتر کپی و در تنظیمات وارد کنید"
                    }
                    msg.contains("HTTP 403") -> "دسترسی فقط از شبکه خانگی مجاز است (HTTP 403)"
                    else -> "خطا در اتصال به سرور (${apiClient.baseUrl}): $msg"
                }
            }
        }
    }

    LaunchedEffect(apiClient.baseUrl, apiClient.pairingToken) { reload() }

    Box(modifier = Modifier.fillMaxSize().background(CineLanColors.Obsidian)) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 22.dp)) {
            // Floating Glass Pill Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("CineLAN TV", color = CineLanColors.Crystal, fontSize = 20.sp, fontWeight = FontWeight.Black)
                    OutlinedButton(
                        onClick = { showSettings = true },
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text("تنظیمات اتصال", color = CineLanColors.Gold, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { reload() },
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text("تلاش مجدد", color = CineLanColors.Crystal, fontSize = 12.sp)
                    }
                }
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
                                val videoUrl = apiClient.signedMediaUrl("/stream/${m.id}")
                                val faSub = m.subtitles.firstOrNull { it.language == "fa" } ?: m.subtitles.firstOrNull()
                                val subUrl = faSub?.let { apiClient.signedMediaUrl("/subtitle/${it.id}") }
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

            if (statusMsg.isNotBlank() && focused != null) {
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
                            model = apiClient.signedMediaUrl("/poster/${m.id}"),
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

        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                containerColor = Color(0xFF14171F),
                titleContentColor = CineLanColors.Crystal,
                textContentColor = CineLanColors.Muted,
                title = { Text("تنظیمات اتصال به کامپیوتر") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "آدرس سرور و توکن جفت‌سازی را از داشبورد کامپیوتر (http://127.0.0.1:8096) وارد کنید:",
                            fontSize = 12.sp
                        )
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            label = { Text("آدرس سرور") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = tokenInput,
                            onValueChange = { tokenInput = it },
                            label = { Text("توکن جفت‌سازی (Pairing Token)") },
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            onSaveConnection(urlInput, tokenInput)
                            showSettings = false
                        }
                    ) { Text("ذخیره و اتصال") }
                },
                dismissButton = {
                    TextButton(onClick = { showSettings = false }) { Text("بستن") }
                }
            )
        }
    }
}

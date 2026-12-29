package com.cinelan.tv.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cinelan.tv.R
import com.cinelan.tv.data.*
import com.cinelan.tv.player.ExternalPlayer
import com.cinelan.tv.player.ExternalPlayerLauncher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private enum class TvTab(val label: String) {
    MOVIES("فیلم‌ها"),
    SERIES("سریال‌ها"),
    LISTS("لیست‌های من"),
    USB("هارد USB"),
    SETTINGS("تنظیمات")
}

private val GOLD = Color(0xFFF4C15D)
private val DARK = Color(0xFF06070B)
private val SURFACE = Color(0xFF141822)

@Composable
private fun TvFocusablePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bg = when {
        focused -> GOLD
        selected -> Color.White
        else -> Color(0x22FFFFFF)
    }
    val fg = if (focused || selected) Color(0xFF06070B) else Color.White
    val borderColor = if (focused) Color.White else Color.Transparent
    Box(
        modifier = Modifier
            .scale(if (focused) 1.07f else 1f)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(if (focused) 3.dp else 0.dp, borderColor, RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TvCard(
    title: String,
    subtitle: String,
    posterUrl: String?,
    badge: String,
    badgeColor: Color,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .width(236.dp)
            .height(133.dp)
            .scale(if (focused) 1.07f else 1f)
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = if (focused) 3.5.dp else 1.dp,
                color = if (focused) GOLD else Color(0x28FFFFFF),
                shape = RoundedCornerShape(14.dp)
            )
            .background(SURFACE)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable { onClick() }
    ) {
        if (posterUrl != null) {
            AsyncImage(
                model = remember(posterUrl) {
                    ImageRequest.Builder(context).data(posterUrl).size(420, 236).crossfade(false).build()
                },
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(8.dp)
                .clip(RoundedCornerShape(50))
                .background(Color(0xD9050608))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) { Text(badge, color = badgeColor, fontSize = 10.sp, fontWeight = FontWeight.Bold) }

        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE050608))))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Column {
                Text(title, color = if (focused) GOLD else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, color = Color(0xFFCBD5E1), fontSize = 10.sp, maxLines = 1)
                }
            }
        }
    }
}

private fun extractOctets(url: String): List<String> {
    val host = url.removePrefix("http://").removePrefix("https://").substringBefore(":").substringBefore("/")
    val parts = host.split(".")
    return if (parts.size == 4) parts else listOf("192", "168", "1", "4")
}

@Composable
fun CineLanTvApp(
    apiClient: ApiClient,
    serverOnline: Boolean,
    savedUsbTreeUri: String?,
    initialMovieId: Int?,
    onSaveConnection: (String, String) -> Unit,
    onSaveUsbTreeUri: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pcMovies by remember { mutableStateOf<List<MovieItem>>(emptyList()) }
    var usbMovies by remember { mutableStateOf<List<MovieItem>>(emptyList()) }
    var activeTab by remember { mutableStateOf(TvTab.MOVIES) }
    var selectedMovie by remember { mutableStateOf<MovieItem?>(null) }
    var selectedSeriesName by remember { mutableStateOf<String?>(null) }
    var selectedSeason by remember { mutableStateOf(1) }
    var selectedPlayer by remember { mutableStateOf(ExternalPlayer.VLC) }
    var statusMsg by remember { mutableStateOf("") }
    var showEdit by remember { mutableStateOf(false) }

    // Pairing state
    val initOct = remember(apiClient.baseUrl) { extractOctets(apiClient.baseUrl) }
    var o1 by remember(apiClient.baseUrl) { mutableStateOf(initOct[0]) }
    var o2 by remember(apiClient.baseUrl) { mutableStateOf(initOct[1]) }
    var o3 by remember(apiClient.baseUrl) { mutableStateOf(initOct[2]) }
    var o4 by remember(apiClient.baseUrl) { mutableStateOf(initOct[3]) }
    var pairSession by remember { mutableStateOf<PairSession?>(null) }
    var pairError by remember { mutableStateOf("") }

    // Pre-computed poster URL map (eliminates per-frame URL allocations!)
    val posterUrls = remember(pcMovies, apiClient.baseUrl, apiClient.pairingToken) {
        pcMovies.associate { it.id to apiClient.signedMediaUrl("/poster/${it.id}") }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
        cursorColor = GOLD, focusedBorderColor = GOLD, unfocusedBorderColor = Color(0x66FFFFFF),
        focusedContainerColor = Color(0xFF0E121B), unfocusedContainerColor = Color(0xFF0A0D14),
        focusedLabelColor = GOLD, unfocusedLabelColor = Color(0xAAFFFFFF)
    )

    fun buildIpUrl() = "http://${o1.ifBlank{"192"}}.${o2.ifBlank{"168"}}.${o3.ifBlank{"1"}}.${o4.ifBlank{"4"}}:8096"

    fun scanUsb() {
        scope.launch {
            val direct = LocalUsbScanner.scanMediaStoreAndMounts(context)
            val tree = if (!savedUsbTreeUri.isNullOrBlank()) LocalUsbScanner.scanTree(context, Uri.parse(savedUsbTreeUri)) else emptyList()
            val merged = (direct + tree).distinctBy { it.filePath }
            usbMovies = merged
            if (apiClient.pairingToken.isNotBlank() && merged.isNotEmpty()) {
                try {
                    val synced = apiClient.syncTvUsbFiles(merged)
                    if (synced.isNotEmpty()) usbMovies = synced
                } catch (_: Exception) { }
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) scanUsb() }

    fun reloadPc() {
        scope.launch {
            try {
                if (apiClient.pairingToken.isBlank()) {
                    activeTab = TvTab.SETTINGS
                    statusMsg = "برای اتصال به کامپیوتر کد تایید ۶ رقمی ارسال کنید"
                    return@launch
                }
                val fetched = apiClient.fetchMovies()
                pcMovies = fetched.filter { it.sourceType != "tv_usb" }
                val serverUsb = fetched.filter { it.sourceType == "tv_usb" }
                if (serverUsb.isNotEmpty() && usbMovies.isEmpty()) usbMovies = serverUsb
                statusMsg = ""
                if (initialMovieId != null && selectedMovie == null) {
                    selectedMovie = pcMovies.firstOrNull { it.id == initialMovieId }
                }
                TvChannelHelper.syncHomeChannel(context, apiClient, pcMovies)
            } catch (e: Exception) {
                statusMsg = "عدم دسترسی به سرور (${apiClient.baseUrl})"
            }
        }
    }

    LaunchedEffect(apiClient.baseUrl, apiClient.pairingToken) { reloadPc() }
    LaunchedEffect(Unit) {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED) scanUsb()
        else try { permLauncher.launch(perm) } catch (_: Exception) {}
    }

    LaunchedEffect(pairSession) {
        val ps = pairSession ?: return@LaunchedEffect
        val url = buildIpUrl()
        val temp = ApiClient(url, "")
        while (true) {
            delay(2000)
            try {
                val (st, tok) = temp.checkPairingStatus(ps.requestId)
                if (st == "approved" && !tok.isNullOrBlank()) {
                    pairSession = null; onSaveConnection(url, tok); activeTab = TvTab.MOVIES; break
                } else if (st == "rejected" || st == "expired") {
                    pairSession = null; pairError = "درخواست رد یا منقضی شد"; break
                }
            } catch (_: Exception) {}
        }
    }

    // Hardware TV Remote BACK button handling
    BackHandler(enabled = selectedMovie != null || selectedSeriesName != null || showEdit) {
        when {
            showEdit -> showEdit = false
            selectedMovie != null -> selectedMovie = null
            selectedSeriesName != null -> selectedSeriesName = null
        }
    }

    val moviesOnly = remember(pcMovies) { pcMovies.filter { it.mediaType != "series" } }
    val seriesGroups = remember(pcMovies) {
        pcMovies.filter { it.mediaType == "series" }
            .groupBy { it.seriesName.ifBlank { it.title } }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(modifier = Modifier.fillMaxSize().background(DARK)) {
            // Static ultra-light gradient backdrop (60fps zero lag on all TV GPUs!)
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(listOf(Color(0x22F4C15D), Color.Transparent), radius = 900f)
                )
            )

            // ==================== DEDICATED FULL MOVIE / EPISODE DETAIL PAGE ====================
            val dm = selectedMovie
            if (dm != null) {
                var eTitle by remember(dm.id) { mutableStateOf(dm.title) }
                var eType by remember(dm.id) { mutableStateOf(dm.mediaType) }
                var eSeries by remember(dm.id) { mutableStateOf(dm.seriesName) }
                var eSeason by remember(dm.id) { mutableStateOf(dm.seasonNumber?.toString() ?: "1") }
                var eEpisode by remember(dm.id) { mutableStateOf(dm.episodeNumber?.toString() ?: "1") }

                Row(Modifier.fillMaxSize().padding(34.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    // Poster
                    Box(
                        Modifier.width(340.dp).height(192.dp).clip(RoundedCornerShape(18.dp))
                            .border(2.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp)).background(SURFACE)
                    ) {
                        val pu = posterUrls[dm.id]
                        if (pu != null && dm.sourceType != "tv_usb") {
                            AsyncImage(pu, dm.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }

                    // Details & Remote-Friendly Actions
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(dm.title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
                        Text(
                            listOfNotNull(
                                dm.sourceName,
                                if (dm.available) "آنلاین" else "آفلاین",
                                dm.year?.toString(),
                                dm.quality.ifBlank { null },
                                if (dm.hasPersianSub) "زیرنویس فارسی دارد" else "بدون زیرنویس فارسی"
                            ).joinToString("  •  "),
                            color = GOLD, fontSize = 13.sp
                        )
                        Text(dm.overview.ifBlank { "خلاصه داستانی ثبت نشده است." }, color = Color(0xFFD1D5DB), fontSize = 14.sp, lineHeight = 22.sp)

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvFocusablePill("▶ شروع پخش (${selectedPlayer.label.substringBefore(" ")})", selected = true) {
                                val vUrl = if (dm.sourceType == "tv_usb") dm.filePath else apiClient.signedMediaUrl("/stream/${dm.id}")
                                val sub = dm.subtitles.firstOrNull { it.language == "fa" } ?: dm.subtitles.firstOrNull()
                                val sUrl = if (dm.sourceType == "tv_usb") null else sub?.let { apiClient.signedMediaUrl("/subtitle/${it.id}") }
                                ExternalPlayerLauncher.play(context, vUrl, sUrl, dm.title, selectedPlayer)
                            }
                            TvFocusablePill("بازگشت", selected = false) { selectedMovie = null; showEdit = false }
                        }

                        if (dm.sourceType != "tv_usb") {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvFocusablePill(if (dm.favorite) "❤ علاقه‌مندی" else "♡ علاقه‌مندی", dm.favorite) {
                                    scope.launch { apiClient.patchMovie(dm.id, JSONObject().put("favorite", if (dm.favorite) 0 else 1)); reloadPc(); selectedMovie = dm.copy(favorite = !dm.favorite) }
                                }
                                TvFocusablePill("دیده‌شده", dm.watched) {
                                    scope.launch { apiClient.patchMovie(dm.id, JSONObject().put("watched", if (dm.watched) 0 else 1)); reloadPc(); selectedMovie = dm.copy(watched = !dm.watched) }
                                }
                                TvFocusablePill("زیرنویس فارسی", false) {
                                    scope.launch {
                                        val hits = apiClient.searchPersianSubtitles(dm.id)
                                        if (hits.isNotEmpty()) { apiClient.downloadPersianSubtitle(dm.id, hits.first().fileId); statusMsg = "زیرنویس فارسی دانلود شد"; reloadPc() }
                                    }
                                }
                                TvFocusablePill("ویرایش / سریال", showEdit) { showEdit = !showEdit }
                            }
                        }

                        if (showEdit) {
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SURFACE).padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("تغییر نوع به فیلم / سریال و شماره فصل و قسمت", color = GOLD, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TvFocusablePill("فیلم", eType != "series") { eType = "movie" }
                                    TvFocusablePill("سریال", eType == "series") { eType = "series" }
                                }
                                OutlinedTextField(eTitle, { eTitle = it }, label = { Text("عنوان") }, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                if (eType == "series") {
                                    OutlinedTextField(eSeries, { eSeries = it }, label = { Text("نام سریال") }, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(eSeason, { eSeason = it.filter { c -> c.isDigit() } }, label = { Text("فصل") }, colors = fieldColors, modifier = Modifier.weight(1f))
                                        OutlinedTextField(eEpisode, { eEpisode = it.filter { c -> c.isDigit() } }, label = { Text("قسمت") }, colors = fieldColors, modifier = Modifier.weight(1f))
                                    }
                                }
                                TvFocusablePill("ذخیره تغییرات", selected = true) {
                                    scope.launch {
                                        val obj = JSONObject().put("title", eTitle).put("media_type", eType).put("series_name", eSeries)
                                        eSeason.toIntOrNull()?.let { obj.put("season_number", it) }
                                        eEpisode.toIntOrNull()?.let { obj.put("episode_number", it) }
                                        apiClient.patchMovie(dm.id, obj)
                                        showEdit = false; selectedMovie = null; reloadPc()
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (selectedSeriesName != null) {
                // ==================== DEDICATED SERIES / SEASONS / EPISODES PAGE ====================
                val episodes = seriesGroups[selectedSeriesName].orEmpty()
                val seasons = episodes.map { it.seasonNumber ?: 1 }.distinct().sorted()
                val currentSeason = if (selectedSeason in seasons) selectedSeason else seasons.firstOrNull() ?: 1
                val seasonEps = episodes.filter { (it.seasonNumber ?: 1) == currentSeason }.sortedBy { it.episodeNumber ?: 0 }

                Column(Modifier.fillMaxSize().padding(30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(selectedSeriesName ?: "", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
                        TvFocusablePill("بازگشت به سریال‌ها", selected = false) { selectedSeriesName = null }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(seasons) { s ->
                            TvFocusablePill("فصل $s", selected = s == currentSeason) { selectedSeason = s }
                        }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(seasonEps, key = { it.id }) { ep ->
                            var epFocused by remember { mutableStateOf(false) }
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (epFocused) Color(0x33F4C15D) else SURFACE)
                                    .border(if (epFocused) 2.5.dp else 1.dp, if (epFocused) GOLD else Color(0x22FFFFFF), RoundedCornerShape(14.dp))
                                    .onFocusChanged { epFocused = it.isFocused }
                                    .focusable()
                                    .clickable { selectedMovie = ep }
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("قسمت ${ep.episodeNumber ?: 1} — ${ep.title}", color = if (epFocused) GOLD else Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Text(if (ep.hasPersianSub) "دارای زیرنویس فارسی" else "بدون زیرنویس فارسی", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                }
                                Text("جزئیات و پخش ←", color = GOLD, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                // ==================== MAIN SHELL WITH HIGH-CONTRAST D-PAD TABS ====================
                Column(Modifier.fillMaxSize().padding(horizontal = 30.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Image(painterResource(R.mipmap.ic_launcher), "My Movie", Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
                            Text("My Movie", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvTab.values().forEach { tab ->
                                TvFocusablePill(tab.label, selected = tab == activeTab) { activeTab = tab }
                            }
                        }
                        Box(Modifier.size(10.dp).clip(CircleShape).background(if (serverOnline) Color(0xFF34D399) else Color(0xFFF87171)))
                    }

                    if (statusMsg.isNotBlank()) {
                        Text(statusMsg, color = GOLD, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }

                    when (activeTab) {
                        TvTab.MOVIES -> {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(230.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(moviesOnly, key = { it.id }) { m ->
                                    TvCard(
                                        title = m.title,
                                        subtitle = listOfNotNull(m.year?.toString(), m.quality.ifBlank { null }).joinToString(" • "),
                                        posterUrl = posterUrls[m.id],
                                        badge = if (m.available) m.sourceName else "آفلاین",
                                        badgeColor = if (m.available) Color(0xFF34D399) else Color(0xFFF87171),
                                        onClick = { selectedMovie = m }
                                    )
                                }
                            }
                        }
                        TvTab.SERIES -> {
                            val entries = seriesGroups.entries.toList()
                            if (entries.isEmpty()) {
                                Text("هنوز سریالی شناسایی نشده است. نام فایل‌هایی مثل S01E01 خودکار تشخیص داده می‌شوند یا از صفحه جزئیات هر ویدیو، نوع آن را روی «سریال» بگذارید.", color = Color(0xFFCBD5E1), fontSize = 14.sp)
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Adaptive(230.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(entries, key = { it.key }) { (name, eps) ->
                                        val seasonCount = eps.map { it.seasonNumber ?: 1 }.distinct().size
                                        TvCard(
                                            title = name,
                                            subtitle = "$seasonCount فصل • ${eps.size} قسمت",
                                            posterUrl = eps.firstOrNull()?.let { posterUrls[it.id] },
                                            badge = "سریال",
                                            badgeColor = Color(0xFF7DD3FC),
                                            onClick = { selectedSeriesName = name; selectedSeason = eps.firstOrNull()?.seasonNumber ?: 1 }
                                        )
                                    }
                                }
                            }
                        }
                        TvTab.LISTS -> {
                            val favs = pcMovies.filter { it.favorite || it.watchLater }
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(230.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(favs, key = { it.id }) { m ->
                                    TvCard(m.title, if (m.favorite) "مورد علاقه" else "برای بعد", posterUrls[m.id], m.sourceName, GOLD) { selectedMovie = m }
                                }
                            }
                        }
                        TvTab.USB -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvFocusablePill("اسکن مجدد هارد USB", selected = true) { scanUsb() }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(230.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(usbMovies, key = { it.id }) { m ->
                                    TvCard(m.title, m.quality, null, "USB TV", Color(0xFF34D399)) { selectedMovie = m }
                                }
                            }
                        }
                        TvTab.SETTINGS -> {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Text("انتخاب پلیر پیش‌فرض", color = GOLD, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    ExternalPlayer.values().forEach { p ->
                                        TvFocusablePill(p.label.substringBefore(" "), selected = p == selectedPlayer) { selectedPlayer = p }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Text("اتصال با کد تایید ۶ رقمی به کامپیوتر", color = GOLD, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                if (pairSession != null) {
                                    val code = pairSession!!.code
                                    Text("${code.take(3)}  ${code.takeLast(3)}", color = GOLD, fontSize = 40.sp, fontWeight = FontWeight.Black, letterSpacing = 8.sp)
                                    Text("این کد را در داشبورد کامپیوتر تایید کنید", color = Color(0xFF34D399), fontSize = 13.sp)
                                } else {
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Row(Modifier.width(420.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            OutlinedTextField(o1, { o1 = it.filter { c -> c.isDigit() }.take(3) }, singleLine = true, colors = fieldColors, textStyle = TextStyle(color = Color.White, textAlign = TextAlign.Center, fontSize = 18.sp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                                            Text(".", color = Color.White, fontSize = 20.sp)
                                            OutlinedTextField(o2, { o2 = it.filter { c -> c.isDigit() }.take(3) }, singleLine = true, colors = fieldColors, textStyle = TextStyle(color = Color.White, textAlign = TextAlign.Center, fontSize = 18.sp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                                            Text(".", color = Color.White, fontSize = 20.sp)
                                            OutlinedTextField(o3, { o3 = it.filter { c -> c.isDigit() }.take(3) }, singleLine = true, colors = fieldColors, textStyle = TextStyle(color = Color.White, textAlign = TextAlign.Center, fontSize = 18.sp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                                            Text(".", color = Color.White, fontSize = 20.sp)
                                            OutlinedTextField(o4, { o4 = it.filter { c -> c.isDigit() }.take(3) }, singleLine = true, colors = fieldColors, textStyle = TextStyle(color = Color.White, textAlign = TextAlign.Center, fontSize = 18.sp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                                        }
                                    }
                                    if (pairError.isNotBlank()) Text(pairError, color = Color(0xFFF87171), fontSize = 12.sp)
                                    TvFocusablePill("ارسال کد تایید به کامپیوتر", selected = true) {
                                        pairError = ""
                                        scope.launch {
                                            try { pairSession = ApiClient(buildIpUrl(), "").requestPairing("Android TV") }
                                            catch (_: Exception) { pairError = "عدم دسترسی به ${buildIpUrl()}" }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

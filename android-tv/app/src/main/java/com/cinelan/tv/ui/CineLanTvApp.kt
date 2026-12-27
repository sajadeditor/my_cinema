package com.cinelan.tv.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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
    HOME("خانه"),
    BROWSE("دسته‌بندی"),
    LISTS("لیست‌های من"),
    SOURCES("منابع و هارد"),
    SETTINGS("تنظیمات")
}

private enum class ListSubTab(val label: String) {
    FAV("مورد علاقه"),
    LATER("برای روزهای بعد"),
    WATCHED("دیده‌شده‌ها"),
    CUSTOM("کالکشن‌های دلخواه")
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
    var sources by remember { mutableStateOf<List<SourceItem>>(emptyList()) }
    var collections by remember { mutableStateOf<List<CollectionItem>>(emptyList()) }

    var activeTab by remember { mutableStateOf(TvTab.HOME) }
    var listSubTab by remember { mutableStateOf(ListSubTab.FAV) }
    var selectedGenre by remember { mutableStateOf("همه") }
    var srcFilter by remember { mutableStateOf("all") }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCollectionId by remember { mutableStateOf<Int?>(null) }
    var newCollectionName by remember { mutableStateOf("") }

    var focused by remember { mutableStateOf<MovieItem?>(null) }
    var detailMovie by remember { mutableStateOf<MovieItem?>(null) }
    var showEditPanel by remember { mutableStateOf(false) }
    var selectedPlayer by remember { mutableStateOf(ExternalPlayer.VLC) }
    var statusMsg by remember { mutableStateOf("") }
    var showPairing by remember { mutableStateOf(false) }

    // 4-octet segmented IP editor
    val initOctets = remember(apiClient.baseUrl) { extractOctets(apiClient.baseUrl) }
    var o1 by remember(apiClient.baseUrl) { mutableStateOf(initOctets[0]) }
    var o2 by remember(apiClient.baseUrl) { mutableStateOf(initOctets[1]) }
    var o3 by remember(apiClient.baseUrl) { mutableStateOf(initOctets[2]) }
    var o4 by remember(apiClient.baseUrl) { mutableStateOf(initOctets[3]) }
    var pairSession by remember { mutableStateOf<PairSession?>(null) }
    var pairError by remember { mutableStateOf("") }
    var manualToken by remember(apiClient.pairingToken) { mutableStateOf(apiClient.pairingToken) }
    var showManualToken by remember { mutableStateOf(false) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        cursorColor = Color(0xFFF4C15D),
        focusedBorderColor = Color(0xFFF4C15D),
        unfocusedBorderColor = Color(0x55FFFFFF),
        focusedContainerColor = Color(0xFF0E121B),
        unfocusedContainerColor = Color(0xFF090C13),
        focusedLabelColor = Color(0xFFF4C15D),
        unfocusedLabelColor = Color(0xAAFFFFFF)
    )

    val allMovies = remember(pcMovies, usbMovies) { pcMovies + usbMovies }

    fun buildIpUrl(): String {
        val a = o1.trim().filter { it.isDigit() }.ifBlank { "192" }
        val b = o2.trim().filter { it.isDigit() }.ifBlank { "168" }
        val c = o3.trim().filter { it.isDigit() }.ifBlank { "1" }
        val d = o4.trim().filter { it.isDigit() }.ifBlank { "4" }
        return "http://$a.$b.$c.$d:8096"
    }

    fun scanLocalUsbAuto() {
        scope.launch {
            statusMsg = "در حال اسکن حافظه و هارد اکسترنال تلویزیون..."
            val directList = LocalUsbScanner.scanMediaStoreAndMounts(context)
            val treeList = if (!savedUsbTreeUri.isNullOrBlank()) {
                LocalUsbScanner.scanTree(context, Uri.parse(savedUsbTreeUri))
            } else emptyList()
            usbMovies = (directList + treeList).distinctBy { it.filePath }
            statusMsg = if (usbMovies.isEmpty()) "ویدیویی روی هارد متصل به تلویزیون پیدا نشد" else "${usbMovies.size} ویدیو از هارد تلویزیون پیدا شد"
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scanLocalUsbAuto() else statusMsg = "برای خواندن هارد اکسترنال مجوز لازم است"
    }

    val usbPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            onSaveUsbTreeUri(uri.toString())
            scanLocalUsbAuto()
        }
    }

    fun openUsbSafe() {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED) scanLocalUsbAuto()
        else try { permLauncher.launch(perm) } catch (_: Exception) { scanLocalUsbAuto() }
    }

    fun reloadPc() {
        scope.launch {
            try {
                if (apiClient.pairingToken.isBlank()) {
                    statusMsg = "برای اتصال به کامپیوتر وارد تب تنظیمات شوید و کد تایید ۶ رقمی ارسال کنید"
                    return@launch
                }
                pcMovies = apiClient.fetchMovies()
                sources = apiClient.fetchSources()
                collections = apiClient.fetchCollections()
                if (initialMovieId != null && focused == null) {
                    focused = pcMovies.firstOrNull { it.id == initialMovieId } ?: pcMovies.firstOrNull()
                } else if (focused == null && pcMovies.isNotEmpty()) {
                    focused = pcMovies.first()
                }
                statusMsg = ""
                TvChannelHelper.syncHomeChannel(context, apiClient, pcMovies)
            } catch (e: Exception) {
                val msg = e.message ?: ""
                statusMsg = when {
                    msg.contains("HTTP 401") -> {
                        showPairing = true
                        "نیاز به تایید دستگاه با کد ۶ رقمی"
                    }
                    msg.contains("HTTP 403") -> "دسترسی فقط از شبکه خانگی مجاز است"
                    else -> "سرور کامپیوتر در دسترس نیست (${apiClient.baseUrl})"
                }
            }
        }
    }

    LaunchedEffect(apiClient.baseUrl, apiClient.pairingToken) { reloadPc() }
    LaunchedEffect(Unit) { openUsbSafe() }

    LaunchedEffect(pairSession) {
        val ps = pairSession ?: return@LaunchedEffect
        val targetUrl = buildIpUrl()
        val tempClient = ApiClient(targetUrl, "")
        while (true) {
            delay(2000)
            try {
                val (st, tok) = tempClient.checkPairingStatus(ps.requestId)
                if (st == "approved" && !tok.isNullOrBlank()) {
                    pairSession = null
                    showPairing = false
                    pairError = ""
                    onSaveConnection(targetUrl, tok)
                    statusMsg = "جفت‌سازی انجام شد!"
                    break
                } else if (st == "rejected" || st == "expired") {
                    pairSession = null
                    pairError = if (st == "rejected") "درخواست رد شد" else "کد منقضی شد؛ دوباره امتحان کنید"
                    break
                }
            } catch (_: Exception) {}
        }
    }

    @Composable
    fun MovieTile(m: MovieItem, onClick: () -> Unit, widthDp: Int = 228) {
        val isSel = focused?.id == m.id && focused?.sourceType == m.sourceType
        Box(
            modifier = Modifier
                .width(widthDp.dp)
                .height((widthDp * 9 / 16).dp)
                .clip(RoundedCornerShape(16.dp))
                .border(if (isSel) 2.dp else 1.dp, if (isSel) Color.White else Color(0x1FFFFFFF), RoundedCornerShape(16.dp))
                .background(Color(0xFF0F1118))
                .alpha(if (m.available) 1f else 0.45f)
                .clickable { onClick() }
        ) {
            if (m.sourceType != "tv_usb") {
                val url = apiClient.signedMediaUrl("/poster/${m.id}")
                AsyncImage(
                    model = remember(url) { ImageRequest.Builder(context).data(url).size(456, 256).crossfade(false).build() },
                    contentDescription = m.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF1A2234), Color(0xFF0C1018)))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(m.quality, color = Color(0x99F4C15D), fontSize = 20.sp, fontWeight = FontWeight.Black)
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xCC050608))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = if (m.sourceType == "tv_usb") "USB TV" else m.sourceName,
                    color = if (m.available) Color(0xFF34D399) else Color(0xFFF87171),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6050608))))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Column {
                    Text(m.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (m.progress in 1..99) {
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                            Box(Modifier.fillMaxWidth(m.progress / 100f).height(3.dp).background(Color(0xFFF4C15D)))
                        }
                    }
                }
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(modifier = Modifier.fillMaxSize().background(Color(0xFF050608))) {
            // Dynamic Ambient Backdrop
            val bgPoster = focused?.let { if (it.sourceType == "tv_usb") null else apiClient.signedMediaUrl("/poster/${it.id}") }
            if (bgPoster != null) {
                AsyncImage(
                    model = remember(bgPoster) { ImageRequest.Builder(context).data(bgPoster).size(320, 180).crossfade(true).build() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().alpha(0.30f)
                )
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color(0xBB050608), Color(0x99050608), Color(0xFA050608)))
                )
            )

            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 18.dp)) {
                // Floating Liquid-Glass Top Navigation (tvOS style)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Image(
                            painter = painterResource(id = R.mipmap.ic_launcher),
                            contentDescription = "My Movie",
                            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
                        )
                        Text("My Movie", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black)
                        Text("HOME", color = Color(0x66FFFFFF), fontSize = 10.sp)
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x14FFFFFF))
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(50))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        TvTab.values().forEach { tab ->
                            val sel = tab == activeTab
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) Color.White else Color.Transparent)
                                    .clickable { activeTab = tab }
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = tab.label,
                                    color = if (sel) Color(0xFF090B10) else Color(0xFFD1D5DB),
                                    fontSize = 12.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x14FFFFFF))
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (serverOnline) Color(0xFF34D399) else Color(0xFFF87171)))
                        Text(selectedPlayer.label.substringBefore(" "), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(Modifier.height(16.dp))

                when (activeTab) {
                    // ==================== TAB 1: HOME ====================
                    TvTab.HOME -> {
                        val scroll = rememberScrollState()
                        Column(Modifier.fillMaxSize().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            focused?.let { m ->
                                Column(Modifier.fillMaxWidth(0.75f)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            Modifier.clip(RoundedCornerShape(50))
                                                .background(if (m.available) Color(0x2834D399) else Color(0x28F87171))
                                                .padding(horizontal = 10.dp, vertical = 3.dp)
                                        ) {
                                            Text("${m.sourceName} • ${if (m.available) "آنلاین" else "آفلاین"}", color = if (m.available) Color(0xFF34D399) else Color(0xFFF87171), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text(
                                            listOfNotNull(m.year?.toString(), m.quality.ifBlank { null }, if (m.rating.isNotBlank()) "★ ${m.rating}" else null).joinToString("  •  "),
                                            color = Color(0xFFF4C15D), fontSize = 12.sp
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(m.title, color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (m.overview.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(m.overview, color = Color(0xCCCBD5E1), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                    Spacer(Modifier.height(14.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Button(
                                            onClick = {
                                                val vUrl = if (m.sourceType == "tv_usb") m.filePath else apiClient.signedMediaUrl("/stream/${m.id}")
                                                val sub = m.subtitles.firstOrNull { it.language == "fa" } ?: m.subtitles.firstOrNull()
                                                val sUrl = if (m.sourceType == "tv_usb") null else sub?.let { apiClient.signedMediaUrl("/subtitle/${it.id}") }
                                                ExternalPlayerLauncher.play(context, vUrl, sUrl, m.title, selectedPlayer)
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF07090D)),
                                            shape = RoundedCornerShape(50)
                                        ) { Text("▶ پخش با ${selectedPlayer.label.substringBefore(" ")}", fontWeight = FontWeight.Bold) }

                                        OutlinedButton(
                                            onClick = { detailMovie = m; showEditPanel = false },
                                            shape = RoundedCornerShape(50)
                                        ) { Text("جزئیات و زیرنویس", color = Color.White) }

                                        if (m.sourceType != "tv_usb") {
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        apiClient.patchMovie(m.id, JSONObject().put("favorite", if (m.favorite) 0 else 1))
                                                        reloadPc()
                                                    }
                                                },
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(0.dp),
                                                modifier = Modifier.size(40.dp)
                                            ) { Text(if (m.favorite) "❤" else "♡", color = if (m.favorite) Color(0xFFF87171) else Color.White) }

                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        apiClient.patchMovie(m.id, JSONObject().put("watch_later", if (m.watchLater) 0 else 1))
                                                        reloadPc()
                                                    }
                                                },
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(0.dp),
                                                modifier = Modifier.size(40.dp)
                                            ) { Text("🔖", color = if (m.watchLater) Color(0xFFF4C15D) else Color.White) }
                                        }
                                    }
                                }
                            } ?: Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(statusMsg.ifBlank { "کتالوگ خالی است — به کامپیوتر متصل شوید یا هارد USB را اسکن کنید" }, color = Color(0xFFCBD5E1), fontSize = 14.sp)
                                Button(onClick = { showPairing = true }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF4C15D), contentColor = Color(0xFF090B10)), shape = RoundedCornerShape(50)) {
                                    Text("اتصال به کامپیوتر", fontWeight = FontWeight.Bold)
                                }
                            }

                            val continueList = allMovies.filter { it.progress in 1..99 }
                            if (continueList.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("ادامه تماشا", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        items(continueList, key = { "c_${it.sourceType}_${it.id}" }) { m ->
                                            MovieTile(m, onClick = { focused = m })
                                        }
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("کتابخانه یکپارچه (کامپیوتر و هارد اکسترنال)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    items(allMovies, key = { "a_${it.sourceType}_${it.id}" }) { m ->
                                        MovieTile(m, onClick = { focused = m })
                                    }
                                }
                            }
                        }
                    }

                    // ==================== TAB 2: BROWSE & GENRES ====================
                    TvTab.BROWSE -> {
                        val genres = remember(allMovies) {
                            listOf("همه") + allMovies.flatMap { it.genres.split(",", "،") }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                        }
                        val filtered = allMovies.filter { m ->
                            val gOk = selectedGenre == "همه" || m.genres.contains(selectedGenre, ignoreCase = true)
                            val qOk = searchQuery.isBlank() || m.title.contains(searchQuery, true) || m.originalTitle.contains(searchQuery, true)
                            val sOk = when (srcFilter) {
                                "pc" -> m.sourceType == "pc"
                                "hdd" -> m.sourceType == "hdd"
                                "tv_usb" -> m.sourceType == "tv_usb"
                                "sub" -> m.hasPersianSub
                                "unwatched" -> !m.watched
                                else -> true
                            }
                            gOk && qOk && sOk
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("مرور و دسته‌بندی", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    label = { Text("جستجوی فیلم...") },
                                    singleLine = true,
                                    colors = fieldColors,
                                    modifier = Modifier.width(260.dp)
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(genres) { g ->
                                    val sel = g == selectedGenre
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50))
                                            .background(if (sel) Color(0xFFF4C15D) else Color(0x18FFFFFF))
                                            .clickable { selectedGenre = g }
                                            .padding(horizontal = 12.dp, vertical = 5.dp)
                                    ) { Text(g, color = if (sel) Color(0xFF0A0C10) else Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("all" to "همه منابع", "pc" to "کامپیوتر", "hdd" to "هارد PC", "tv_usb" to "هارد USB TV", "sub" to "زیرنویس فارسی", "unwatched" to "دیده‌نشده").forEach { (k, lbl) ->
                                    val sel = srcFilter == k
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50))
                                            .background(if (sel) Color.White else Color(0x14FFFFFF))
                                            .clickable { srcFilter = k }
                                            .padding(horizontal = 12.dp, vertical = 5.dp)
                                    ) { Text(lbl, color = if (sel) Color(0xFF0A0C10) else Color(0xFFD1D5DB), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
                                }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(210.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(filtered, key = { "b_${it.sourceType}_${it.id}" }) { m ->
                                    MovieTile(m, onClick = { detailMovie = m; showEditPanel = false }, widthDp = 210)
                                }
                            }
                        }
                    }

                    // ==================== TAB 3: PERSONAL LISTS & COLLECTIONS ====================
                    TvTab.LISTS -> {
                        val listMovies = when (listSubTab) {
                            ListSubTab.FAV -> allMovies.filter { it.favorite }
                            ListSubTab.LATER -> allMovies.filter { it.watchLater }
                            ListSubTab.WATCHED -> allMovies.filter { it.watched }
                            ListSubTab.CUSTOM -> if (selectedCollectionId == null) emptyList() else allMovies.filter { it.collectionIds.contains(selectedCollectionId) }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
                            Text("لیست‌های من", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ListSubTab.values().forEach { t ->
                                    val sel = t == listSubTab
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50))
                                            .background(if (sel) Color.White else Color(0x18FFFFFF))
                                            .clickable { listSubTab = t }
                                            .padding(horizontal = 14.dp, vertical = 6.dp)
                                    ) { Text(t.label, color = if (sel) Color(0xFF0A0C10) else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                            if (listSubTab == ListSubTab.CUSTOM) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(collections, key = { it.id }) { c ->
                                            val sel = selectedCollectionId == c.id
                                            Box(
                                                Modifier.clip(RoundedCornerShape(50))
                                                    .background(if (sel) Color(0xFFF4C15D) else Color(0x18FFFFFF))
                                                    .clickable { selectedCollectionId = c.id }
                                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                                            ) { Text("${c.name} (${c.movieCount})", color = if (sel) Color(0xFF0A0C10) else Color.White, fontSize = 12.sp) }
                                        }
                                    }
                                    OutlinedTextField(
                                        value = newCollectionName,
                                        onValueChange = { newCollectionName = it },
                                        label = { Text("کالکشن جدید") },
                                        singleLine = true,
                                        colors = fieldColors,
                                        modifier = Modifier.width(180.dp)
                                    )
                                    Button(
                                        onClick = {
                                            if (newCollectionName.isNotBlank()) {
                                                scope.launch {
                                                    apiClient.createCollection(newCollectionName.trim())
                                                    newCollectionName = ""
                                                    reloadPc()
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0A0C10)),
                                        shape = RoundedCornerShape(50)
                                    ) { Text("ساخت") }
                                }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(210.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(listMovies, key = { "l_${it.sourceType}_${it.id}" }) { m ->
                                    MovieTile(m, onClick = { detailMovie = m; showEditPanel = false }, widthDp = 210)
                                }
                            }
                        }
                    }

                    // ==================== TAB 4: SOURCES & EXTERNAL HDD ====================
                    TvTab.SOURCES -> {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column {
                                    Text("منابع ذخیره‌سازی", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                                    Text("نمای یکپارچه کامپیوتر، هارد اکسترنال PC و هارد USB متصل به تلویزیون", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { openUsbSafe() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF4C15D), contentColor = Color(0xFF0A0C10)), shape = RoundedCornerShape(50)) {
                                        Text("اسکن هارد USB تلویزیون", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(onClick = {
                                        try { usbPicker.launch(null) } catch (_: Exception) { openUsbSafe() }
                                    }, shape = RoundedCornerShape(50)) { Text("انتخاب دستی پوشه", color = Color.White) }
                                }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                item {
                                    Box(Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0x14FFFFFF)).border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp)).padding(18.dp)) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("هارد اکسترنال متصل به تلویزیون", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            Text("${usbMovies.size} ویدیو شناسایی شده", color = Color(0xFFF4C15D), fontSize = 12.sp)
                                        }
                                    }
                                }
                                items(sources, key = { it.id }) { s ->
                                    Box(Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0x14FFFFFF)).border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp)).padding(18.dp)) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(s.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            Text(if (s.sourceType == "hdd") "هارد اکسترنال کامپیوتر" else "پوشه کامپیوتر", color = Color(0xFF34D399), fontSize = 11.sp)
                                            Text(s.path, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ==================== TAB 5: SETTINGS & PLAYERS ====================
                    TvTab.SETTINGS -> {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("تنظیمات پخش و اتصال", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Color(0x14FFFFFF)).border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("پلیر پیش‌فرض برای پخش مستقیم", color = Color(0xFFF4C15D), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    ExternalPlayer.values().forEach { p ->
                                        val sel = p == selectedPlayer
                                        Box(
                                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                                .background(if (sel) Color.White else Color(0x14FFFFFF))
                                                .clickable { selectedPlayer = p }
                                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                        ) { Text(p.label, color = if (sel) Color(0xFF0A0C10) else Color.White, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium) }
                                    }
                                }
                                Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Color(0x14FFFFFF)).border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("اتصال به سرور کامپیوتر", color = Color(0xFF34D399), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("آدرس فعلی: ${apiClient.baseUrl}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                                    Text("سقف کش روی تلویزیون: ۲۰ MB (ذخیره اصلی روی کامپیوتر)", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                    Button(onClick = { showPairing = true }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF4C15D), contentColor = Color(0xFF0A0C10)), shape = RoundedCornerShape(50)) {
                                        Text("تغییر IP یا جفت‌سازی با کد ۶ رقمی", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(onClick = {
                                        try { context.cacheDir.resolve("mymovie_img").deleteRecursively(); statusMsg = "کش موقت پاکسازی شد" } catch (_: Exception) {}
                                    }, shape = RoundedCornerShape(50)) { Text("پاکسازی کش موقت", color = Color.White) }
                                }
                            }
                        }
                    }
                }
            }

            // ==================== CINEMATIC DETAIL & EDIT MODAL ====================
            detailMovie?.let { dm ->
                var eTitle by remember(dm.id) { mutableStateOf(dm.title) }
                var eEn by remember(dm.id) { mutableStateOf(dm.originalTitle) }
                var eYear by remember(dm.id) { mutableStateOf(dm.year?.toString() ?: "") }
                var eRating by remember(dm.id) { mutableStateOf(dm.rating) }
                var eOverview by remember(dm.id) { mutableStateOf(dm.overview) }

                AlertDialog(
                    onDismissRequest = { detailMovie = null },
                    containerColor = Color(0xFF0C0E14),
                    titleContentColor = Color.White,
                    textContentColor = Color(0xFFE2E8F0),
                    title = { Text(dm.title, fontWeight = FontWeight.Black) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${dm.sourceName} • ${if (dm.available) "آنلاین" else "آفلاین"} • ${dm.quality}", color = Color(0xFFF4C15D), fontSize = 11.sp)
                            Text(dm.overview.ifBlank { "خلاصه داستانی ثبت نشده است." }, fontSize = 12.sp, color = Color(0xFFCBD5E1))
                            if (dm.sourceType != "tv_usb") {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = { scope.launch { apiClient.patchMovie(dm.id, JSONObject().put("favorite", if (dm.favorite) 0 else 1)); reloadPc() } }) { Text(if (dm.favorite) "❤ علاقه‌مندی" else "♡ علاقه‌مندی", fontSize = 11.sp, color = Color.White) }
                                    OutlinedButton(onClick = { scope.launch { apiClient.patchMovie(dm.id, JSONObject().put("watch_later", if (dm.watchLater) 0 else 1)); reloadPc() } }) { Text("بعدی", fontSize = 11.sp, color = if (dm.watchLater) Color(0xFFF4C15D) else Color.White) }
                                    OutlinedButton(onClick = { scope.launch { apiClient.patchMovie(dm.id, JSONObject().put("watched", if (dm.watched) 0 else 1)); reloadPc() } }) { Text("دیده‌شده", fontSize = 11.sp, color = if (dm.watched) Color(0xFF34D399) else Color.White) }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { showEditPanel = !showEditPanel }) { Text("ویرایش دستی / کالکشن", color = Color(0xFFF4C15D), fontSize = 12.sp) }
                                    TextButton(onClick = { scope.launch { apiClient.fetchTmdbMetadata(dm.id); reloadPc(); detailMovie = null } }) { Text("✨ دریافت آنلاین TMDb", color = Color(0xFF7DD3FC), fontSize = 12.sp) }
                                    TextButton(onClick = {
                                        scope.launch {
                                            val hits = apiClient.searchPersianSubtitles(dm.id)
                                            if (hits.isNotEmpty()) { apiClient.downloadPersianSubtitle(dm.id, hits.first().fileId); statusMsg = "زیرنویس فارسی دانلود شد"; reloadPc() }
                                        }
                                    }) { Text("دانلود زیرنویس فارسی", color = Color(0xFF34D399), fontSize = 12.sp) }
                                }
                                if (showEditPanel) {
                                    OutlinedTextField(eTitle, { eTitle = it }, label = { Text("عنوان فارسی") }, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(eEn, { eEn = it }, label = { Text("عنوان انگلیسی") }, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(eYear, { eYear = it }, label = { Text("سال") }, colors = fieldColors, modifier = Modifier.weight(1f))
                                        OutlinedTextField(eRating, { eRating = it }, label = { Text("امتیاز") }, colors = fieldColors, modifier = Modifier.weight(1f))
                                    }
                                    OutlinedTextField(eOverview, { eOverview = it }, label = { Text("خلاصه داستان") }, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                    if (collections.isNotEmpty()) {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            items(collections, key = { it.id }) { c ->
                                                val inCol = dm.collectionIds.contains(c.id)
                                                Box(
                                                    Modifier.clip(RoundedCornerShape(50))
                                                        .background(if (inCol) Color(0xFFF4C15D) else Color(0x22FFFFFF))
                                                        .clickable { scope.launch { apiClient.toggleMovieCollection(dm.id, c.id, !inCol); reloadPc() } }
                                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                                ) { Text(c.name, color = if (inCol) Color(0xFF0A0C10) else Color.White, fontSize = 11.sp) }
                                            }
                                        }
                                    }
                                    Button(onClick = {
                                        scope.launch {
                                            val obj = JSONObject().put("title", eTitle).put("original_title", eEn).put("rating", eRating).put("overview", eOverview)
                                            eYear.toIntOrNull()?.let { obj.put("year", it) }
                                            apiClient.patchMovie(dm.id, obj)
                                            reloadPc()
                                            detailMovie = null
                                        }
                                    }, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0A0C10))) { Text("ذخیره تغییرات") }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        Button(onClick = {
                            val vUrl = if (dm.sourceType == "tv_usb") dm.filePath else apiClient.signedMediaUrl("/stream/${dm.id}")
                            val sub = dm.subtitles.firstOrNull { it.language == "fa" } ?: dm.subtitles.firstOrNull()
                            val sUrl = if (dm.sourceType == "tv_usb") null else sub?.let { apiClient.signedMediaUrl("/subtitle/${it.id}") }
                            ExternalPlayerLauncher.play(context, vUrl, sUrl, dm.title, selectedPlayer)
                        }, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0A0C10))) { Text("▶ شروع پخش") }
                    },
                    dismissButton = { TextButton(onClick = { detailMovie = null }) { Text("بستن", color = Color(0xFFCBD5E1)) } }
                )
            }

            // ==================== 6-DIGIT PAIRING & SEGMENTED IP DIALOG ====================
            if (showPairing) {
                AlertDialog(
                    onDismissRequest = { showPairing = false },
                    containerColor = Color(0xFF131722),
                    titleContentColor = Color.White,
                    textContentColor = Color(0xFFE2E8F0),
                    title = { Text(if (pairSession != null) "تایید کد ۶ رقمی روی کامپیوتر" else "اتصال آسان به کامپیوتر", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (pairSession != null) {
                                val code = pairSession!!.code
                                Text("اگر این کد با کد نمایش‌داده‌شده در داشبورد کامپیوتر یکسان است روی «تایید و ارسال توکن» بزنید:", fontSize = 12.sp)
                                Box(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x22F4C15D)).border(1.5.dp, Color(0xFFF4C15D), RoundedCornerShape(14.dp)).padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Text("${code.take(3)}  ${code.takeLast(3)}", color = Color(0xFFF4C15D), fontSize = 36.sp, fontWeight = FontWeight.Black, letterSpacing = 6.sp)
                                    }
                                }
                            } else {
                                Text(if (serverOnline) "آی‌پی کامپیوتر هوشمند پیدا شد — فقط دکمه ارسال کد تایید را بزنید:" else "فقط اعداد آی‌پی کامپیوتر را وارد کنید:", fontSize = 12.sp, color = if (serverOnline) Color(0xFF34D399) else Color(0xFFCBD5E1))
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        @Composable
                                        fun Octet(v: String, onCh: (String) -> Unit) {
                                            OutlinedTextField(
                                                value = v,
                                                onValueChange = { s -> onCh(s.filter { it.isDigit() }.take(3)) },
                                                singleLine = true, colors = fieldColors,
                                                textStyle = TextStyle(color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        Octet(o1) { o1 = it }; Text(".", color = Color.White, fontSize = 20.sp)
                                        Octet(o2) { o2 = it }; Text(".", color = Color.White, fontSize = 20.sp)
                                        Octet(o3) { o3 = it }; Text(".", color = Color.White, fontSize = 20.sp)
                                        Octet(o4) { o4 = it }
                                    }
                                }
                                if (pairError.isNotBlank()) Text(pairError, color = Color(0xFFF87171), fontSize = 12.sp)
                                TextButton(onClick = { showManualToken = !showManualToken }) { Text("ورود دستی توکن (پیشرفته)", color = Color(0xFF94A3B8), fontSize = 11.sp) }
                                if (showManualToken) OutlinedTextField(manualToken, { manualToken = it }, label = { Text("توکن") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    },
                    confirmButton = {
                        if (pairSession == null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (showManualToken && manualToken.isNotBlank()) {
                                    Button(onClick = { onSaveConnection(buildIpUrl(), manualToken); showPairing = false }) { Text("ذخیره دستی") }
                                }
                                Button(
                                    onClick = {
                                        pairError = ""
                                        scope.launch {
                                            try { pairSession = ApiClient(buildIpUrl(), "").requestPairing("Android TV") }
                                            catch (_: Exception) { pairError = "عدم دسترسی به ${buildIpUrl()}" }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF4C15D), contentColor = Color(0xFF0A0C10))
                                ) { Text("ارسال کد تایید", fontWeight = FontWeight.Bold) }
                            }
                        }
                    },
                    dismissButton = { TextButton(onClick = { pairSession = null; showPairing = false }) { Text("بستن", color = Color(0xFFCBD5E1)) } }
                )
            }
        }
    }
}

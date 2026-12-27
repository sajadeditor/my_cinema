package com.cinelan.tv.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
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
import coil.compose.AsyncImage
import com.cinelan.tv.R
import com.cinelan.tv.data.ApiClient
import com.cinelan.tv.data.LocalUsbScanner
import com.cinelan.tv.data.MovieItem
import com.cinelan.tv.data.PairSession
import com.cinelan.tv.player.ExternalPlayer
import com.cinelan.tv.player.ExternalPlayerLauncher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class NavTab(val label: String) {
    ALL("همه"),
    FAV("مورد علاقه"),
    LATER("برای بعد"),
    WATCHED("دیده‌شده"),
    TV_USB("هارد اکسترنال TV")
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
    onSaveConnection: (String, String) -> Unit,
    onSaveUsbTreeUri: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pcMovies by remember { mutableStateOf<List<MovieItem>>(emptyList()) }
    var usbMovies by remember { mutableStateOf<List<MovieItem>>(emptyList()) }
    var activeTab by remember { mutableStateOf(NavTab.ALL) }
    var focused by remember { mutableStateOf<MovieItem?>(null) }
    var statusMsg by remember { mutableStateOf("") }
    var selectedPlayer by remember { mutableStateOf(ExternalPlayer.VLC) }
    var showSettings by remember { mutableStateOf(false) }

    // 4-octet segmented IP editor (no http:// or :8096 typing!)
    val initialOctets = remember(apiClient.baseUrl) { extractOctets(apiClient.baseUrl) }
    var o1 by remember(apiClient.baseUrl) { mutableStateOf(initialOctets[0]) }
    var o2 by remember(apiClient.baseUrl) { mutableStateOf(initialOctets[1]) }
    var o3 by remember(apiClient.baseUrl) { mutableStateOf(initialOctets[2]) }
    var o4 by remember(apiClient.baseUrl) { mutableStateOf(initialOctets[3]) }
    var showManualToken by remember { mutableStateOf(false) }
    var tokenInput by remember(apiClient.pairingToken) { mutableStateOf(apiClient.pairingToken) }
    var pairSession by remember { mutableStateOf<PairSession?>(null) }
    var pairError by remember { mutableStateOf("") }

    // SAF USB Drive picker for external hard drives connected directly to TV
    val usbPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: Exception) {}
            onSaveUsbTreeUri(uri.toString())
            scope.launch {
                statusMsg = "در حال اسکن هارد اکسترنال تلویزیون..."
                usbMovies = LocalUsbScanner.scanTree(context, uri)
                activeTab = NavTab.TV_USB
                focused = usbMovies.firstOrNull()
                statusMsg = if (usbMovies.isEmpty()) "فایل ویدیویی در این پوشه پیدا نشد" else "${usbMovies.size} ویدیو از هارد تلویزیون پیدا شد"
            }
        }
    }

    fun buildIpUrl(): String {
        val a = o1.trim().filter { it.isDigit() }.ifBlank { "192" }
        val b = o2.trim().filter { it.isDigit() }.ifBlank { "168" }
        val c = o3.trim().filter { it.isDigit() }.ifBlank { "1" }
        val d = o4.trim().filter { it.isDigit() }.ifBlank { "4" }
        return "http://$a.$b.$c.$d:8096"
    }

    fun reloadPc() {
        scope.launch {
            try {
                if (apiClient.pairingToken.isBlank()) {
                    statusMsg = "برای اتصال به کامپیوتر، از دکمه «اتصال به PC» کد تایید ۶ رقمی ارسال کنید"
                    return@launch
                }
                val list = apiClient.fetchMovies()
                pcMovies = list
                if (focused == null && list.isNotEmpty()) focused = list.first()
                statusMsg = if (list.isEmpty()) "کتالوگ کامپیوتر خالی است — از پنل کامپیوتر اسکن کنید" else ""
            } catch (e: Exception) {
                val msg = e.message ?: ""
                statusMsg = when {
                    msg.contains("HTTP 401") -> {
                        showSettings = true
                        "نیاز به تایید مجدد دستگاه — کد تایید ۶ رقمی ارسال کنید"
                    }
                    msg.contains("HTTP 403") -> "دسترسی فقط از شبکه خانگی مجاز است (HTTP 403)"
                    else -> "سرور کامپیوتر در دسترس نیست (${apiClient.baseUrl})"
                }
            }
        }
    }

    // Load saved TV USB drive automatically on launch
    LaunchedEffect(savedUsbTreeUri) {
        if (!savedUsbTreeUri.isNullOrBlank()) {
            try {
                usbMovies = LocalUsbScanner.scanTree(context, Uri.parse(savedUsbTreeUri))
            } catch (_: Exception) {}
        }
    }

    // Load PC library
    LaunchedEffect(apiClient.baseUrl, apiClient.pairingToken) { reloadPc() }

    // Poll 6-digit pairing session automatically until approved on PC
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
                    showSettings = false
                    pairError = ""
                    onSaveConnection(targetUrl, tok)
                    statusMsg = "دستگاه با موفقیت جفت‌سازی شد!"
                    break
                } else if (st == "rejected" || st == "expired") {
                    pairSession = null
                    pairError = if (st == "rejected") "درخواست از روی کامپیوتر رد شد" else "کد تایید منقضی شد؛ دوباره امتحان کنید"
                    break
                }
            } catch (_: Exception) {}
        }
    }

    val visibleMovies = remember(pcMovies, usbMovies, activeTab) {
        val all = pcMovies + usbMovies
        when (activeTab) {
            NavTab.ALL -> all
            NavTab.FAV -> all.filter { it.favorite }
            NavTab.LATER -> all.filter { it.watchLater }
            NavTab.WATCHED -> all.filter { it.watched }
            NavTab.TV_USB -> usbMovies
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(modifier = Modifier.fillMaxSize().background(Color(0xFF06070B))) {
            // 1. Ambient blurred poster backdrop bleed (Apple TV+ / Infuse style)
            val heroPoster = focused?.let { m ->
                if (m.sourceType == "tv_usb") null else apiClient.signedMediaUrl("/poster/${m.id}")
            }
            if (heroPoster != null) {
                AsyncImage(
                    model = heroPoster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().alpha(0.32f).blur(28.dp)
                )
            }
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xAA06070B),
                            Color(0x9906070B),
                            Color(0xF506070B)
                        )
                    )
                )
            )

            // 2. Main Layout
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 20.dp)) {
                // Floating Liquid-Glass Pill Nav Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            painter = painterResource(id = R.mipmap.ic_launcher),
                            contentDescription = "My Movie",
                            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
                        )
                        Text("My Movie", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black)
                    }

                    // Glass Pill Tabs
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x18FFFFFF))
                            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(50))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        NavTab.values().forEach { tab ->
                            val sel = tab == activeTab
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) Color(0xFFF4C15D) else Color.Transparent)
                                    .clickable {
                                        activeTab = tab
                                        focused = (when (tab) {
                                            NavTab.ALL -> pcMovies + usbMovies
                                            NavTab.FAV -> (pcMovies + usbMovies).filter { it.favorite }
                                            NavTab.LATER -> (pcMovies + usbMovies).filter { it.watchLater }
                                            NavTab.WATCHED -> (pcMovies + usbMovies).filter { it.watched }
                                            NavTab.TV_USB -> usbMovies
                                        }).firstOrNull()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = tab.label,
                                    color = if (sel) Color(0xFF0A0C10) else Color(0xDDE5E7EB),
                                    fontSize = 12.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }

                    // Right Controls: Add USB HDD + Connect PC + Live Status
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x22FFFFFF))
                                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(50))
                                .clickable { usbPicker.launch(null) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("هارد USB", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x22F4C15D))
                                .border(1.dp, Color(0x66F4C15D), RoundedCornerShape(50))
                                .clickable { showSettings = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (apiClient.pairingToken.isBlank()) "اتصال به PC" else "تنظیمات اتصال",
                                color = Color(0xFFF4C15D),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(start = 4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (serverOnline) Color(0xFF34D399) else Color(0xFFF87171))
                            )
                            Text(
                                text = if (serverOnline) "آنلاین" else "آفلاین",
                                color = if (serverOnline) Color(0xFF34D399) else Color(0xFFF87171),
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))

                // 3. Hero Stage
                focused?.let { m ->
                    Column(modifier = Modifier.fillMaxWidth(0.72f)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (m.available) Color(0x2834D399) else Color(0x28F87171))
                                    .padding(horizontal = 10.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "${m.sourceName} · ${if (m.available) "آنلاین" else "آفلاین"}",
                                    color = if (m.available) Color(0xFF34D399) else Color(0xFFF87171),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = listOfNotNull(m.year?.toString(), m.quality.ifBlank { null }, "★ ${m.rating}").joinToString(" · "),
                                color = Color(0xFFF4C15D),
                                fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = m.title,
                            color = Color.White,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (m.overview.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = m.overview,
                                color = Color(0xCCCBD5E1),
                                fontSize = 13.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    val videoUrl = if (m.sourceType == "tv_usb") m.filePath else apiClient.signedMediaUrl("/stream/${m.id}")
                                    val faSub = m.subtitles.firstOrNull { it.language == "fa" } ?: m.subtitles.firstOrNull()
                                    val subUrl = if (m.sourceType == "tv_usb") null else faSub?.let { apiClient.signedMediaUrl("/subtitle/${it.id}") }
                                    ExternalPlayerLauncher.play(context, videoUrl, subUrl, m.title, selectedPlayer)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0A0C10)),
                                shape = RoundedCornerShape(50)
                            ) {
                                Text("▶ پخش با ${selectedPlayer.label}", fontWeight = FontWeight.Bold)
                            }
                            if (m.sourceType != "tv_usb" && !m.hasPersianSub) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            try {
                                                val hits = apiClient.searchPersianSubtitles(m.id)
                                                if (hits.isNotEmpty()) {
                                                    apiClient.downloadPersianSubtitle(m.id, hits.first().fileId)
                                                    statusMsg = "زیرنویس فارسی دانلود شد"
                                                    reloadPc()
                                                } else {
                                                    statusMsg = "زیرنویس فارسی پیدا نشد"
                                                }
                                            } catch (_: Exception) {
                                                statusMsg = "خطا در جستجوی زیرنویس فارسی"
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text("دانلود زیرنویس فارسی", color = Color(0xFFF4C15D))
                                }
                            }
                        }
                    }
                } ?: Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (statusMsg.isNotBlank()) statusMsg else "موردی در این بخش وجود ندارد",
                        color = Color(0xFFCBD5E1),
                        fontSize = 15.sp
                    )
                    if (activeTab == NavTab.TV_USB) {
                        Button(
                            onClick = { usbPicker.launch(null) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF4C15D), contentColor = Color(0xFF0A0C10)),
                            shape = RoundedCornerShape(50)
                        ) { Text("انتخاب پوشه هارد اکسترنال USB", fontWeight = FontWeight.Bold) }
                    }
                }

                Spacer(Modifier.weight(1f))

                if (statusMsg.isNotBlank() && focused != null) {
                    Text(statusMsg, color = Color(0xFFF4C15D), fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                }

                // 4. 16:9 Landscape Cinema Shelf
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(visibleMovies, key = { "${it.sourceType}_${it.id}" }) { m ->
                        val isSel = focused?.id == m.id && focused?.sourceType == m.sourceType
                        Box(
                            modifier = Modifier
                                .width(224.dp)
                                .height(126.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(
                                    width = if (isSel) 2.5.dp else 1.dp,
                                    color = if (isSel) Color(0xFFF4C15D) else Color(0x28FFFFFF),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .background(Color(0xFF121620))
                                .alpha(if (m.available) 1f else 0.45f)
                                .clickable { focused = m }
                        ) {
                            if (m.sourceType != "tv_usb") {
                                AsyncImage(
                                    model = apiClient.signedMediaUrl("/poster/${m.id}"),
                                    contentDescription = m.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(
                                    modifier = Modifier.fillMaxSize().background(
                                        Brush.linearGradient(listOf(Color(0xFF1A2234), Color(0xFF0D111A)))
                                    ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(m.quality, color = Color(0x88F4C15D), fontSize = 22.sp, fontWeight = FontWeight.Black)
                                }
                            }
                            // Storage badge top-right
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0xBB07090D))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (m.sourceType == "tv_usb") "USB TV" else m.sourceName,
                                    color = if (m.available) Color(0xFF34D399) else Color(0xFFF87171),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            // Title footer
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6050608))))
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = m.title,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // 5. Easy Connection & 6-Digit Verification Pairing Dialog (High-Contrast Inputs!)
            if (showSettings) {
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = Color(0xFFF4C15D),
                    focusedBorderColor = Color(0xFFF4C15D),
                    unfocusedBorderColor = Color(0x66FFFFFF),
                    focusedContainerColor = Color(0xFF0E121B),
                    unfocusedContainerColor = Color(0xFF0A0D14),
                    focusedLabelColor = Color(0xFFF4C15D),
                    unfocusedLabelColor = Color(0xAAFFFFFF)
                )

                AlertDialog(
                    onDismissRequest = { showSettings = false },
                    containerColor = Color(0xFF131722),
                    titleContentColor = Color.White,
                    textContentColor = Color(0xFFE2E8F0),
                    title = {
                        Text(
                            text = if (pairSession != null) "تایید کد ۶ رقمی روی کامپیوتر" else "اتصال آسان به کامپیوتر",
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (pairSession != null) {
                                val code = pairSession!!.code
                                Text(
                                    text = "داشبورد کامپیوتر را باز کنید (http://127.0.0.1:8096) و اگر کد زیر یکسان بود روی «تایید و ارسال توکن» بزنید:",
                                    fontSize = 12.sp,
                                    color = Color(0xFFCBD5E1)
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0x22F4C15D))
                                        .border(1.5.dp, Color(0xFFF4C15D), RoundedCornerShape(14.dp))
                                        .padding(vertical = 18.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Text(
                                            text = "${code.take(3)}  ${code.takeLast(3)}",
                                            color = Color(0xFFF4C15D),
                                            fontSize = 36.sp,
                                            fontWeight = FontWeight.Black,
                                            letterSpacing = 6.sp
                                        )
                                    }
                                }
                                Text("در انتظار تایید شما در کامپیوتر...", fontSize = 12.sp, color = Color(0xFF34D399))
                            } else {
                                Text(
                                    text = if (serverOnline)
                                        "آی‌پی کامپیوتر به‌صورت هوشمند پیدا شد. اگر درست است فقط دکمه ارسال کد تایید را بزنید:"
                                    else
                                        "فقط اعداد آی‌پی کامپیوتر را وارد کنید (نیازی به http:// یا پورت نیست):",
                                    fontSize = 12.sp,
                                    color = if (serverOnline) Color(0xFF34D399) else Color(0xFFCBD5E1)
                                )
                                // Graphical 4-octet segmented IP input (LTR order!)
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        @Composable
                                        fun OctetBox(v: String, onChange: (String) -> Unit) {
                                            OutlinedTextField(
                                                value = v,
                                                onValueChange = { s -> onChange(s.filter { it.isDigit() }.take(3)) },
                                                singleLine = true,
                                                colors = fieldColors,
                                                textStyle = TextStyle(color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        OctetBox(o1) { o1 = it }
                                        Text(".", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                                        OctetBox(o2) { o2 = it }
                                        Text(".", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                                        OctetBox(o3) { o3 = it }
                                        Text(".", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                                        OctetBox(o4) { o4 = it }
                                    }
                                }
                                if (pairError.isNotBlank()) {
                                    Text(pairError, color = Color(0xFFF87171), fontSize = 12.sp)
                                }
                                TextButton(onClick = { showManualToken = !showManualToken }) {
                                    Text(
                                        text = if (showManualToken) "مخفی کردن ورود دستی توکن" else "ورود دستی توکن (پیشرفته)",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp
                                    )
                                }
                                if (showManualToken) {
                                    OutlinedTextField(
                                        value = tokenInput,
                                        onValueChange = { tokenInput = it },
                                        label = { Text("توکن جفت‌سازی") },
                                        singleLine = true,
                                        colors = fieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = {
                        if (pairSession == null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (showManualToken && tokenInput.isNotBlank()) {
                                    Button(
                                        onClick = {
                                            onSaveConnection(buildIpUrl(), tokenInput)
                                            showSettings = false
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155), contentColor = Color.White)
                                    ) { Text("ذخیره توکن دستی") }
                                }
                                Button(
                                    onClick = {
                                        pairError = ""
                                        val targetUrl = buildIpUrl()
                                        scope.launch {
                                            try {
                                                val ps = ApiClient(targetUrl, "").requestPairing("Android TV")
                                                pairSession = ps
                                            } catch (e: Exception) {
                                                pairError = "عدم دسترسی به $targetUrl — آی‌پی یا روشن بودن سرور را بررسی کنید"
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF4C15D), contentColor = Color(0xFF0A0C10))
                                ) { Text("ارسال کد تایید", fontWeight = FontWeight.Bold) }
                            }
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            pairSession = null
                            showSettings = false
                        }) { Text("بستن", color = Color(0xFFCBD5E1)) }
                    }
                )
            }
        }
    }
}

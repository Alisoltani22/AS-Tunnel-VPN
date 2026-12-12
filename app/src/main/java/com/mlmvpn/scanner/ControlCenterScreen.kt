package com.mlmvpn.scanner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.openvpn.ConnectionPhase
import com.mlmvpn.scanner.openvpn.OpenVpnPlaces
import com.mlmvpn.scanner.openvpn.OpenVpnRepository
import com.mlmvpn.scanner.openvpn.OpenVpnRuntime
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.quick.QuickTileHelper
import com.mlmvpn.scanner.quick.VpnTileService

@Composable
fun ControlCenterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    val haptic = LocalHapticFeedback.current
    val useSmartTile by VpnPrefs.useSmartTile.collectAsState()
    val repoData by remember { OpenVpnRepository.get(context).data }.collectAsState()
    val conn by OpenVpnRuntime.connection.collectAsState()
    val selectedProfile = repoData.profiles.firstOrNull { it.id == repoData.selectedProfile }
    val selectedPlace = selectedProfile?.let { OpenVpnPlaces.of(it, isFa) }
    val connInTb = conn.active && conn.workspaceId.isNullOrBlank()
    val tbConnected = connInTb && conn.phase == ConnectionPhase.CONNECTED && conn.detail == null

    var tileEnabled by remember {
        mutableStateOf(QuickTileHelper.isTileEnabled(context, VpnTileService::class.java))
    }
    var bannerMessage by remember { mutableStateOf<String?>(null) }

    var lastTapTime by remember { mutableLongStateOf(0L) }
    val debounceClick: (() -> Unit) -> Unit = { action ->
        val now = System.currentTimeMillis()
        if (now - lastTapTime >= 450L) {
            lastTapTime = now
            action()
        }
    }

    Scaffold(
        topBar = {
            Surface(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "←",
                        fontSize = 26.sp,
                        color = TextPrimary,
                        modifier = Modifier
                            .clickable { onBack() }
                            .padding(10.dp)
                    )
                    Text(
                        text = if (isFa) "عملیات کنترل سنتر (TunnelBear AS)" else "Control Center (TunnelBear AS)",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    FeatureInfoButton(
                        title = if (isFa) "عملیات کاشی کنترل سنتر اندروید" else "Android Quick Settings Tile Action",
                        description = if (isFa) {
                            "کاشی «TunnelBear AS» با آیکون خرس در پنل کنترل سنتر اندروید قرار می‌گیرد و بدون باز کردن برنامه، VPN را قطع یا وصل می‌کند.\n\n" +
                            "• اتصال هوشمند: سریع‌ترین سرور سالم را پیدا و متصل می‌کند.\n" +
                            "• اتصال دستی: مستقیم به آخرین سرور انتخاب‌شده وصل می‌شود."
                        } else {
                            "Places the 'TunnelBear AS' Bear tile in Android Quick Settings to toggle VPN without opening the app.\n\n" +
                            "• Smart Connect: Picks the fastest healthy server automatically.\n" +
                            "• Manual Connect: Connects straight to your last selected server."
                        }
                    )
                }
            }
        },
        containerColor = Bg
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!bannerMessage.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Cyan.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(bannerMessage!!, color = TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("✕", color = Muted, fontSize = 14.sp, modifier = Modifier.clickable { bannerMessage = null }.padding(4.dp))
                    }
                }
            }

            // 1. Sleek Live Android Quick Settings Control Center Preview
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = CardBg,
                border = BorderStroke(1.dp, Amber.copy(alpha = 0.45f))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TunnelBearBrandIcon(modifier = Modifier.size(22.dp))
                            Text(
                                text = if (isFa) "پیش‌نمایش کاشی کنترل سنتر" else "Control Center Tile Preview",
                                color = TextPrimary,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp
                            )
                        }
                        Badge(
                            text = if (tileEnabled) (if (isFa) "فعال" else "Enabled") else (if (isFa) "غیرفعال" else "Disabled"),
                            color = if (tileEnabled) Good else Bad
                        )
                    }

                    // Simulated Android QS Pill Tile using the real Bear QS vector icon
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, if (connInTb) Cyan.copy(alpha = 0.7f) else CardBorder)
                    ) {
                        val tileBrush = if (connInTb) {
                            Brush.horizontalGradient(listOf(Amber, Color(0xFFD97706)))
                        } else {
                            Brush.horizontalGradient(listOf(Card2, SubCardBg))
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(tileBrush, RoundedCornerShape(24.dp))
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(if (connInTb) Color.Black.copy(alpha = 0.22f) else Amber.copy(alpha = 0.16f))
                                    .border(1.dp, if (connInTb) Color.White.copy(alpha = 0.35f) else Amber.copy(alpha = 0.4f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_qs_tile_tunnelbear),
                                    contentDescription = "TunnelBear Tile Icon",
                                    tint = if (connInTb) Color.White else Amber,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "TunnelBear AS",
                                    color = if (connInTb) Color.Black else TextPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp
                                )
                                val subtitle = when {
                                    tbConnected -> if (isFa) "متصل • ${selectedPlace?.flag ?: ""} ${selectedPlace?.name ?: ""}" else "Connected • ${selectedPlace?.name ?: ""}"
                                    connInTb -> if (isFa) "در حال اتصال…" else "Connecting…"
                                    useSmartTile -> if (isFa) "حالت هوشمند · انتخاب سریع‌ترین سرور" else "Smart Mode · Fastest healthy server"
                                    selectedPlace != null -> if (isFa) "حالت دستی · ${selectedPlace.flag} ${selectedPlace.name}" else "Manual Mode · ${selectedPlace.flag} ${selectedPlace.name}"
                                    else -> if (isFa) "حالت دستی · آخرین سرور انتخابی" else "Manual Mode · Last selected server"
                                }
                                Text(
                                    text = subtitle,
                                    color = if (connInTb) Color.Black.copy(alpha = 0.8f) else Muted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (connInTb) Color.Black.copy(alpha = 0.22f) else SubCardBg,
                                border = BorderStroke(1.dp, if (connInTb) Color.Black.copy(alpha = 0.25f) else CardBorder)
                            ) {
                                Text(
                                    text = if (tbConnected) (if (isFa) "روشن" else "ON") else (if (isFa) "آماده" else "READY"),
                                    color = if (connInTb) Color.White else Cyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Tile Click Behavior Section
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isFa) "عملکرد لمس کاشی در کنترل سنتر" else "Tile Tap Action",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )

                    val activeTag = if (isFa) "فعال" else "Active"
                    TileModeOptionRow(
                        selected = useSmartTile,
                        emoji = "⚡",
                        title = stringResource(R.string.smart_tile_option_smart),
                        description = stringResource(R.string.smart_tile_desc),
                        activeLabel = activeTag,
                        onClick = {
                            debounceClick {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                VpnPrefs.setUseSmartTile(context, true)
                                VpnTileService.refresh(context)
                            }
                        }
                    )

                    TileModeOptionRow(
                        selected = !useSmartTile,
                        emoji = selectedPlace?.flag ?: "🎛️",
                        title = stringResource(R.string.smart_tile_option_manual),
                        description = if (selectedPlace != null) {
                            if (isFa) "اتصال مستقیم به ${selectedPlace.flag} ${selectedPlace.name}"
                            else "Connect directly to ${selectedPlace.flag} ${selectedPlace.name}"
                        } else {
                            if (isFa) "اتصال مستقیم به آخرین سرور انتخاب‌شده به صورت دستی"
                            else "Connects directly to your last manually selected server profile"
                        },
                        activeLabel = activeTag,
                        onClick = {
                            debounceClick {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                VpnPrefs.setUseSmartTile(context, false)
                                VpnTileService.refresh(context)
                            }
                        }
                    )
                }
            }

            // 3. Quick Settings Management Actions Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isFa) "مدیریت کاشی در گوشی" else "Device Quick Settings Actions",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )

                    Button(
                        onClick = {
                            QuickTileHelper.enableAndRequestAddTile(
                                context = context,
                                serviceClass = VpnTileService::class.java,
                                label = "TunnelBear AS",
                                isFa = isFa,
                                iconRes = R.drawable.ic_qs_tile_tunnelbear
                            ) { msg ->
                                tileEnabled = QuickTileHelper.isTileEnabled(context, VpnTileService::class.java)
                                VpnTileService.refresh(context)
                                bannerMessage = msg
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.horizontalGradient(listOf(Cyan, Teal)), RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isFa) "➕ افزودن به کنترل سنتر" else "➕ Add to Quick Settings",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                VpnTileService.refresh(context)
                                tileEnabled = QuickTileHelper.isTileEnabled(context, VpnTileService::class.java)
                                bannerMessage = if (isFa) "✅ آیکون و وضعیت کاشی کنترل سنتر تازه‌سازی شد." else "✅ Quick Settings tile icon & state refreshed."
                            },
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = if (isFa) "🔄 تازه‌سازی کاشی" else "🔄 Refresh Tile",
                                color = Cyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                QuickTileHelper.disableTile(
                                    context = context,
                                    serviceClass = VpnTileService::class.java,
                                    label = "TunnelBear AS",
                                    isFa = isFa
                                ) { msg ->
                                    tileEnabled = QuickTileHelper.isTileEnabled(context, VpnTileService::class.java)
                                    bannerMessage = msg
                                }
                            },
                            enabled = tileEnabled,
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (tileEnabled) Bad.copy(alpha = 0.55f) else CardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (tileEnabled) Bad else Muted)
                        ) {
                            Text(
                                text = if (isFa) "🗑️ حذف کاشی" else "🗑️ Remove Tile",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }

                    Text(
                        text = if (isFa) "نکته: اگر از قبل کاشی در کنترل سنتر دارید، با یک بار «تازه‌سازی کاشی» یا باز/بسته‌کردن کنترل سنتر آیکون خرس جدید نمایش داده می‌شود."
                        else "Tip: If the tile is already pinned, tap Refresh Tile or re-open Quick Settings to display the new Bear icon.",
                        color = Muted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun TileModeOptionRow(
    selected: Boolean,
    emoji: String,
    title: String,
    description: String,
    activeLabel: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        color = if (selected) Cyan.copy(alpha = 0.11f) else Card2,
        border = BorderStroke(1.dp, if (selected) Cyan else CardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (selected) Cyan.copy(alpha = 0.2f) else SubCardBg),
                contentAlignment = Alignment.Center
            ) {
                Text(emoji, fontSize = 17.sp)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f, fill = false))
                    if (selected) Badge(activeLabel, Good)
                }
                Text(description, color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
            }
            RadioButton(
                selected = selected,
                onClick = onClick,
                colors = RadioButtonDefaults.colors(selectedColor = Cyan, unselectedColor = Muted)
            )
        }
    }
}

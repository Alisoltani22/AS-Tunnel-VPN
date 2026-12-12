package com.mlmvpn.scanner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.openvpn.MultiHopPolicy
import com.mlmvpn.scanner.openvpn.OpenVpnPlaces
import com.mlmvpn.scanner.openvpn.OpenVpnViewModel
import com.mlmvpn.scanner.openvpn.Profile
import com.mlmvpn.scanner.openvpn.ProfileRuntime
import com.mlmvpn.scanner.openvpn.VpnPrefs
import com.mlmvpn.scanner.openvpn.WorkspaceIsolationPolicy
import com.mlmvpn.scanner.quick.SmartConnector
import com.mlmvpn.scanner.utils.LocaleHelper

@Composable
fun MultiHopPage(
    vm: OpenVpnViewModel,
    locked: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isFa = LocaleHelper.getLanguage(context) == "fa"

    val dataState by vm.data.collectAsState()
    val testing by vm.testing.collectAsState()
    val enabled by VpnPrefs.multiHopEnabled.collectAsState()
    val multiHopMode by VpnPrefs.multiHopMode.collectAsState()
    val entryId by VpnPrefs.multiHopEntryId.collectAsState()
    val exitId by VpnPrefs.multiHopExitId.collectAsState()
    val isSmartMode = multiHopMode == "smart"

    val profiles = remember(dataState?.profiles) {
        WorkspaceIsolationPolicy.filterProfiles(dataState?.profiles.orEmpty(), null)
    }
    val smartCandidates = remember(dataState, profiles) {
        dataState?.let { SmartConnector.openVpnCandidates(it, null) } ?: profiles
    }
    val smartPair = remember(smartCandidates, isSmartMode) {
        if (isSmartMode) MultiHopPolicy.resolveSmartPair(smartCandidates) else null
    }
    LaunchedEffect(enabled, isSmartMode, smartPair?.entry?.id, smartPair?.exit?.id) {
        if (enabled && isSmartMode && smartPair != null) {
            if (VpnPrefs.multiHopEntryId.value != smartPair.entry.id) {
                VpnPrefs.setMultiHopEntryId(context, smartPair.entry.id)
            }
            if (VpnPrefs.multiHopExitId.value != smartPair.exit.id) {
                VpnPrefs.setMultiHopExitId(context, smartPair.exit.id)
            }
        }
    }

    val entryProfile = if (isSmartMode) smartPair?.entry else profiles.firstOrNull { it.id == entryId }
    val exitProfile = if (isSmartMode) smartPair?.exit else profiles.firstOrNull { it.id == exitId }

    var editingHop by remember { mutableIntStateOf(0) } // 0 = Entry, 1 = Exit
    var query by remember { mutableStateOf("") }

    val transportModeNow by VpnPrefs.transportMode.collectAsState()
    val compatibleProfiles = remember(profiles, transportModeNow) {
        profiles.filter { p ->
            val hasUdp = p.config.contains("proto udp", ignoreCase = true)
            val hasTcp = p.config.contains("proto tcp", ignoreCase = true) || p.config.contains("tcp-client", ignoreCase = true)
            val isTb = ProfileRuntime.isTunnelBear(p)
            when (transportModeNow) {
                "udp" -> hasUdp || (!isTb && !hasTcp)
                "tcp" -> hasTcp || !isTb
                else -> true
            }
        }.ifEmpty { profiles }
    }

    val sortedProfiles = remember(compatibleProfiles, query) {
        val base = if (query.isBlank()) compatibleProfiles else {
            val q = query.trim().lowercase()
            compatibleProfiles.filter {
                val place = OpenVpnPlaces.of(it, isFa)
                place.name.lowercase().contains(q) || it.name.lowercase().contains(q)
            }
        }
        base.sortedWith(
            compareBy<Profile> { (it.probe?.millis ?: -1L) <= 0L }
                .thenBy { it.probe?.millis ?: Long.MAX_VALUE }
                .thenBy { !it.favorite }
                .thenBy { OpenVpnPlaces.of(it, isFa).name }
        )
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
                        text = stringResource(R.string.multi_hop_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    FeatureInfoButton(
                        title = if (isFa) "مسیردهی چندگانه (Multi-Hop)" else "Multi-Hop Chained Routing",
                        description = if (isFa) {
                            "چه کار می‌کند؟\nترافیک شما را به جای یک سرور، از مسیر دو سرور مجزا (سرور ورودی + سرور خروجی) عبور می‌دهد تا سطح حریم خصوصی، محرمانگی مسیر و مقاومت در برابر ردیابی شبکه به حداکثر برسد.\n\n" +
                            "حالت هوشمند و دستی:\n• هوشمند (خودکار): با گرفتن تست پینگ یا زدن اتصال، بهترین سرور را به عنوان ورودی (رتبه ۱) و دومین سرور را به عنوان خروجی (رتبه ۲) خودکار انتخاب می‌کند (و اگر فقط یک سرور پینگ دهد، از همان یک سرور استفاده می‌شود).\n• دستی: شما خودتان سرور ورودی و خروجی را از لیست انتخاب می‌کنید.\n\n" +
                            "⚠️ نکته اتصال:\nاگر حتی یکی از دو سرور در شبکه شما مسدود یا آفلاین باشد، کل اتصال برقرار نمی‌شود؛ در این حالت تست پینگ بگیرید، سرورها را عوض کنید یا Multi-Hop را خاموش کنید."
                        } else {
                            "What it does:\nRoutes your connection through two distinct VPN hops (Entry Server + Exit Server) sequentially instead of a single hop for maximum privacy and censorship resilience.\n\n" +
                            "Smart vs Manual mode:\n• Smart (Auto): Automatically selects #1 fastest online server as Entry and #2 as Exit after ping test or before connecting (falling back cleanly to single-server if only 1 server responds).\n• Manual: Lets you pick custom Entry and Exit hops.\n\n" +
                            "⚠️ Connection Tip:\nIf either hop is unreachable on your network, the chain will fail to connect; run a ping test, switch hops, or turn Multi-Hop off for direct connection."
                        }
                    )
                }
            }
        },
        containerColor = Bg
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Master Toggle Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().themeBreathingBorder(RoundedCornerShape(20.dp)),
                    shape = RoundedCornerShape(20.dp),
                    color = CardBg
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.multi_hop_title),
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = stringResource(R.string.multi_hop_desc),
                                color = Muted,
                                fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = enabled,
                            enabled = !locked,
                            onCheckedChange = { on ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                VpnPrefs.setMultiHopEnabled(context, on)
                                if (on) {
                                    if (isSmartMode) {
                                        smartPair?.let { pair ->
                                            VpnPrefs.setMultiHopEntryId(context, pair.entry.id)
                                            VpnPrefs.setMultiHopExitId(context, pair.exit.id)
                                        }
                                    } else if (entryId.isNullOrBlank() && sortedProfiles.size >= 2) {
                                        val first = sortedProfiles.getOrNull(0)
                                        val firstHost = first?.remotes?.firstOrNull()?.host?.lowercase()
                                        val second = sortedProfiles.firstOrNull {
                                            it.id != first?.id &&
                                                (firstHost == null || it.remotes.firstOrNull()?.host?.lowercase() != firstHost)
                                        } ?: sortedProfiles.firstOrNull { it.id != first?.id }
                                        if (first != null && second != null) {
                                            VpnPrefs.setMultiHopEntryId(context, first.id)
                                            VpnPrefs.setMultiHopExitId(context, second.id)
                                        }
                                    }
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = Cyan
                            )
                        )
                    }
                }
            }

            // 1.5 Mode Switcher: Smart (Auto) vs Manual (Custom)
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = CardBg,
                    border = BorderStroke(1.dp, if (isSmartMode) Cyan.copy(alpha = 0.5f) else CardBorder)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Segmented(
                            options = listOf(
                                "⚡ ${stringResource(R.string.multi_hop_mode_smart)}",
                                "🎛️ ${stringResource(R.string.multi_hop_mode_manual)}"
                            ),
                            selected = if (isSmartMode) 0 else 1,
                            onSelect = { idx ->
                                if (!locked) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val newMode = if (idx == 0) "smart" else "manual"
                                    VpnPrefs.setMultiHopMode(context, newMode)
                                    if (newMode == "smart") {
                                        MultiHopPolicy.resolveSmartPair(smartCandidates)?.let { pair ->
                                            VpnPrefs.setMultiHopEntryId(context, pair.entry.id)
                                            VpnPrefs.setMultiHopExitId(context, pair.exit.id)
                                        }
                                    }
                                }
                            }
                        )
                        if (isSmartMode) {
                            Text(
                                text = stringResource(R.string.multi_hop_smart_hint),
                                color = Muted,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }

            // 2. Visual Hop Chain Diagram + Swap
            item {
                val entryPlace = entryProfile?.let { OpenVpnPlaces.of(it, isFa) }
                val exitPlace = exitProfile?.let { OpenVpnPlaces.of(it, isFa) }
                val singleFallback = isSmartMode && smartPair?.singleServerFallback == true
                val invalidPair = enabled && !isSmartMode && (entryProfile == null || exitProfile == null || entryProfile.id == exitProfile.id)

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = Card2,
                    border = BorderStroke(1.dp, if (invalidPair) Bad.copy(alpha = 0.65f) else Cyan.copy(alpha = 0.45f))
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (isSmartMode) {
                                        if (isFa) "زنجیره هوشمند خودکار" else "Smart Auto Chain"
                                    } else {
                                        if (isFa) "زنجیره مسیر امن" else "Chained Tunnel Path"
                                    },
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                FeatureInfoButton(
                                    title = if (isFa) "نحوه چینش زنجیره" else "Chain Topology",
                                    description = if (isFa) {
                                        "در حالت دستی می‌توانید جای سرور ورودی و خروجی را با دکمه «جابجایی» عوض کنید یا هر کدام را جداگانه انتخاب نمایید. در حالت هوشمند رتبه ۱ و ۲ پینگ به‌صورت خودکار انتخاب می‌شوند.\n\n⚠️ نکته اتصال: اگر زنجیره فعلی متصل نمی‌شود، تست پینگ بگیرید یا جفت سرور را تغییر دهید."
                                    } else {
                                        "In Manual mode, tap Swap to invert hops or pick Entry and Exit individually. In Smart mode, rank #1 and #2 by live latency are chosen automatically.\n\n⚠️ Connection Tip: If a chain fails to connect, run a ping test or switch hops."
                                    }
                                )
                            }
                            if (!isSmartMode && entryProfile != null && exitProfile != null && entryProfile.id != exitProfile.id) {
                                TextButton(
                                    enabled = !locked,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val oldEntry = entryProfile.id
                                        val oldExit = exitProfile.id
                                        VpnPrefs.setMultiHopEntryId(context, oldExit)
                                        VpnPrefs.setMultiHopExitId(context, oldEntry)
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("⇄ ${stringResource(R.string.multi_hop_swap)}", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            } else if (isSmartMode) {
                                Badge(if (isFa) "⚡ خودکار" else "⚡ Auto", Cyan)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Entry box
                            Surface(
                                modifier = Modifier.weight(1f).clickable(enabled = !isSmartMode) { editingHop = 0 },
                                shape = RoundedCornerShape(14.dp),
                                color = if (!isSmartMode && editingHop == 0) Cyan.copy(alpha = 0.14f) else CardBg,
                                border = BorderStroke(1.5.dp, if (!isSmartMode && editingHop == 0) Cyan else if (isSmartMode) Cyan.copy(alpha = 0.45f) else CardBorder)
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = if (isSmartMode) "${stringResource(R.string.multi_hop_entry)} (#1)" else stringResource(R.string.multi_hop_entry),
                                        color = Cyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (entryPlace != null) "${entryPlace.flag} ${entryPlace.name}" else (if (isFa) "منتظر تست پینگ" else "Needs ping scan"),
                                        color = if (entryPlace != null) TextPrimary else Muted,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val entryMs = entryProfile?.probe?.millis
                                    Text(
                                        text = if (entryMs != null && entryMs > 0) "${entryMs} ms" else "—",
                                        color = if (entryMs != null && entryMs > 0) pingColor(entryMs) else Muted,
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            Text("→", color = Cyan, fontSize = 20.sp, fontWeight = FontWeight.Bold)

                            // Exit box
                            Surface(
                                modifier = Modifier.weight(1f).clickable(enabled = !isSmartMode) { editingHop = 1 },
                                shape = RoundedCornerShape(14.dp),
                                color = if (!isSmartMode && editingHop == 1) Teal.copy(alpha = 0.14f) else CardBg,
                                border = BorderStroke(1.5.dp, if (!isSmartMode && editingHop == 1) Teal else if (isSmartMode) Teal.copy(alpha = 0.45f) else CardBorder)
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = if (isSmartMode) "${stringResource(R.string.multi_hop_exit)} (#2)" else stringResource(R.string.multi_hop_exit),
                                        color = Teal,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (exitPlace != null) "${exitPlace.flag} ${exitPlace.name}" else (if (isFa) "منتظر تست پینگ" else "Needs ping scan"),
                                        color = if (exitPlace != null) TextPrimary else Muted,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val exitMs = exitProfile?.probe?.millis
                                    Text(
                                        text = if (exitMs != null && exitMs > 0) "${exitMs} ms" else "—",
                                        color = if (exitMs != null && exitMs > 0) pingColor(exitMs) else Muted,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }

                        if (singleFallback) {
                            Text(
                                text = if (isFa) "ℹ️ تنها ۱ سرور پاسخ پینگ دارد؛ در این حالت هر دو مسیر روی همین سرور فعال متصل می‌شوند." else "ℹ️ Only 1 server currently responds to ping; using it directly until more servers respond.",
                                color = Amber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        } else if (invalidPair) {
                            Text(
                                text = if (entryProfile != null && entryProfile.id == exitProfile?.id) {
                                    stringResource(R.string.multi_hop_same_error)
                                } else {
                                    if (isFa) "برای فعال‌سازی Multi-Hop هر دو سرور ورودی و خروجی را انتخاب کنید." else "Select both Entry and Exit servers to activate Multi-Hop."
                                },
                                color = Bad,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // 3. Segmented Hop Selector + Search + Ping All
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!isSmartMode) {
                        Segmented(
                            options = listOf(
                                "🛡️ ${stringResource(R.string.multi_hop_entry)}",
                                "🌐 ${stringResource(R.string.multi_hop_exit)}"
                            ),
                            selected = editingHop,
                            onSelect = { editingHop = it }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text(if (isFa) "جستجوی سرور یا کشور..." else "Search server or country...", fontSize = 13.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (testing.isEmpty() && profiles.isNotEmpty()) {
                                    vm.testList(profiles, false)
                                }
                            },
                            enabled = testing.isEmpty() && profiles.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black),
                            modifier = Modifier.height(52.dp)
                        ) {
                            if (testing.isNotEmpty()) {
                                CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            } else {
                                Text(stringResource(R.string.test_ping), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // 4. Server list for chosen Hop
            items(sortedProfiles, key = { it.id }) { p ->
                val place = OpenVpnPlaces.of(p, isFa)
                val isEntry = p.id == entryProfile?.id
                val isExit = p.id == exitProfile?.id
                val selectedForActiveTab = if (isSmartMode) (isEntry || isExit) else ((editingHop == 0 && isEntry) || (editingHop == 1 && isExit))
                val usedByOtherHop = !isSmartMode && ((editingHop == 0 && isExit) || (editingHop == 1 && isEntry))
                val ms = p.probe?.millis
                val transportModeNow by VpnPrefs.transportMode.collectAsState()
                val isTcp = ProfileRuntime.resolveDisplayProtocol(p, transportModeNow) == "TCP"

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !locked && !isSmartMode) {
                            if (usedByOtherHop) {
                                android.widget.Toast.makeText(
                                    context,
                                    context.getString(R.string.multi_hop_same_error),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (editingHop == 0) VpnPrefs.setMultiHopEntryId(context, p.id)
                                else VpnPrefs.setMultiHopExitId(context, p.id)
                            }
                        },
                    shape = RoundedCornerShape(16.dp),
                    color = when {
                        selectedForActiveTab -> Cyan.copy(alpha = 0.14f)
                        usedByOtherHop -> CardBg.copy(alpha = 0.45f)
                        else -> CardBg
                    },
                    border = BorderStroke(
                        1.dp,
                        when {
                            selectedForActiveTab -> Cyan
                            usedByOtherHop -> Amber.copy(alpha = 0.4f)
                            else -> CardBorder
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(38.dp).background(Card2, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(place.flag, fontSize = 20.sp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = place.name,
                                    color = if (usedByOtherHop) Muted else TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Badge(if (isTcp) "TCP" else "UDP", if (isTcp) Cyan else Teal)
                            }
                            if (usedByOtherHop) {
                                Text(
                                    text = if (isEntry) {
                                        if (isFa) "انتخاب‌شده به عنوان سرور ورودی" else "Selected as Entry Server"
                                    } else {
                                        if (isFa) "انتخاب‌شده به عنوان سرور خروجی" else "Selected as Exit Server"
                                    },
                                    color = Amber,
                                    fontSize = 11.sp
                                )
                            } else {
                                Text(
                                    text = p.remotes.firstOrNull()?.host ?: p.name,
                                    color = Muted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = when {
                                    p.id in testing -> "…"
                                    ms != null && ms > 0 -> "$ms ms"
                                    p.probe?.error != null -> "✕"
                                    else -> "—"
                                },
                                color = if (ms != null && ms > 0) pingColor(ms) else Muted,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Text(
                                text = if (selectedForActiveTab) "◉" else if (usedByOtherHop) "🔒" else "○",
                                color = if (selectedForActiveTab) Cyan else Muted,
                                fontSize = 16.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

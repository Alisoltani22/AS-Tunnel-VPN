package com.mlmvpn.scanner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.openvpn.ConnectionHistoryStore
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.delay

@Composable
fun ConnectionHistoryPage(
    onBack: () -> Unit,
    workspaceId: String? = null,
    filterWorkspace: Boolean = false
) {
    val context = LocalContext.current
    val isEn = remember { LocaleHelper.getLanguage(context) == "en" }
    val historyList by ConnectionHistoryStore.history.collectAsState()
    val lifetimeMap by ConnectionHistoryStore.lifetimeServerStats.collectAsState()
    val connState by com.mlmvpn.scanner.openvpn.OpenVpnRuntime.connection.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }

    val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
    val scopedHistory = remember(historyList, filterWorkspace, cleanWs) {
        if (!filterWorkspace) historyList
        else historyList.filter { it.workspaceId?.takeIf { w -> w.isNotBlank() } == cleanWs }
    }

    LaunchedEffect(Unit) {
        ConnectionHistoryStore.load(context)
    }

    var ticker by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            ticker++
        }
    }

    val isActiveForScope = connState.active && (!filterWorkspace || connState.workspaceId?.takeIf { it.isNotBlank() } == cleanWs)
    val liveRx = if (isActiveForScope) connState.received else 0L
    val liveTx = if (isActiveForScope) connState.sent else 0L

    val (totalRx, totalTx) = remember(scopedHistory, lifetimeMap, ticker, liveRx, liveTx, filterWorkspace) {
        if (!filterWorkspace) {
            ConnectionHistoryStore.getLifetimeUsageBytes(liveRx, liveTx)
        } else {
            var rx = scopedHistory.filter { it.status != "ACTIVE" && it.status != "SWITCHED" }.sumOf { it.rxBytes.coerceAtLeast(0L) }
            var tx = scopedHistory.filter { it.status != "ACTIVE" && it.status != "SWITCHED" }.sumOf { it.txBytes.coerceAtLeast(0L) }
            if (scopedHistory.any { it.status == "ACTIVE" }) {
                rx += liveRx.coerceAtLeast(0L)
                tx += liveTx.coerceAtLeast(0L)
            }
            rx to tx
        }
    }
    val totalDurationSec = remember(scopedHistory, lifetimeMap, ticker, filterWorkspace) {
        if (!filterWorkspace) {
            ConnectionHistoryStore.getTotalLifetimeDurationSeconds()
        } else {
            val now = System.currentTimeMillis()
            scopedHistory.filter { it.status != "SWITCHED" }.sumOf { item ->
                if (item.status == "ACTIVE") ((now - item.startTimeMs) / 1000L).coerceAtLeast(0L)
                else item.durationSeconds.coerceAtLeast(0L)
            }
        }
    }
    val totalSessions = remember(scopedHistory, lifetimeMap, filterWorkspace) {
        if (!filterWorkspace) ConnectionHistoryStore.getTotalLifetimeSessions()
        else scopedHistory.count { it.status != "SWITCHED" }
    }
    val serverUsageMap = remember(scopedHistory, lifetimeMap, ticker, liveRx, liveTx, filterWorkspace) {
        if (!filterWorkspace) {
            ConnectionHistoryStore.getPerServerLifetimeUsage(liveRx, liveTx)
        } else {
            val now = System.currentTimeMillis()
            val map = linkedMapOf<String, com.mlmvpn.scanner.openvpn.ServerUsageSummary>()
            scopedHistory.filter { it.status != "SWITCHED" }.forEach { item ->
                val key = "${item.serverFlag} ${item.serverName}"
                val prev = map[key] ?: com.mlmvpn.scanner.openvpn.ServerUsageSummary(item.serverName, item.serverFlag, 0, 0L, 0L, 0L, 0L)
                val isAct = item.status == "ACTIVE"
                val dur = if (isAct) ((now - item.startTimeMs) / 1000L).coerceAtLeast(0L) else item.durationSeconds.coerceAtLeast(0L)
                val rx = if (isAct) liveRx.coerceAtLeast(0L) else item.rxBytes.coerceAtLeast(0L)
                val tx = if (isAct) liveTx.coerceAtLeast(0L) else item.txBytes.coerceAtLeast(0L)
                map[key] = prev.copy(
                    sessionCount = prev.sessionCount + 1,
                    totalDurationSeconds = prev.totalDurationSeconds + dur,
                    totalRx = prev.totalRx + rx,
                    totalTx = prev.totalTx + tx,
                    lastConnectionTimeMs = maxOf(prev.lastConnectionTimeMs, item.startTimeMs)
                )
            }
            map
        }
    }
    val intelligenceList = remember(scopedHistory, filterWorkspace) {
        if (!filterWorkspace) {
            ConnectionHistoryStore.getConnectionIntelligence()
        } else {
            scopedHistory.filter { it.status != "SWITCHED" }.groupBy { it.serverName }.mapNotNull { (name, sessions) ->
                if (sessions.isEmpty()) null else {
                    val flag = sessions.first().serverFlag
                    val total = sessions.size
                    val successful = sessions.count { it.status == "COMPLETED" || it.status == "ACTIVE" }
                    val successRate = if (total > 0) (successful * 100) / total else 0
                    val latencies = sessions.mapNotNull { it.latencyMs }
                    val avgLat = if (latencies.isNotEmpty()) latencies.sum() / latencies.size else null
                    com.mlmvpn.scanner.openvpn.ConnectionIntelligenceResult(name, flag, successRate, total, avgLat, total >= 2 && successRate >= 70)
                }
            }
        }
    }
    val intelByServer = remember(intelligenceList) {
        intelligenceList.associateBy { it.serverName }
    }
    val sortedServers = remember(serverUsageMap) {
        serverUsageMap.values.sortedByDescending { it.totalRx + it.totalTx }
    }
    val maxServerBytes = remember(sortedServers) {
        sortedServers.maxOfOrNull { it.totalRx + it.totalTx }?.coerceAtLeast(1L) ?: 1L
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.confirm_clear_history_title), color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.confirm_clear_history_msg), color = TextPrimary, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    if (filterWorkspace) ConnectionHistoryStore.clearWorkspace(context, cleanWs)
                    else ConnectionHistoryStore.clear(context)
                    confirmClear = false
                }) { Text(stringResource(R.string.clear_history), color = Bad, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel), color = Muted) }
            },
            containerColor = CardBg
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Text(
                            text = "←",
                            fontSize = 26.sp,
                            color = TextPrimary,
                            modifier = Modifier
                                .clickable { onBack() }
                                .padding(10.dp)
                        )
                        Text(
                            text = stringResource(R.string.history_dialog_title).removePrefix("📜 "),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FeatureInfoButton(
                            title = if (isEn) "Connection History & Analytics" else "تاریخچه و آمار اتصالات",
                            description = if (isEn) {
                                "Displays permanent lifetime VPN totals (total transferred data, session count, and connected time), per-server consumption with reliability success rates, and individual session logs.\n\n• Lifetime stats never expire after 24 hours.\n• Active sessions update duration and Rx/Tx live every second."
                            } else {
                                "نمای کلی سوابق دائمی اتصال VPN شما (حجم کل دریافت و ارسال، تعداد نشست‌ها و زمان متصل)، تفکیک مصرف هر سرور به همراه درصد پایداری و میانگین پینگ، و گزارش دقیق نشست‌های اخیر.\n\n• آمار دائمی پس از ۲۴ ساعت پاک نمی‌شود.\n• نشست فعال به‌صورت زنده هر ثانیه به‌روزرسانی می‌شود."
                            }
                        )
                        if (scopedHistory.isNotEmpty() || (!filterWorkspace && lifetimeMap.isNotEmpty())) {
                            TextButton(onClick = { confirmClear = true }) {
                                Text(stringResource(R.string.clear_history), color = Bad, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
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
            // 1. Clean Permanent Lifetime Summary Hero Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = CardBg,
                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.history_summary_24h),
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Badge(if (isEn) "Permanent" else "دائمی", Good)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column {
                                Text(stringResource(R.string.history_total_data), color = Muted, fontSize = 11.sp)
                                Text(
                                    text = formatTrafficSize(totalRx + totalTx),
                                    color = Cyan,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 24.sp
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("▼ ${formatTrafficSize(totalRx)}", color = Good, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("▲ ${formatTrafficSize(totalTx)}", color = Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Divider(color = CardBorder)

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(
                                modifier = Modifier.weight(1f).background(Card2, RoundedCornerShape(12.dp)).padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(if (isEn) "Sessions" else "نشست‌ها", color = Muted, fontSize = 11.sp)
                                Text("$totalSessions", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                            Column(
                                modifier = Modifier.weight(1.6f).background(Card2, RoundedCornerShape(12.dp)).padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(stringResource(R.string.today_total_connected), color = Muted, fontSize = 11.sp)
                                Text(
                                    text = if (totalDurationSec > 0) ConnectionHistoryStore.formatDuration(totalDurationSec, isEn) else "—",
                                    color = Cyan,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 2. Clean Per-Server Lifetime Breakdown (with integrated reliability pill + proportional bar)
            if (sortedServers.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.history_server_usage_24h),
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                items(sortedServers, key = { "${it.serverFlag}_${it.serverName}" }) { usage ->
                    val serverTotal = usage.totalRx + usage.totalTx
                    val fraction = (serverTotal.toFloat() / maxServerBytes.toFloat()).coerceIn(0.04f, 1f)
                    val intel = intelByServer[usage.serverName]
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = Card2,
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(usage.serverFlag, fontSize = 22.sp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                usage.serverName,
                                                color = TextPrimary,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (intel != null) {
                                                val rateColor = when {
                                                    intel.successRatePercent >= 80 -> Good
                                                    intel.successRatePercent >= 50 -> Amber
                                                    else -> Bad
                                                }
                                                val pillText = buildString {
                                                    append("${intel.successRatePercent}%")
                                                    intel.avgLatencyMs?.let { append(" · ${it}ms") }
                                                }
                                                Badge(pillText, rateColor)
                                            }
                                        }
                                        Text(
                                            stringResource(R.string.history_session_count, usage.sessionCount) + "  •  " + ConnectionHistoryStore.formatDuration(usage.totalDurationSeconds, isEn),
                                            color = Muted,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        formatTrafficSize(serverTotal),
                                        color = Cyan,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Text(
                                        "▼ ${formatTrafficSize(usage.totalRx)}  ▲ ${formatTrafficSize(usage.totalTx)}",
                                        color = Muted,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = fraction,
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
                                color = Cyan,
                                trackColor = CardBorder
                            )
                        }
                    }
                }
            }

            // 3. Clean Breathable Recent Sessions
            item {
                Divider(color = CardBorder, modifier = Modifier.padding(top = 4.dp))
                Text(
                    stringResource(R.string.history_recent_sessions),
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (scopedHistory.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.no_history_yet),
                        color = Muted,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                items(scopedHistory, key = { it.id }) { item ->
                    val statusColor = when (item.status) {
                        "ACTIVE", "COMPLETED" -> Good
                        "SWITCHED" -> Cyan
                        "FAILED" -> Bad
                        else -> Amber
                    }
                    val statusLabel = when (item.status) {
                        "ACTIVE" -> stringResource(R.string.status_connected)
                        "COMPLETED" -> stringResource(R.string.status_history_completed)
                        "SWITCHED" -> stringResource(R.string.status_history_switched)
                        "FAILED" -> stringResource(R.string.status_history_failed)
                        else -> stringResource(R.string.status_history_interrupted)
                    }
                    val startTime = ConnectionHistoryStore.formatTime(item.startTimeMs)
                    val endTime = item.endTimeMs?.let { ConnectionHistoryStore.formatTime(it) } ?: stringResource(R.string.status_now)
                    val dateStr = ConnectionHistoryStore.formatDate(item.startTimeMs)
                    val durText = if (item.status == "ACTIVE") {
                        val elapsed = ((System.currentTimeMillis() - item.startTimeMs) / 1000).coerceAtLeast(0L)
                        ConnectionHistoryStore.formatDuration(elapsed, isEn)
                    } else {
                        ConnectionHistoryStore.formatDuration(item.durationSeconds, isEn)
                    }
                    val rx = if (item.status == "ACTIVE") liveRx else item.rxBytes
                    val tx = if (item.status == "ACTIVE") liveTx else item.txBytes

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = CardBg,
                        border = BorderStroke(1.dp, if (item.status == "ACTIVE") Good.copy(alpha = 0.55f) else CardBorder)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(item.serverFlag, fontSize = 20.sp)
                                    Text(
                                        item.serverName,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Badge(statusLabel, statusColor)
                            }

                            val metaParts = buildList {
                                add(item.protocol)
                                item.latencyMs?.let { add("$it ms") }
                                item.networkType?.let { add(it) }
                                item.exitIp?.takeIf { it.isNotBlank() }?.let { add(it) }
                            }
                            Text(
                                text = metaParts.joinToString("  •  "),
                                color = Muted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            Divider(color = CardBorder)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "$startTime → $endTime  •  $dateStr",
                                    color = Muted,
                                    fontSize = 11.sp
                                )
                                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(durText, color = Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    if (rx > 0 || tx > 0) {
                                        Text(
                                            "▼ ${formatTrafficSize(rx)}  ▲ ${formatTrafficSize(tx)}",
                                            color = TextPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium
                                        )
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

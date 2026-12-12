package com.mlmvpn.scanner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class UsageTimelineItem(
    val label: String,
    val dateRange: String,
    val days: Int,
    val bytes: Long,
    val referenceCapBytes: Long
)

@Composable
fun DataUsageScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    val totalUpdated by DataUsageTracker.totalUpdated.collectAsState()
    var showResetDialog by remember { mutableStateOf(false) }

    fun formatUsage(bytes: Long): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            "%.2f GB".format(mb / 1024.0)
        } else {
            "%.1f MB".format(mb)
        }
    }

    val usageIntervals = remember(totalUpdated, isFa) {
        val gb = 1024L * 1024L * 1024L
        val nowMs = System.currentTimeMillis()
        listOf(
            UsageTimelineItem(
                label = if (isFa) "امروز (۲۴ ساعت گذشته)" else "Today (Last 24h)",
                dateRange = com.mlmvpn.scanner.utils.JalaliDate.formatRange(1, nowMs, isFa),
                days = 1,
                bytes = DataUsageTracker.getUsageForDays(context, 1),
                referenceCapBytes = 5 * gb
            ),
            UsageTimelineItem(
                label = if (isFa) "۷ روز گذشته" else "Last 7 Days",
                dateRange = com.mlmvpn.scanner.utils.JalaliDate.formatRange(7, nowMs, isFa),
                days = 7,
                bytes = DataUsageTracker.getUsageForDays(context, 7),
                referenceCapBytes = 25 * gb
            ),
            UsageTimelineItem(
                label = if (isFa) "۱۵ روز گذشته" else "Last 15 Days",
                dateRange = com.mlmvpn.scanner.utils.JalaliDate.formatRange(15, nowMs, isFa),
                days = 15,
                bytes = DataUsageTracker.getUsageForDays(context, 15),
                referenceCapBytes = 50 * gb
            ),
            UsageTimelineItem(
                label = if (isFa) "۱ ماه گذشته" else "Last 1 Month",
                dateRange = com.mlmvpn.scanner.utils.JalaliDate.formatRange(30, nowMs, isFa),
                days = 30,
                bytes = DataUsageTracker.getUsageForDays(context, 30),
                referenceCapBytes = 100 * gb
            ),
            UsageTimelineItem(
                label = if (isFa) "۳ ماه گذشته" else "Last 3 Months",
                dateRange = com.mlmvpn.scanner.utils.JalaliDate.formatRange(90, nowMs, isFa),
                days = 90,
                bytes = DataUsageTracker.getUsageForDays(context, 90),
                referenceCapBytes = 300 * gb
            ),
            UsageTimelineItem(
                label = if (isFa) "۶ ماه گذشته" else "Last 6 Months",
                dateRange = com.mlmvpn.scanner.utils.JalaliDate.formatRange(180, nowMs, isFa),
                days = 180,
                bytes = DataUsageTracker.getUsageForDays(context, 180),
                referenceCapBytes = 600 * gb
            ),
            UsageTimelineItem(
                label = if (isFa) "۱ سال گذشته" else "Last 1 Year",
                dateRange = com.mlmvpn.scanner.utils.JalaliDate.formatRange(365, nowMs, isFa),
                days = 365,
                bytes = DataUsageTracker.getUsageForDays(context, 365),
                referenceCapBytes = 1200 * gb
            )
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(if (isFa) "بازنشانی آمار مصرف داده" else "Reset Data Usage Stats", color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text(if (isFa) "آیا از پاک‌سازی تمامی داده‌های ثبت‌شده مصرف اینترنت اطمینان دارید؟" else "Are you sure you want to clear all recorded VPN traffic statistics?", color = Color.White) },
            confirmButton = {
                TextButton(onClick = {
                    DataUsageTracker.resetUsage(context)
                    com.mlmvpn.scanner.openvpn.VpnPrefs.resetLifetimeData(context)
                    showResetDialog = false
                }) {
                    Text(if (isFa) "پاک‌سازی" else "Clear", color = Bad, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(if (isFa) "انصراف" else "Cancel", color = Muted)
                }
            },
            containerColor = CardBg,
            shape = RoundedCornerShape(20.dp)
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
                        color = Color.White,
                        modifier = Modifier
                            .clickable { onBack() }
                            .padding(10.dp)
                    )
                    Text(
                        text = if (isFa) "مصرف داده (Data Usage)" else "Data Usage",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    FeatureInfoButton(
                        title = if (isFa) "آمار مصرف داده VPN" else "VPN Data Usage Tracker",
                        description = if (isFa) {
                            "این بخش میزان دقیق ترافیک دریافت و ارسال‌شده از داخل تونل VPN را به‌صورت روزانه ذخیره می‌کند و در ۷ بازه زمانی (امروز تا ۱ سال اخیر) با تاریخ دقیق شروع و پایان شمسی نمایش می‌دهد.\n\n• ترافیک برنامه‌هایی که با Split Tunneling مستثنی شده‌اند در این آمار محاسبه نمی‌شود.\n• با زدن «بازنشانی» تمام سابقه مصرف داده صفر می‌شود."
                        } else {
                            "Tracks exact bytes transmitted and received through the VPN tunnel per calendar day, aggregated across 7 time windows (Today through 1 Year) with exact start and end dates.\n\n• Traffic bypassed via Split Tunneling is excluded.\n• Tapping Reset clears all recorded daily counters."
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
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (isFa) "گزارش مجزای ترافیک مصرفی VPN" else "VPN Traffic Usage Breakdown", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(if (isFa) "محاسبه مستقل حجم دانلود و آپلود بر اساس بازه‌های زمانی دقیق:" else "Independent VPN traffic calculation across exact date windows:", color = Muted, fontSize = 12.sp)

                    Divider(color = CardBorder)

                    usageIntervals.forEach { item ->
                        val bytes = item.bytes
                        val cap = maxOf(item.referenceCapBytes, bytes.coerceAtLeast(1L))
                        val fraction = (bytes.toFloat() / cap.toFloat()).coerceIn(0f, 1f)

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = Card2,
                            border = BorderStroke(1.dp, CardBorder)
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(item.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text(item.dateRange, color = Muted, fontSize = 11.sp)
                                    }
                                    Text(formatUsage(bytes), color = Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                                LinearProgressIndicator(
                                    progress = fraction,
                                    modifier = Modifier.fillMaxWidth().height(6.dp),
                                    color = if (bytes > 0) Cyan else CardBorder,
                                    trackColor = CardBorder
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    Button(
                        onClick = { showResetDialog = true },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Bad.copy(alpha = 0.2f), contentColor = Bad),
                        border = BorderStroke(1.dp, Bad.copy(alpha = 0.5f))
                    ) {
                        Text(if (isFa) "🗑 بازنشانی آمار مصرف داده" else "🗑 Reset Data Usage Stats", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

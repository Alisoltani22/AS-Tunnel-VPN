package com.mlmvpn.scanner

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.utils.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BackupRestorePage(onBack: () -> Unit) {
    val context = LocalContext.current
    val initialLang = remember { LocaleHelper.getLanguage(context) }
    val isFa = initialLang == "fa"
    val scope = rememberCoroutineScope()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var inventory by remember { mutableStateOf(BackupRestoreManager.inspectCurrent(context)) }

    // JSON file picker for import
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                scope.launch {
                    isBusy = true
                    isError = false
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching {
                            val text = context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
                                ?: error("Unreadable file")
                            BackupRestoreManager.importBackupWithSummary(context, text)
                        }
                    }
                    outcome.onSuccess { summary ->
                        if (summary.success) {
                            inventory = BackupRestoreManager.inspectCurrent(context)
                            summary.restoredSecureFlag?.let { sec ->
                                context.findActivity()?.let { applySecure(it, sec) }
                            }
                            isError = false
                            statusMessage = if (isFa) {
                                "✓ بازیابی کامل انجام شد: ${summary.accountsRestored} حساب تانل‌بر، ${summary.mozillaAccountsRestored} حساب موزیلا، ${summary.serversRestored} پروفایل، ${summary.customDnsRestored} DNS و ${summary.historyRestored + summary.mozillaHistoryRestored} سابقه اتصال به همراه تمام تنظیمات اعمال شد."
                            } else {
                                "✓ Restored successfully: ${summary.accountsRestored} TB + ${summary.mozillaAccountsRestored} Mozilla account(s), ${summary.serversRestored} profile(s), ${summary.customDnsRestored} custom DNS, and ${summary.historyRestored + summary.mozillaHistoryRestored} session(s)."
                            }
                            val restoredLang = summary.restoredLanguage
                            if (restoredLang != null && restoredLang != initialLang) {
                                val target = context.findActivity() ?: context
                                LocaleHelper.setLanguage(target, restoredLang)
                            }
                        } else {
                            isError = true
                            statusMessage = if (isFa) "فایل پشتیبان نامعتبر یا ناسازگار است." else "Invalid or incompatible backup file format."
                        }
                    }.onFailure {
                        isError = true
                        statusMessage = if (isFa) "خطا در بازیابی: ${it.message}" else "Restore error: ${it.message}"
                    }
                    isBusy = false
                }
            }
        }
    }

    // Export launcher
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                scope.launch {
                    isBusy = true
                    isError = false
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching {
                            val json = BackupRestoreManager.exportBackup(context)
                            context.contentResolver.openOutputStream(uri)?.use { stream ->
                                stream.write(json.toByteArray(Charsets.UTF_8))
                            } ?: error("Cannot open output stream")
                        }
                    }
                    outcome.onSuccess {
                        isError = false
                        statusMessage = if (isFa) "✓ فایل پشتیبان کامل با موفقیت ذخیره شد." else "✓ Full backup file exported successfully."
                    }.onFailure {
                        isError = true
                        statusMessage = if (isFa) "خطا در ذخیره فایل پشتیبان: ${it.message}" else "Export error: ${it.message}"
                    }
                    isBusy = false
                }
            }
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
                        text = stringResource(R.string.backup_restore_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    FeatureInfoButton(
                        title = if (isFa) "پشتیبان‌گیری و بازیابی کامل (۱۰۰٪)" else "Full Backup & Instant Restore",
                        description = if (isFa) {
                            "چه کار می‌کند؟ یک نسخه پشتیبان جامع در قالب فایل JSON تولید می‌کند و هنگام بازیابی، کل برنامه را دقیقاً به همان وضعیت برمی‌گرداند.\n\n" +
                            "چه مواردی ذخیره و اعمال می‌شوند؟\n" +
                            "• تمامی حساب‌ها به همراه نام کاربری و رمز عبور، حالت سوئیچ خودکار و سهمیه\n" +
                            "• پروفایل‌ها و سرورهای سفارشی + سرورهای ستاره‌دار (منتخب)\n" +
                            "• تنظیمات DNS (سفارشی، هوشمند، DNSهای مخفی‌شده و حالت فعال)\n" +
                            "• تفکیک برنامه‌ها (Split Tunneling)، دور زدن سایت‌های ایرانی و شبکه محلی (LAN)\n" +
                            "• تمام تنظیمات امنیت و شبکه (Kill Switch، محافظت نشت، ضد DPI، بافر، Keep-Alive، DoH، پروتکل، MTU، اتصال خودکار و نمایش سرعت نوتیفیکیشن)\n" +
                            "• تاریخچه اتصالات، آمار مصرف داده، تم رنگی و زبان برنامه\n\n" +
                            "چه زمانی استفاده کنیم؟ قبل از پاک کردن یا نصب مجدد برنامه فایل را ذخیره کنید تا روی نصب جدید با یک لمس همه‌چیز فوری بازیابی شود."
                        } else {
                            "What it does: Exports a complete JSON snapshot of the app and restores everything in one tap—even on a fresh install.\n\n" +
                            "Included & auto-applied data:\n" +
                            "• All accounts (including credentials), active selection, quota & auto-switch\n" +
                            "• Custom server configs & starred favorite servers\n" +
                            "• DNS config, custom DNS profiles, and hidden built-in presets\n" +
                            "• Split Tunneling app list/mode, .ir website bypass, and LAN bypass\n" +
                            "• All security & engineering prefs (Kill Switch, Leak Protection, Anti-DPI, Buffers, Keep-Alive, DoH, Transport, MTU, Auto-Connect, Notif Speed, Screen Security)\n" +
                            "• Connection history, data usage counters, color theme, and language\n\n" +
                            "When to use: Export before reinstalling or switching phones to restore your exact setup without re-entering anything manually."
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
            // Live Backup Inventory Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, Cyan.copy(alpha = 0.4f))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = if (isFa) "محتویات قابل پشتیبان‌گیری فعلی" else "Current Backup Inventory",
                        color = Cyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InventoryStatChip(
                            label = if (isFa) "حساب تانل‌بر / موزیلا" else "TB / Mozilla Accts",
                            value = "${inventory.accounts} / ${inventory.mozillaAccounts}",
                            modifier = Modifier.weight(1f)
                        )
                        InventoryStatChip(
                            label = if (isFa) "سرور / منتخب" else "Servers / ★",
                            value = "${inventory.servers} / ${inventory.favorites}",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InventoryStatChip(
                            label = if (isFa) "DNS سفارشی" else "Custom DNS",
                            value = "${inventory.customDns}",
                            modifier = Modifier.weight(1f)
                        )
                        InventoryStatChip(
                            label = if (isFa) "سوابق (اصلی / موزیلا)" else "Logs (Main / Moz)",
                            value = "${inventory.historySessions} / ${inventory.mozillaHistorySessions}",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InventoryStatChip(
                            label = if (isFa) "تفکیک / Multi-Hop" else "Split / Multi-Hop",
                            value = "${inventory.splitAppsCount} ${if (isFa) "اپ" else "apps"} · ${if (inventory.multiHopEnabled) (if (isFa) "فعال" else "On") else (if (isFa) "خاموش" else "Off")}",
                            modifier = Modifier.weight(1f)
                        )
                        InventoryStatChip(
                            label = if (isFa) "تم و زبان" else "Theme / Lang",
                            value = "${inventory.themeName} · ${inventory.language.uppercase()}",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Actions Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(stringResource(R.string.backup_restore_title), color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(stringResource(R.string.backup_restore_desc), color = Muted, fontSize = 12.sp)

                    Divider(color = CardBorder)

                    Button(
                        onClick = {
                            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "application/json"
                                putExtra(Intent.EXTRA_TITLE, "as_tunnel_vpn_backup_${System.currentTimeMillis() / 1000}.json")
                            }
                            runCatching { exportLauncher.launch(intent) }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
                    ) {
                        if (isBusy) CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        else Text(stringResource(R.string.export_backup_btn), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }

                    Button(
                        onClick = {
                            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "*/*"
                            }
                            runCatching { importLauncher.launch(intent) }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Card2, contentColor = TextPrimary),
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Text(stringResource(R.string.import_backup_btn), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }

                    statusMessage?.let { msg ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = (if (isError) Bad else Good).copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, (if (isError) Bad else Good).copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = msg,
                                color = if (isError) Bad else Good,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InventoryStatChip(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Card2, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, color = Muted, fontSize = 11.sp)
        Text(value, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

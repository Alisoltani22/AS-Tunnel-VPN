package com.mlmvpn.scanner.ui.tunnel

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.mlmvpn.scanner.AppEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Standalone build: handles Tunnel and App Exclusion rules with strict Iranian detection. */
object TunnelExclusion {
    @Volatile internal var cachedApps: List<AppEntry>? = null

    internal suspend fun preloadInstalledApps(context: Context): List<AppEntry> = withContext(Dispatchers.IO) {
        cachedApps?.let { return@withContext it }
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val loaded = pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { ai ->
                val sys = (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                val installer = runCatching {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                        pm.getInstallSourceInfo(ai.packageName).installingPackageName
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getInstallerPackageName(ai.packageName)
                    }
                }.getOrNull()
                AppEntry(
                    ai.loadLabel(pm).toString(), ai.packageName,
                    runCatching { ai.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
                    sys, installer
                )
            }
            .sortedBy { it.label.lowercase() }
        cachedApps = loaded
        loaded
    }

    fun releaseForOpenVpn(@Suppress("UNUSED_PARAMETER") context: Context) {}

    private val iranianInstallers = setOf(
        "com.farsitel.bazaar",
        "ir.mservices.market",
        "ir.tgbs.android.iranapp",
        "com.iranapps",
        "ir.charkhoneh",
        "ir.myket"
    )

    private val hardBlacklist = listOf(
        "com.google.", "com.android.", "android", "com.miui.", "com.xiaomi.",
        "com.samsung.", "com.sec.", "com.huawei.", "com.honor.", "com.oneplus.",
        "com.oppo.", "com.vivo.", "com.realme.", "org.telegram.", "com.whatsapp",
        "com.instagram.", "com.facebook.", "com.twitter.", "com.x.", "com.zhiliaoapp.",
        "com.spotify.", "com.netflix.", "com.discord", "com.microsoft.", "com.apple.",
        "com.adobe.", "com.brave.", "org.mozilla.", "com.opera.", "org.xbet.",
        "com.supercell.", "com.pubg.", "com.activision.", "com.ea.", "com.ubisoft.",
        "com.valvesoftware.", "com.epicgames.", "com.roblox.", "com.openai.", "com.anthropic.",
        "com.chase.", "com.revolut.", "com.paypal.", "com.wise.", "com.binance.",
        "com.coinbase.", "com.meta.", "com.linkedin.", "com.snapchat.", "com.reddit.",
        "com.twitch.", "com.amazon.", "com.ebay."
    )

    private val exactIranianSignatures = setOf(
        // App Stores & Local Ecosystems
        "com.farsitel.bazaar", "com.sibche", "myket", "bazaar",
        // Iranian Banks, Neobanks & Payment Service Providers (no generic "bank" substring!)
        "com.samanpr.blu", "tejaratbank", "bankmellat", "mellat", "bankmelli", "melli",
        "saderat", "bsi.", "banksepah", "sepah", "pasargad", "bpi.", "sb24", "saman",
        "parsian", "pec.", "keshavarzi", "bki.", "refah", "shahr", "ayandeh", "resalat",
        "wepod", "baam", "bmi.", "behpardakht", "asanpardakht", "sadadpsp", "tosan",
        "shaparak", "780.", "ewano", "pod.", "dotin", "kardix", "up.ir",
        // Ride-Hailing, Maps & Commerce
        "cab.snapp", "snapp", "taxi.tap30", "tap30", "tapsi", "digikala", "torob",
        "divar", "sheypoor", "basalam", "okala", "org.rajman.neshan", "neshan", "balad",
        "alibaba.ir", "flightio", "mrbilit",
        // Messengers, Gov & Media
        "rubika", "rbmain", "eitaa", "bale", "soroush", "shad", "igap",
        "com.aparat", "aparat", "net.telewebion", "telewebion", "filimo",
        "com.shatelland.namava", "namava", "filmnet", "net.melodify",
        "com.farakav", "varzesh3", "anten",
        // Operators & Crypto Exchanges
        "com.myirancell", "irancell", "rightel", "shatel", "mci", "hamrah",
        "market.nobitex", "nobitex", "wallex", "com.tabdeal", "tabdeal", "ramzinex",
        "bitpin", "abantether", "ompfinex", "ghabzino", "sajam", "sakha"
    )

    fun isIranianApp(
        packageName: String,
        label: String = "",
        isSystemApp: Boolean = false,
        installerPkg: String? = null
    ): Boolean {
        if (isSystemApp) return false

        val pkg = packageName.lowercase().trim()

        // Step A: Strict Global Blacklist (NEVER treat foreign/system apps as Iranian)
        if (hardBlacklist.any { pkg.startsWith(it) || pkg.contains(it) }) {
            return false
        }

        // Step B: Installed from a verified Iranian app store (Cafe Bazaar, Myket, Sibche, etc.)
        val installer = installerPkg?.lowercase()?.trim()
        if (!installer.isNullOrEmpty() && (installer in iranianInstallers || installer.startsWith("com.sibche"))) {
            return true
        }

        // Step C: Exhaustive Iranian Package Signatures & .ir namespaces
        if (pkg.startsWith("ir.") || pkg.endsWith(".ir") || pkg.contains(".ir.")) {
            return true
        }
        if (exactIranianSignatures.any { pkg.contains(it) }) return true

        // Step D: Persian Unicode Characters in App Label
        val hasPersianChar = label.any { ch ->
            val code = ch.code
            (code in 0x0600..0x06FF) || code == 0xFB8A
        }

        return hasPersianChar
    }
}

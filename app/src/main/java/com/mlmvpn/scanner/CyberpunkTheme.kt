package com.mlmvpn.scanner

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow

enum class AppThemeColor { CYAN, EMERALD, CRIMSON, VIOLET }

data class AppColorPalette(
    val primaryAccent: Color,
    val secondaryAccent: Color,
    val screenBg: Color,
    val cardSurface: Color,
    val elevatedSurface: Color,
    val subtleBorder: Color,
    val radialGlow: Color,
    val disconnectedRed: Color = Color(0xFFEF4444),
    val connectedGreen: Color = Color(0xFF10B981),
    val textPrimary: Color = Color(0xFFF8FAFC),
    val textSecondary: Color = Color(0xFF94A3B8)
)

val CyanPalette = AppColorPalette(
    primaryAccent = Color(0xFF00E5FF),
    secondaryAccent = Color(0xFF38BDF8),
    screenBg = Color(0xFF040811),
    cardSurface = Color(0xFF0B1523),
    elevatedSurface = Color(0xFF122338),
    subtleBorder = Color(0xFF1A3A57),
    radialGlow = Color(0xFF00E5FF).copy(alpha = 0.28f)
)

val EmeraldPalette = AppColorPalette(
    primaryAccent = Color(0xFF10B981),
    secondaryAccent = Color(0xFF34D399),
    screenBg = Color(0xFF040D0A),
    cardSurface = Color(0xFF0A1B14),
    elevatedSurface = Color(0xFF102A20),
    subtleBorder = Color(0xFF174534),
    radialGlow = Color(0xFF10B981).copy(alpha = 0.28f)
)

val CrimsonPalette = AppColorPalette(
    primaryAccent = Color(0xFFF43F5E),
    secondaryAccent = Color(0xFFFB7185),
    screenBg = Color(0xFF0E0509),
    cardSurface = Color(0xFF1B0C14),
    elevatedSurface = Color(0xFF28121E),
    subtleBorder = Color(0xFF47192C),
    radialGlow = Color(0xFFF43F5E).copy(alpha = 0.28f)
)

val VioletPalette = AppColorPalette(
    primaryAccent = Color(0xFF8B5CF6),
    secondaryAccent = Color(0xFFA78BFA),
    screenBg = Color(0xFF070511),
    cardSurface = Color(0xFF120D24),
    elevatedSurface = Color(0xFF1D1538),
    subtleBorder = Color(0xFF33235C),
    radialGlow = Color(0xFF8B5CF6).copy(alpha = 0.28f)
)

object AppThemeManager {
    val currentTheme = MutableStateFlow(AppThemeColor.CYAN)
    @Volatile private var loaded = false
    
    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        val saved = runCatching {
            context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getString("selected_app_theme_color", "CYAN") ?: "CYAN"
        }.getOrDefault("CYAN")
        currentTheme.value = runCatching { AppThemeColor.valueOf(saved) }.getOrDefault(AppThemeColor.CYAN)
        loaded = true
    }

    @Synchronized
    fun reload(context: Context) {
        loaded = false
        load(context)
    }
    
    fun save(context: Context, theme: AppThemeColor) {
        currentTheme.value = theme
        loaded = true
        runCatching {
            context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString("selected_app_theme_color", theme.name).apply()
        }
    }
    
    fun getPalette(theme: AppThemeColor): AppColorPalette = when (theme) {
        AppThemeColor.CYAN -> CyanPalette
        AppThemeColor.EMERALD -> EmeraldPalette
        AppThemeColor.CRIMSON -> CrimsonPalette
        AppThemeColor.VIOLET -> VioletPalette
    }
}

val LocalAppPalette = androidx.compose.runtime.compositionLocalOf { CyanPalette }

@androidx.compose.runtime.Composable
fun animateAppPalette(target: AppColorPalette): AppColorPalette {
    val spec = androidx.compose.animation.core.tween<Color>(durationMillis = 300)
    return AppColorPalette(
        primaryAccent = androidx.compose.animation.animateColorAsState(target.primaryAccent, spec, label="").value,
        secondaryAccent = androidx.compose.animation.animateColorAsState(target.secondaryAccent, spec, label="").value,
        screenBg = androidx.compose.animation.animateColorAsState(target.screenBg, spec, label="").value,
        cardSurface = androidx.compose.animation.animateColorAsState(target.cardSurface, spec, label="").value,
        elevatedSurface = androidx.compose.animation.animateColorAsState(target.elevatedSurface, spec, label="").value,
        subtleBorder = androidx.compose.animation.animateColorAsState(target.subtleBorder, spec, label="").value,
        radialGlow = androidx.compose.animation.animateColorAsState(target.radialGlow, spec, label="").value,
        disconnectedRed = androidx.compose.animation.animateColorAsState(target.disconnectedRed, spec, label="").value,
        connectedGreen = androidx.compose.animation.animateColorAsState(target.connectedGreen, spec, label="").value,
        textPrimary = androidx.compose.animation.animateColorAsState(target.textPrimary, spec, label="").value,
        textSecondary = androidx.compose.animation.animateColorAsState(target.textSecondary, spec, label="").value
    )
}

// Keep for legacy mappings until fully replaced
object CyberColors {
    // Permanent Titanium Sapphire Dark Theme Palette
    val BackgroundDeep = Color(0xFF070B14)
    val CardBackgroundDeep = Color(0xFF101726)
    val CardSurfaceDeep = Color(0xFF101726)
    val SubCardSurfaceDeep = Color(0xFF182235)
    val BorderDarkDeep = Color(0xFF1E2F48)

    // Accents
    val SapphireBlue = Color(0xFF0EA5E9)
    val SapphireLight = Color(0xFF38BDF8)
    val ElectricEmerald = Color(0xFF10B981)
    val AmberGold = Color(0xFFF59E0B)
    val ConnectOrange = Color(0xFFEA580C)
    val CoralCrimson = Color(0xFFF43F5E)
    val RubyRoseDark = Color(0xFFBE123C)
    val ButtonDark = Color(0xFF1E1938)
    val ConnectedCyan = Color(0xFF0EA5E9)

    // Text Colors (High-Contrast Guaranteed)
    val CrispPureWhite = Color(0xFFF8FAFC)
    val SilverSlate = Color(0xFF94A3B8)

    // Static Theme Getters
    val BackgroundGradientStart get() = BackgroundDeep
    val BackgroundGradientMid get() = Color(0xFF0C1322)
    val BackgroundGradientEnd get() = BackgroundDeep
    val Background get() = BackgroundDeep

    val CardBackground get() = CardBackgroundDeep
    val CardSurface get() = CardSurfaceDeep
    val SubCardSurface get() = SubCardSurfaceDeep

    val CyberCyan get() = SapphireLight
    val ElectricIndigo get() = SapphireBlue
    val ElectricPurple get() = SapphireBlue
    val ElectricCyan get() = SapphireLight
    val ElectricBlue get() = SapphireBlue
    val ConnectedGreen get() = ElectricEmerald

    val TextPrimary get() = CrispPureWhite
    val TextSecondary get() = SilverSlate

    val BorderDark get() = BorderDarkDeep
    val BorderPurple get() = BorderDarkDeep
    val TacticalAmber get() = AmberGold
    val DisconnectedRed get() = CoralCrimson
}

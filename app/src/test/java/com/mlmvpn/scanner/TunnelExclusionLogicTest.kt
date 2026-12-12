package com.mlmvpn.scanner

import com.mlmvpn.scanner.ui.tunnel.TunnelExclusion
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelExclusionLogicTest {

    @Test
    fun detectsIranianStoresAndNamespaces() {
        assertTrue(TunnelExclusion.isIranianApp("com.example.someapp", "Some App", false, "com.farsitel.bazaar"))
        assertTrue(TunnelExclusion.isIranianApp("com.example.someapp", "Some App", false, "ir.myket"))
        assertTrue(TunnelExclusion.isIranianApp("ir.divar.app", "Divar", false, null))
        assertTrue(TunnelExclusion.isIranianApp("com.samanpr.blu", "Blu", false, "com.android.vending"))
        assertTrue(TunnelExclusion.isIranianApp("cab.snapp.passenger", "Snapp", false, null))
        assertTrue(TunnelExclusion.isIranianApp("com.custom.app", "اسنپ", false, null))
    }

    @Test
    fun avoidsFalsePositivesOnForeignBanksAndGlobalApps() {
        assertFalse(TunnelExclusion.isIranianApp("com.chase.sig.android", "Chase Bank", false, "com.android.vending"))
        assertFalse(TunnelExclusion.isIranianApp("com.revolut.revolut", "Revolut Bank", false, "com.android.vending"))
        assertFalse(TunnelExclusion.isIranianApp("com.example.foreignbank", "My Foreign Bank", false, "com.android.vending"))
        assertFalse(TunnelExclusion.isIranianApp("org.telegram.messenger", "Telegram", false, "com.farsitel.bazaar"))
        assertFalse(TunnelExclusion.isIranianApp("com.google.android.gms", "Google Play Services", false, null))
        assertFalse(TunnelExclusion.isIranianApp("ir.divar.system", "System App", isSystemApp = true, installerPkg = "com.farsitel.bazaar"))
    }
}

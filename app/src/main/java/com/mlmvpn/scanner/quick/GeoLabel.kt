package com.mlmvpn.scanner.quick

import java.util.Locale

object GeoLabel {
    data class Country(val code: String, val flag: String, val name: String)

    private val aliases = mapOf(
        "czech republic" to "CZ", "uk" to "GB", "united kingdom" to "GB", "usa" to "US",
        "united states" to "US", "south korea" to "KR", "korea" to "KR", "hong kong" to "HK",
        "uae" to "AE", "united arab emirates" to "AE", "russia" to "RU", "turkey" to "TR",
        "turkiye" to "TR", "taiwan" to "TW", "vietnam" to "VN", "netherlands" to "NL",
    )
    private val byName: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        for (code in Locale.getISOCountries()) {
            m[Locale("", code).getDisplayCountry(Locale.ENGLISH).lowercase(Locale.ENGLISH)] = code
        }
        m.putAll(aliases)
        m
    }

    private fun flag(code: String): String =
        code.uppercase(Locale.US).map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

    fun countryFromCode(code: String, locale: Locale): Country? {
        val c = code.uppercase(Locale.US)
        if (c.length != 2 || c !in Locale.getISOCountries()) return null
        return Country(c, flag(c), Locale("", c).getDisplayCountry(locale).ifBlank { c })
    }

    fun countryFromText(texts: List<String>, locale: Locale): Country? {
        for (t in texts) {
            val s = t.lowercase(Locale.ENGLISH).trim()
            // Longest name first, so "united states" wins over a shorter accidental match.
            val hit = byName.entries.filter { s == it.key || s.startsWith(it.key + " ") || s.contains(it.key) }
                .maxByOrNull { it.key.length }
            if (hit != null) return countryFromCode(hit.value, locale)
        }
        return null
    }
}

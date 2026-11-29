package com.haishinkit.app

import android.content.res.AssetManager

internal data class LicenseEntry(val title: String, val path: String)

internal fun loadLicenseCatalog(assets: AssetManager): List<LicenseEntry> {
    val entries = mutableListOf<LicenseEntry>()
    for (directory in listOf("licenses", "libdatachannel", "libsrt")) {
        for (file in assets.list(directory).orEmpty()) {
            if (directory == "licenses" || file.startsWith("LICENSE") || file == "NOTICE") {
                val path = "$directory/$file"
                val title = when (file) {
                    "8-bit-cat.txt" -> "8-bit Cat — Yaamin Mohamed"
                    "haishinkit.txt" -> "HaishinKit"
                    "lottie-android.txt" -> "Lottie for Android"
                    else -> if (directory == "licenses") file.removeSuffix(".txt") else "${file.removePrefix("LICENSE-")} ($directory)"
                }
                entries += LicenseEntry(title, path)
            }
        }
    }
    return entries.sortedBy { it.title.lowercase() }
}

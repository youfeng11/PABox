package com.youfeng.pabox.steam.runtime

import android.content.Context
import android.icu.util.ULocale
import android.util.Log
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Locale
import java.util.Properties

/** Supplies glibc locale data and Steam's language argument for the current Android locale. */
class SteamContainerLocale private constructor(
    @JvmField val lang: String,
    @JvmField val messages: String,
    @JvmField val steamLanguage: String
) {
    companion object {
        private val CATEGORIES = listOf(
            "LC_ADDRESS", "LC_COLLATE", "LC_CTYPE", "LC_IDENTIFICATION",
            "LC_MEASUREMENT", "LC_MESSAGES/SYS_LC_MESSAGES", "LC_MONETARY",
            "LC_NAME", "LC_NUMERIC", "LC_PAPER", "LC_TELEPHONE", "LC_TIME"
        )

        @JvmStatic
        @Synchronized
        fun prepare(context: Context, runtime: Path, device: Locale): SteamContainerLocale {
            val requested = ULocale.createCanonical(ULocale.forLocale(device).name)
            val likely = ULocale.addLikelySubtags(requested)
            val language = likely.language
            val region = likely.country
            val traditional = likely.script == "Hant"
            var regional = "${language}_$region"
            var fallback = regional
            if (language == "zh") {
                fallback = if (traditional) "zh_TW" else "zh_CN"
                val compatibleRegion = if (traditional) region == "HK" || region == "TW"
                else region == "CN" || region == "SG"
                if (!compatibleRegion) regional = fallback
            } else if (regional == "es_419") {
                regional = "es_MX"
                fallback = "es_ES"
            }
            val steamLanguage = steamLanguage(language, region, traditional)
            val messages = "$regional:$language"

            try {
                val source = context.assets.open("steam-locales-v1.tar.xz")
                TarArchiveInputStream(XZInputStream(source)).use { archive ->
                    if (archive.nextEntry?.name != "index") throw IOException("Missing locale index")
                    val profiles = Properties().apply { load(archive) }
                    val selected = when {
                        profiles.containsKey(regional) -> regional
                        profiles.containsKey(fallback) -> fallback
                        else -> profiles.stringPropertyNames().asSequence()
                            .filter { it.startsWith(language + "_") }
                            .minOrNull() ?: "en_US"
                    }
                    if (selected != "en_US") {
                        val directory = runtime.resolve("device-locales-v1").resolve("$selected.utf8")
                        if (!Files.isRegularFile(directory.resolve(".complete"))) {
                            extract(archive, directory, profiles.getProperty(selected))
                        }
                    }
                    return SteamContainerLocale("$selected.UTF-8", messages, steamLanguage)
                }
            } catch (failure: IOException) {
                Log.w("SteamDesktop", "Could not prepare the device locale", failure)
                return SteamContainerLocale("en_US.UTF-8", messages, steamLanguage)
            }
        }

        private fun extract(archive: TarArchiveInputStream, directory: Path, profile: String) {
            val digests = profile.split(' ').dropLastWhile(String::isEmpty)
            if (digests.size != CATEGORIES.size) throw IOException("Invalid locale profile")
            val pending = digests.zip(CATEGORIES).associateTo(mutableMapOf()) { (digest, category) ->
                digest to directory.resolve(category)
            }
            while (pending.isNotEmpty()) {
                val entry = archive.nextEntry ?: break
                val destination = pending.remove(entry.name) ?: continue
                Files.createDirectories(destination.parent)
                Files.copy(archive, destination, REPLACE_EXISTING)
            }
            if (pending.isNotEmpty()) throw IOException("Incomplete locale profile")
            Files.createFile(directory.resolve(".complete"))
        }

        private fun steamLanguage(language: String, region: String, traditional: Boolean) = when (language) {
            "bg" -> "bulgarian"
            "cs" -> "czech"
            "da" -> "danish"
            "de" -> "german"
            "el" -> "greek"
            "en" -> "english"
            "es" -> if (region == "ES") "spanish" else "latam"
            "fi" -> "finnish"
            "fr" -> "french"
            "hu" -> "hungarian"
            "id" -> "indonesian"
            "it" -> "italian"
            "ja" -> "japanese"
            "ko" -> "koreana"
            "ms" -> "malay"
            "nb", "nn", "no" -> "norwegian"
            "nl" -> "dutch"
            "pl" -> "polish"
            "pt" -> if (region == "BR") "brazilian" else "portuguese"
            "ro" -> "romanian"
            "ru" -> "russian"
            "sv" -> "swedish"
            "th" -> "thai"
            "tr" -> "turkish"
            "uk" -> "ukrainian"
            "vi" -> "vietnamese"
            "zh" -> if (traditional) "tchinese" else "schinese"
            else -> ""
        }
    }
}

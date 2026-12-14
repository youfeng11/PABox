package com.youfeng.pabox.game

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW

/** SteamContainerLocale already resolves the device language, script and region, even offline. */
internal object GameLanguage {
    fun fromSteamLanguage(language: String): String = when (language) {
        "schinese" -> "simplifiedchinese"
        "tchinese" -> "traditionalchinese"
        "koreana" -> "korean"
        "brazilian" -> "portuguese-brazil"
        "latam" -> "spanish"
        "bulgarian", "czech", "danish", "dutch", "finnish", "french", "german", "greek",
        "hungarian", "italian", "japanese", "norwegian", "polish", "portuguese", "romanian",
        "russian", "spanish", "swedish", "thai", "turkish", "ukrainian" -> language
        else -> "english"
    }

    fun initialize(profile: Path, steamLanguage: String) {
        val preferences = profile.resolve("preferences.txt")
        val launcher = profile.resolve("settings.txt")
        // Never replace user preferences, including a single file imported before first play.
        if (!Files.notExists(preferences, NOFOLLOW_LINKS) || !Files.notExists(launcher, NOFOLLOW_LINKS)) return
        val language = fromSteamLanguage(steamLanguage)
        Files.createDirectories(profile)
        Files.write(preferences, "Language $language\n".toByteArray(), CREATE_NEW)
        // The game reads System.language after preferences.txt.
        Files.write(launcher, "{\"System\":{\"language\":\"$language\"}}\n".toByteArray(), CREATE_NEW)
    }
}

package com.youfeng.pabox.game

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class GameLanguageTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun mapsGameLanguageNamesAndFallsBackToEnglish() {
        val names = mapOf(
            "schinese" to "simplifiedchinese", "tchinese" to "traditionalchinese",
            "koreana" to "korean", "brazilian" to "portuguese-brazil", "latam" to "spanish",
            "japanese" to "japanese", "english" to "english", "vietnamese" to "english", "" to "english",
        )
        for ((locale, expected) in names) assertEquals(expected, GameLanguage.fromSteamLanguage(locale))
    }

    @Test fun onlySeedsAFreshProfile() {
        val profile = temp.root.toPath().resolve(".Prison Architect")
        GameLanguage.initialize(profile, "schinese")
        val prefs = profile.resolve("preferences.txt").toFile()
        val json = profile.resolve("settings.txt").toFile()
        assertEquals("Language simplifiedchinese", prefs.readText().trim())
        assertEquals("simplifiedchinese", JsonParser.parseString(json.readText()).asJsonObject
            .getAsJsonObject("System").get("language").asString)
        prefs.writeText("Language japanese\nScreenW 1280")
        json.writeText("""{"System":{"language":"japanese"}}""")
        GameLanguage.initialize(profile, "tchinese")
        assertEquals("Language japanese\nScreenW 1280", prefs.readText())
        assertEquals("""{"System":{"language":"japanese"}}""", json.readText())
    }

    @Test fun respectsEitherImportedFile() {
        for (name in listOf("preferences.txt", "settings.txt")) {
            val dir = temp.newFolder().toPath()
            Files.write(dir.resolve(name), "existing".toByteArray())
            GameLanguage.initialize(dir, "schinese")
            assertEquals(listOf(name), dir.toFile().list()!!.toList())
            assertEquals("existing", dir.resolve(name).toFile().readText())
        }
    }
}

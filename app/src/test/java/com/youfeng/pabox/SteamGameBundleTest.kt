package com.youfeng.pabox

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.util.function.BooleanSupplier
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SteamGameBundleTest {
    @get:Rule val folder = TemporaryFolder()
    private val keepGoing = BooleanSupplier { false }
    private fun target() = folder.root.toPath().resolve("common/Prison Architect")
    private fun assets(entries: Map<String, ByteArray>, count: Int = entries.size): (String) -> ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry()
            }
        }
        val index = "version=1\nfiles=$count\nbytes=${entries.values.sumOf { it.size.toLong() }}\nexecutables=PrisonArchitect.x86_64\n"
        return { name ->
            ByteArrayInputStream(when (name) {
                "steam-game/index.properties" -> index.toByteArray()
                "steam-game/game.zip.part" -> bytes.toByteArray()
                else -> throw FileNotFoundException(name)
            })
        }
    }
    private fun game() = linkedMapOf("PrisonArchitect.x86_64" to byteArrayOf(127, 69, 76, 70), "main.dat" to "data".toByteArray())

    @Test fun publishesCompleteFilesWithoutRegisteringSteamInstallation() {
        val target = target()
        assertTrue(SteamGameBundle.stage(target, assets(game()), keepGoing))
        assertArrayEquals("data".toByteArray(), Files.readAllBytes(target.resolve("main.dat")))
        assertTrue(Files.isExecutable(target.resolve("PrisonArchitect.x86_64")))
        assertFalse(Files.exists(target.parent.parent.resolve("appmanifest_233450.acf")))
        assertFalse(Files.exists(target.parent.resolve(".pabox-game-bundle")))
    }

    @Test fun preservesExistingSteamFilesWithoutReadingBundle() {
        val target = target()
        Files.createDirectories(target)
        Files.write(target.resolve("main.dat"), byteArrayOf(42))
        assertFalse(SteamGameBundle.stage(target, { error("Must not read assets") }, keepGoing))
        assertArrayEquals(byteArrayOf(42), Files.readAllBytes(target.resolve("main.dat")))
    }

    @Test fun ordinaryBuildHasNoBundle() {
        assertFalse(SteamGameBundle.stage(target(), { throw FileNotFoundException(it) }, keepGoing))
        assertFalse(Files.exists(target()))
    }

    @Test fun rejectsTraversalAndRemovesPartialFiles() {
        val entries = game().apply { put("../escape.dat", byteArrayOf(1)) }
        assertThrows(IOException::class.java) { SteamGameBundle.stage(target(), assets(entries), keepGoing) }
        assertFalse(Files.exists(target()))
        assertFalse(Files.exists(target().parent.resolve("escape.dat")))
        assertFalse(Files.exists(target().parent.resolve(".pabox-game-bundle")))
    }

    @Test fun incompleteBundleIsNeverPublished() {
        assertThrows(IOException::class.java) { SteamGameBundle.stage(target(), assets(game(), 3), keepGoing) }
        assertFalse(Files.exists(target()))
        assertFalse(Files.exists(target().parent.resolve(".pabox-game-bundle")))
    }

    @Test fun cancelledExtractionCanRestart() {
        var checks = 0
        assertThrows(IOException::class.java) {
            SteamGameBundle.stage(target(), assets(game()), BooleanSupplier { ++checks >= 3 })
        }
        assertFalse(Files.exists(target()))
        assertTrue(SteamGameBundle.stage(target(), assets(game()), keepGoing))
    }

    @Test fun importsRealBuildAssetsWhenProvided() {
        val assets = System.getenv("PABOX_TEST_GAME_ASSETS")
        assumeTrue("Optional local bundle integration test", assets != null)
        val root = Paths.get(assets!!)
        assertTrue(SteamGameBundle.stage(target(), { Files.newInputStream(root.resolve(it)) }, keepGoing))
        assertTrue(Files.size(target().resolve("main.dat")) > 0)
        assertTrue(Files.isExecutable(target().resolve("PrisonArchitect.x86_64")))
    }
}

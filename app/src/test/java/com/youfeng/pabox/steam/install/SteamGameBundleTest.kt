package com.youfeng.pabox.steam.install

import com.github.luben.zstd.ZstdOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.util.function.BooleanSupplier

class SteamGameBundleTest {
    @get:Rule val folder = TemporaryFolder()
    private val keepGoing = BooleanSupplier { false }
    private fun target() = folder.root.toPath().resolve("common/Prison Architect")
    private fun assets(entries: Map<String, ByteArray>, count: Int = entries.size): (String) -> ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(ZstdOutputStream(bytes, 3).setChecksum(true)).use { tar ->
            entries.forEach { (name, data) ->
                val entry = TarArchiveEntry(name).apply {
                    size = data.size.toLong()
                    mode = if (name == "PrisonArchitect.x86_64") 493 else 420
                }
                tar.putArchiveEntry(entry); tar.write(data); tar.closeArchiveEntry()
            }
        }
        val index = "version=2\ncompression=zstd\nfiles=$count\nbytes=${entries.values.sumOf { it.size.toLong() }}\n"
        return { name ->
            ByteArrayInputStream(when (name) {
                "steam-game/index.properties" -> index.toByteArray()
                "steam-game/game.tar.zst.part" -> bytes.toByteArray()
                else -> throw FileNotFoundException(name)
            })
        }
    }
    private fun game() = completeGameFiles().toMutableMap()

    @Test fun rejectsMissingLibraryEvenWithConsistentArchiveCounts() {
        val files = game().apply { remove("lib64/libsndio.so.6.1") }
        assertThrows(IOException::class.java) { SteamGameBundle.stage(target(), assets(files), keepGoing) }
        assertFalse(Files.exists(target()))
    }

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

    @Test fun cancelsInsideLargeEntryAndRestartsWithExactContents() {
        val data = ByteArray(2 * 1024 * 1024 + 7) { (it * 31).toByte() }
        val files = linkedMapOf("main.dat" to data)
        files.putAll(game() - "main.dat")
        val open = assets(files)
        val staging = target().parent.resolve(".pabox-game-bundle")
        var interrupted = false
        assertThrows(IOException::class.java) {
            SteamGameBundle.stage(target(), open, BooleanSupplier {
                val partial = staging.resolve("main.dat")
                interrupted = Files.exists(partial) && Files.size(partial) in 1L until data.size.toLong()
                interrupted
            })
        }
        assertTrue(interrupted)
        assertFalse(Files.exists(staging))
        assertFalse(Files.exists(target()))
        assertTrue(SteamGameBundle.stage(target(), open, keepGoing))
        assertArrayEquals(data, Files.readAllBytes(target().resolve("main.dat")))
    }

    @Test fun cancelledExtractionCanRestart() {
        var checks = 0
        assertThrows(IOException::class.java) {
            SteamGameBundle.stage(target(), assets(game()), BooleanSupplier { ++checks >= 3 })
        }
        assertFalse(Files.exists(target()))
        assertTrue(SteamGameBundle.stage(target(), assets(game()), keepGoing))
    }

    @Test fun damagedZstdChecksumDoesNotPublishFiles() {
        val open = assets(game())
        val encoded = open("steam-game/game.tar.zst.part").readBytes()
        encoded[encoded.lastIndex] = (encoded.last().toInt() xor 1).toByte()
        assertThrows(IOException::class.java) {
            SteamGameBundle.stage(target(), { name ->
                if (name.endsWith("game.tar.zst.part")) ByteArrayInputStream(encoded) else open(name)
            }, keepGoing)
        }
        assertFalse(Files.exists(target()))
    }

    @Test fun truncatedZstdFooterDoesNotPublishFiles() {
        val open = assets(game())
        val encoded = open("steam-game/game.tar.zst.part").readBytes().dropLast(4).toByteArray()
        assertThrows(IOException::class.java) {
            SteamGameBundle.stage(target(), { name ->
                if (name.endsWith("game.tar.zst.part")) ByteArrayInputStream(encoded) else open(name)
            }, keepGoing)
        }
        assertFalse(Files.exists(target()))
    }

    @Test fun oldZipFormatIsNotRead() {
        assertThrows(IOException::class.java) {
            SteamGameBundle.stage(target(), { name ->
                assertEquals("steam-game/index.properties", name)
                ByteArrayInputStream("version=1\nfiles=2\nbytes=8\n".toByteArray())
            }, keepGoing)
        }
        assertFalse(Files.exists(target()))
    }

    @Test fun symbolicLinksAreRejected() {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(ZstdOutputStream(bytes, 3).setChecksum(true)).use { tar ->
            val entry = TarArchiveEntry("alias", TarConstants.LF_SYMLINK).apply { linkName = "../outside" }
            tar.putArchiveEntry(entry); tar.closeArchiveEntry()
        }
        assertThrows(IOException::class.java) {
            SteamGameBundle.stage(target(), { name ->
                ByteArrayInputStream(if (name.endsWith("index.properties")) "version=2\ncompression=zstd\nfiles=1\nbytes=1\n".toByteArray() else bytes.toByteArray())
            }, keepGoing)
        }
        assertFalse(Files.exists(target()))
    }

    private fun prebuilt(entries: Map<String, ByteArray>): (String) -> ByteArrayInputStream {
        val open = assets(entries)
        return { name ->
            if (name.endsWith("index.properties")) ByteArrayInputStream("version=3\ncompression=zstd\n".toByteArray())
            else open(name)
        }
    }

    @Test fun prebuiltInstallsOnlyGameFilesFromOneRoot() {
        val entries = game().mapKeys { "Game/" + it.key } + ("Game/Launcher/extra" to byteArrayOf(1))
        assertTrue(SteamGameBundle.stage(target(), prebuilt(entries), keepGoing))
        assertTrue(Files.isExecutable(target().resolve("PrisonArchitect.x86_64")))
        assertFalse(Files.exists(target().resolve("Launcher")))
    }

    @Test fun prebuiltRejectsMixedRootsMissingFilesAndTraversal() {
        for (entries in listOf(
            game() + ("Game/main.dat" to byteArrayOf(1)),
            game() - "main.dat",
            game() + ("../outside" to byteArrayOf(1)),
        )) {
            assertThrows(IOException::class.java) { SteamGameBundle.stage(target(), prebuilt(entries), keepGoing) }
            assertFalse(Files.exists(target()))
        }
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

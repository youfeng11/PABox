package com.youfeng.pabox.documents

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files

class GameDocumentsTest {
    @get:Rule val folder = TemporaryFolder()
    private val game = "game/Prison Architect"

    @Test fun importsSurviveRuntimePublicationAndBothTreesAreWritable() {
        val stage = folder.newFolder("stage").toPath()
        val before = GameDocuments(stage)
        assertEquals(listOf("Prison Architect", "workshop"), before.children("game").map { it.name })
        assertFalse(Files.exists(stage.resolve("profile")))
        val settings = before.create(game, "preferences.txt", false)
        val mod = before.create("game/workshop", "123", true)
        val item = before.create(mod, "模组.txt", false)
        val runtime = Files.move(stage, stage.resolveSibling("runtime"))
        val docs = GameDocuments(runtime)
        assertEquals(runtime.resolve("profile/.Prison Architect/preferences.txt"), docs.entry(settings).path)
        assertEquals(runtime.resolve("profile/Steam/steamapps/workshop/content/233450/123/模组.txt"), docs.entry(item).path)
        assertEquals("$game/preferences (1).txt", docs.create(game, "preferences.txt", false))
        val renamed = docs.rename(item, "新名称.txt")
        assertEquals(renamed, docs.children(mod).single().id)
        docs.delete(mod)
        assertTrue(docs.children("game/workshop").isEmpty())
    }

    @Test fun fixedFoldersAndOtherProfileFilesAreProtected() {
        val docs = GameDocuments(folder.root.toPath())
        for (id in listOf("game", game, "game/workshop")) {
            assertThrows(FileNotFoundException::class.java) { docs.delete(id) }
            assertThrows(FileNotFoundException::class.java) { docs.rename(id, "another") }
        }
        for (name in listOf("", "..", ".", "../Steam", "a/b", "a\\b", "a\u0000b")) {
            assertThrows(FileNotFoundException::class.java) { docs.create(game, name, false) }
            assertThrows(FileNotFoundException::class.java) { docs.entry("$game/$name") }
        }
        assertThrows(FileNotFoundException::class.java) { docs.entry("game/Steam") }
        val a = docs.create(game, "first", false)
        docs.create(game, "second", false)
        assertThrows(IOException::class.java) { docs.rename(a, "second") }
    }

    @Test fun ignoresLinksAtEveryLevelAndDeletesOnlyTheRequestedTree() {
        val root = folder.newFolder("runtime").toPath()
        val docs = GameDocuments(root)
        val mods = docs.create(game, "mods", true)
        val outside = folder.newFolder("other").toPath()
        val saved = Files.createFile(outside.resolve("keep"))
        Files.createSymbolicLink(docs.entry(mods).path!!.resolve("link"), outside)
        assertTrue(docs.children(mods).isEmpty())
        assertThrows(FileNotFoundException::class.java) { docs.entry("$mods/link/keep") }
        docs.delete(mods)
        assertTrue(Files.exists(saved))
        Files.createSymbolicLink(root.resolve("profile/Steam"), outside)
        assertThrows(FileNotFoundException::class.java) { docs.create("game/workshop", "item", false) }
        assertEquals(game, docs.children("game").single().id)
    }
}

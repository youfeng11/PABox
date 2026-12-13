package com.youfeng.pabox.steam

import com.youfeng.pabox.steam.SteamDesktopSession.Mode
import com.youfeng.pabox.steam.account.SteamAccountState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class SessionCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun releasesOnlyTheFinishedSession() {
        val cache = temporary.root.toPath()
        val finished = SessionCache.create(cache)
        val other = SessionCache.create(cache)
        Files.createFile(Files.createDirectories(finished.resolve("shm")).resolve("buffer"))
        SessionCache.release(finished)
        SessionCache.release(finished)
        assertFalse(Files.exists(finished))
        assertTrue(Files.isDirectory(other))
    }

    @Test fun orphanCleanupKeepsUnrelatedDirectoriesAndNeverFollowsLinks() {
        val cache = temporary.root.toPath()
        val old = Files.createDirectory(cache.resolve("pa7239975935828178777"))
        Files.createFile(old.resolve("start.sh"))
        Files.createDirectory(old.resolve(".X11-unix"))
        Files.createDirectory(old.resolve("framebuffer"))
        val stale = SessionCache.create(cache)
        val profile = Files.createDirectory(cache.resolve("pa123"))
        val saved = Files.createFile(profile.resolve("save.prison"))
        Files.createSymbolicLink(stale.resolve("profile"), profile)
        Files.createSymbolicLink(cache.resolve("pa234"), profile)
        val patches = Files.createDirectory(cache.resolve("game-patches"))
        SessionCache.reap(cache)
        assertTrue(Files.exists(saved))
        assertTrue(Files.isSymbolicLink(cache.resolve("pa234")))
        assertTrue(Files.isDirectory(patches))
        assertFalse(Files.exists(old))
        assertFalse(Files.exists(stale))
    }

    @Test fun signedOutOverridesRememberedLoginOnlyForPlay() {
        val stopped = SteamAccountState.STOPPED
        val out = SteamAccountState.SIGNED_OUT
        val noRead = { error("Unexpected profile access") }
        assertFalse(Mode.GAME.selectClient(out, stopped, noRead))
        assertFalse(Mode.GAME.selectClient(stopped, out, noRead))
        assertTrue(Mode.GAME.selectClient(stopped, SteamAccountState.READY, noRead))
        assertTrue(Mode.ACCOUNT.selectClient(out, stopped, noRead))
        assertTrue(Mode.INSTALL.selectClient(out, stopped, noRead))
    }

    @Test fun desktopReuseRequiresAMatchingBackend() {
        assertFalse(Mode.ACCOUNT.acceptsSession(false, SteamAccountState.SIGNED_OUT))
        assertFalse(Mode.WORKSHOP.acceptsSession(false, SteamAccountState.READY))
        assertFalse(Mode.INSTALL.acceptsSession(false, SteamAccountState.READY))
        assertFalse(Mode.GAME.acceptsSession(true, SteamAccountState.SIGNED_OUT))
        assertTrue(Mode.GAME.acceptsSession(false, SteamAccountState.STOPPED))
        assertTrue(Mode.GAME.acceptsSession(true, SteamAccountState.CONNECTING))
        assertTrue(Mode.GAME.acceptsSession(true, SteamAccountState.READY))
        assertTrue(Mode.GAME.acceptsSession(true, SteamAccountState.OFFLINE))
    }
}

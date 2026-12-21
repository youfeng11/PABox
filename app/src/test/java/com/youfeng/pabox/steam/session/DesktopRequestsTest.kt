package com.youfeng.pabox.steam.session

import com.youfeng.pabox.domain.launch.CloudState
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.steam.SteamClientPage
import org.junit.Assert.*
import org.junit.Test

class DesktopRequestsTest {
    @Test fun signingInReturnsOnceOnlyAfterAdmission() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.ACCOUNT, SteamAccountState.SIGNED_OUT)
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("idle", SteamAccountState.SIGNED_OUT))
        for (status in listOf(SteamAccountState.CONNECTING, SteamAccountState.VERIFYING,
                SteamAccountState.REJECTED, SteamAccountState.VERIFY_FAILED)) {
            assertNull(queue.observe("account", status))
            assertEquals(SteamClientPage.ACCOUNT, queue.route.client)
        }
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
        assertNull(queue.route.client)
        assertNull(queue.observe("account", SteamAccountState.READY))
        assertFalse(queue.awaitingLaunch)
    }

    @Test fun accountManagementStaysOpenUntilAnotherLogin() {
        val queue = DesktopRequests()
        queue.request(DesktopMode.ACCOUNT, SteamAccountState.READY)
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("account", SteamAccountState.READY))
        assertNull(queue.observe("account", SteamAccountState.READY))
        assertNull(queue.observe("account", SteamAccountState.SIGNED_OUT))
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
    }

    @Test fun cancellingLoginPreventsLateReturn() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.ACCOUNT)
        queue.closeClient()
        assertNull(queue.observe("account", SteamAccountState.READY))
    }

    @Test fun coldClientStartsOpenOnlyTheRequestedPageOnce() {
        for ((mode, page) in listOf(DesktopMode.ACCOUNT to SteamClientPage.ACCOUNT, DesktopMode.WORKSHOP to SteamClientPage.WORKSHOP)) {
            val queue = DesktopRequests()
            queue.start(mode, SteamAccountState.READY)
            assertNull(queue.observe("extracting", SteamAccountState.READY))
            assertEquals(DesktopCommand.Open(page), queue.observe("idle", SteamAccountState.READY))
            assertNull(queue.observe("idle", SteamAccountState.READY))
            assertNull(queue.observe(page.phase, SteamAccountState.READY))
        }
    }

    @Test fun accountSwitchRevokesWorkshopAndARecheckDoesNotReplayTheRequest() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.WORKSHOP)
        assertNull(queue.observe("idle", SteamAccountState.REJECTED))
        assertEquals("account-rejected", queue.route.admissionPhase(SteamAccountState.REJECTED))
        assertNull(queue.observe("idle", SteamAccountState.VERIFYING))
        assertEquals(DesktopCommand.Open(SteamClientPage.WORKSHOP), queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("workshop", SteamAccountState.READY))
        assertEquals("account-required", queue.route.admissionPhase(SteamAccountState.SIGNED_OUT))
        queue.request(DesktopMode.ACCOUNT)
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("workshop", SteamAccountState.SIGNED_OUT))
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
    }

    @Test fun launchIsConsumedOnceAndClosingTheInGameWorkshopReturnsToGame() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.GAME)
        assertNull(queue.observe("extracting", SteamAccountState.STARTING))
        assertEquals(DesktopCommand.Launch(SteamAccountState.SIGNED_OUT), queue.observe("idle", SteamAccountState.SIGNED_OUT))
        assertNull(queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("game", SteamAccountState.READY))
        val url = "https://steamcommunity.com/workshop/browse?appid=233450&requiredtags%5B%5D=translation"
        queue.workshopFromGame(url)
        assertNull(queue.observe("game", SteamAccountState.STARTING))
        assertEquals(DesktopCommand.Open(SteamClientPage.WORKSHOP, url), queue.observe("game", SteamAccountState.READY))
        assertNull(queue.observe("game", SteamAccountState.READY))
        assertTrue(queue.closeClient())
        assertNull(queue.route.client)
        assertEquals(DesktopCommand.ReturnHome, queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("idle", SteamAccountState.READY))
    }

    @Test fun accountNavigationReplacesAPendingLaunchAndRetryStartsOnce() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.GAME)
        queue.request(DesktopMode.ACCOUNT)
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("idle", SteamAccountState.SIGNED_OUT))
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
        queue.request(DesktopMode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("account", SteamAccountState.READY))
        assertNull(queue.observe("account-required", SteamAccountState.VERIFY_FAILED))
        queue.request(DesktopMode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("account-required", SteamAccountState.READY))
    }

    @Test fun automaticLoginWaitsForSteamAndCloudThenStartsExactlyOnce() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.GAME)
        for (state in listOf(SteamAccountState.STARTING, SteamAccountState.CONNECTING, SteamAccountState.VERIFYING)) {
            assertNull(queue.observe("idle", state))
        }
        assertNull(queue.observe("idle", SteamAccountState.READY, CloudState.DOWNLOADING))
        assertEquals("syncing-saves", queue.route.waiting)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("idle", SteamAccountState.READY))
    }

    @Test fun leavingWhileWaitingCancelsLaunchAndRejectedAccountsCannotSilentlyFallBack() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.GAME)
        assertNull(queue.observe("idle", SteamAccountState.REJECTED))
        assertNull(queue.observe("idle", SteamAccountState.VERIFY_FAILED))
        queue.cancelPending()
        assertNull(queue.observe("idle", SteamAccountState.READY))
    }

    @Test fun switchingAccountAfterRejectionDoesNotStartThePreviouslyRequestedGame() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.GAME)
        assertNull(queue.observe("idle", SteamAccountState.REJECTED))
        queue.switchAccount()
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("idle", SteamAccountState.REJECTED))
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
        assertFalse(queue.route.gameRequested)
    }

    @Test fun disconnectedSteamCannotSilentlyStartOnlineOrLoseItsLicense() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.GAME)
        assertNull(queue.observe("idle", SteamAccountState.OFFLINE))
        assertEquals("offline-choice", queue.route.waiting)
        queue.playOffline()
        assertEquals(DesktopCommand.Launch(SteamAccountState.OFFLINE), queue.observe("idle", SteamAccountState.OFFLINE))
        assertNull(queue.observe("idle", SteamAccountState.OFFLINE))
    }

    @Test fun aLateLoginDoesNotImplyInstallationConsent() {
        val queue = DesktopRequests()
        queue.start(DesktopMode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("idle", SteamAccountState.READY))
        queue.installationRequired(offline = false)
        assertNull(queue.observe("idle", SteamAccountState.READY))
        assertEquals("install-required", queue.route.waiting)
        queue.cancelPending()
        queue.request(DesktopMode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("idle", SteamAccountState.READY))
    }

    @Test fun connectionTimeoutCanBeRetriedWithoutDroppingTheSteamRequest() {
        var time = 0L
        val queue = DesktopRequests { time }
        queue.start(DesktopMode.GAME)
        assertNull(queue.observe("idle", SteamAccountState.CONNECTING))
        time += 30_000_000_000L
        assertNull(queue.observe("idle", SteamAccountState.STARTING))
        assertEquals("connection-timeout", queue.route.waiting)
        queue.retryConnection()
        assertNull(queue.observe("idle", SteamAccountState.CONNECTING))
        assertEquals("connecting", queue.route.waiting)
        assertNull(queue.observe("idle", SteamAccountState.READY, CloudState.STALLED))
        assertEquals("cloud-stalled", queue.route.waiting)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("game", SteamAccountState.READY))
        assertEquals(DesktopCommand.RecheckSteam, queue.observe("steam-init-failed", SteamAccountState.READY))
        assertNull(queue.observe("steam-init-failed", SteamAccountState.VERIFYING))
        assertNull(queue.observe("steam-init-failed", SteamAccountState.SIGNED_OUT))
        assertEquals("account-required", queue.route.waiting)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("steam-init-failed", SteamAccountState.READY))
        assertNull(queue.observe("game", SteamAccountState.READY))
        assertNull(queue.observe("steam-init-failed", SteamAccountState.READY))
        assertFalse(queue.awaitingLaunch)
        queue.request(DesktopMode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("steam-init-failed", SteamAccountState.READY))
    }

    @Test fun onlyExplicitInstallOwnsConsentAndItEndsWithTheRequest() {
        val requests = DesktopRequests()
        requests.start(DesktopMode.GAME, SteamAccountState.READY)
        assertFalse(requests.installationAllowed)
        requests.request(DesktopMode.INSTALL)
        assertTrue(requests.installationAllowed)
        requests.cancelPending()
        assertFalse(requests.installationAllowed)
        requests.request(DesktopMode.INSTALL)
        requests.switchAccount()
        assertFalse(requests.installationAllowed)
        requests.request(DesktopMode.INSTALL)
        requests.observe("game", SteamAccountState.READY)
        assertFalse(requests.installationAllowed)
    }

    @Test fun loginObservationCannotChangeTheRouteAlreadyReturnedToTheWindow() {
        val requests = DesktopRequests()
        val opening = requests.request(DesktopMode.ACCOUNT, SteamAccountState.SIGNED_OUT)
        assertEquals(DesktopCommand.ReturnHome, requests.observe("account", SteamAccountState.READY))
        assertNull(requests.route.client)
        assertEquals(SteamClientPage.ACCOUNT, opening.client)
    }
}

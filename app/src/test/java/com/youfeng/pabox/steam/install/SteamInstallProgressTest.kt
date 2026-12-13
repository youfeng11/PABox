package com.youfeng.pabox.steam.install

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamInstallProgressTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun reportsVerificationAndCommitWithoutDownloadPercent() {
        val progress = progress()
        progress.observe("AppID 233450 App update changed : Running Update,Verifying Installed,")
        assertStatus(progress.status(manifest(500, 500, 550, 550)), SteamInstallProgress.Phase.VERIFYING, -1)
        progress.observe("AppID 233450 App update changed : Running Update,Committing,")
        assertStatus(progress.status(manifest(500, 500, 550, 550)), SteamInstallProgress.Phase.FINISHING, -1)
    }

    @Test
    fun separatesTransferredBytesFromExistingFilesAndStaging() {
        val progress = progress()
        progress.observe("AppID 233450 App update changed : Running Update,Downloading,Staging,")
        assertStatus(progress.status(manifest(600, 500, 800, 550)), SteamInstallProgress.Phase.DOWNLOADING, 0)
        assertStatus(progress.status(manifest(600, 550, 800, 600)), SteamInstallProgress.Phase.DOWNLOADING, 50)
        assertStatus(progress.status(manifest(600, 600, 800, 680)), SteamInstallProgress.Phase.STAGING, 85)
        assertStatus(progress.status(manifest(600, 600, 800, 800)), SteamInstallProgress.Phase.FINISHING, -1)
    }

    @Test
    fun skipsShaderJobsAndCanFinishWithoutAnyDownload() {
        val progress = progress()
        progress.observe("AppID 233450 App update changed : Running Update,Preallocating,")
        progress.observe("AppID 233450 Shader update changed : Running Update,Downloading,")
        progress.observe("AppID 1070560 App update changed : Running Update,Downloading,")
        assertStatus(progress.status(manifest(500, 500, 550, 550)), SteamInstallProgress.Phase.PREPARING, -1)
        progress.observe("AppID 233450 App update changed : Running Update,Staging,")
        assertStatus(progress.status(manifest(500, 500, 550, 550)), SteamInstallProgress.Phase.FINISHING, -1)
    }

    @Test
    fun restartsTheByteBaselineWhenSteamReconfiguresTheJob() {
        val progress = progress()
        progress.observe("AppID 233450 App update changed : Running Update,Downloading,Staging,")
        assertStatus(progress.status(manifest(600, 500, 800, 550)), SteamInstallProgress.Phase.DOWNLOADING, 0)
        assertStatus(progress.status(manifest(600, 550, 800, 650)), SteamInstallProgress.Phase.DOWNLOADING, 50)
        assertStatus(progress.status(manifest(800, 600, 950, 690)), SteamInstallProgress.Phase.DOWNLOADING, 0)
    }

    @Test
    fun preservesDownloadProgressAcrossSteamSchedulingInterruptions() {
        val progress = progress()
        progress.observe("AppID 233450 App update changed : Running Update,Downloading,")
        assertStatus(progress.status(manifest(600, 500, 800, 550)), SteamInstallProgress.Phase.DOWNLOADING, 0)
        assertStatus(progress.status(manifest(600, 550, 800, 650)), SteamInstallProgress.Phase.DOWNLOADING, 50)
        progress.observe("AppID 233450 App update changed : Stopping,")
        assertStatus(progress.status(manifest(600, 550, 800, 650)), SteamInstallProgress.Phase.PREPARING, -1)
        progress.observe("AppID 233450 App update changed : Running Update,Downloading,")
        assertStatus(progress.status(manifest(600, 575, 800, 700)), SteamInstallProgress.Phase.DOWNLOADING, 75)
    }

    @Test
    fun xagaCountsOnlyRuntimeBytesEvenWhenTheFirstPollIsLate() {
        val progress = progress()
        progress.observe("AppID 1070560 update started : download 0/75258128, store 0/0, reuse 0/0, delta 0/0, stage 0/223012461")
        progress.observe("AppID 233450 update started : download 524977728/524977728, store 0/0, reuse 0/0, delta 0/0, stage 550031103/550031103")
        progress.observe("AppID 233450 App update changed : Running Update,Downloading,Staging,")
        fun snapshot(download: Long, staged: Long) = progress.status(manifest(600235856, download, 773043564, staged))

        assertEquals(SteamInstallProgress.Status(SteamInstallProgress.Phase.DOWNLOADING, 50, true),
            snapshot(562606792, 550031103))
        assertEquals(SteamInstallProgress.Status(SteamInstallProgress.Phase.STAGING, 50, true),
            snapshot(600235856, 661537334))
        assertStatus(snapshot(600235856, 773043564), SteamInstallProgress.Phase.FINISHING, -1)
    }

    @Test
    fun doesNotMislabelAMissingGameOrCarryRuntimeProgressIntoAnotherJob() {
        val progress = progress()
        progress.observe("AppID 233450 update started : download 500/500, store 0/0, stage 550/550")
        progress.observe("AppID 1070560 update started : download 0/100, store 0/0, stage 0/250")
        progress.observe("AppID 233450 App update changed : Running Update,Downloading,")
        assertEquals(SteamInstallProgress.Status(SteamInstallProgress.Phase.DOWNLOADING, -1, true),
            progress.status(manifest(500, 500, 550, 550)))
        progress.observe("AppID 233450 App update changed : Running Update,Reconfiguring,")
        progress.observe("AppID 233450 update started : download 0/500, store 0/0, stage 0/550")
        progress.observe("AppID 1070560 update started : download 0/100, store 0/0, stage 0/250")
        progress.observe("AppID 233450 App update changed : Running Update,Downloading,")
        assertEquals(SteamInstallProgress.Status(SteamInstallProgress.Phase.DOWNLOADING, 0),
            progress.status(manifest(600, 0, 800, 0)))
    }

    private fun progress() = SteamInstallProgress(folder.newFolder().toPath())

    private fun manifest(download: Long, downloaded: Long, staging: Long, staged: Long): String {
        return "\"BytesToDownload\" \"" + download + "\"\n\"BytesDownloaded\" \"" + downloaded +
                "\"\n\"BytesToStage\" \"" + staging + "\"\n\"BytesStaged\" \"" + staged + "\"\n"
    }

    private fun assertStatus(status: SteamInstallProgress.Status, phase: SteamInstallProgress.Phase, percent: Int) {
        assertEquals(phase, status.phase)
        assertEquals(percent, status.percent)
    }
}

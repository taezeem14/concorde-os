package com.concorde.os.host

import android.app.Application
import com.concorde.os.host.data.EncryptedSnapshotEngine
import com.concorde.os.host.data.IdentitySpooferManager
import com.concorde.os.host.data.OtaRomDownloader
import com.concorde.os.host.data.TarZstArchiveExtractor
import com.concorde.os.host.data.VmDatabase
import com.concorde.os.host.domain.ConcordeVmRepository

/**
 * Lightweight dependency container initialized once by [ConcordeHostApp].
 */
class ConcordeAppContainer(application: Application) {
    val database: VmDatabase by lazy { VmDatabase.getInstance(application) }
    val otaDownloader: OtaRomDownloader by lazy { OtaRomDownloader() }
    val archiveExtractor: TarZstArchiveExtractor by lazy { TarZstArchiveExtractor() }
    val snapshotEngine: EncryptedSnapshotEngine by lazy {
        EncryptedSnapshotEngine(archiveExtractor, otaDownloader)
    }
    val identitySpoofer: IdentitySpooferManager by lazy { IdentitySpooferManager() }
    val vmRepository: ConcordeVmRepository by lazy {
        ConcordeVmRepository(
            context = application.applicationContext,
            database = database,
            otaDownloader = otaDownloader,
            archiveExtractor = archiveExtractor,
            snapshotEngine = snapshotEngine,
            identitySpoofer = identitySpoofer,
        )
    }
}

/**
 * Custom [Application] entry point for the ConcordeOS Host Hypervisor APK.
 */
class ConcordeHostApp : Application() {
    lateinit var container: ConcordeAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = ConcordeAppContainer(this)
    }
}

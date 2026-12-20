package com.concorde.os.host.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

const val DEFAULT_FLUX_THEME_CONFIG_JSON: String =
    """{"clockFont":"ONE_SANS","darkTheme":true,"autoDarkIcons":true}"""

/**
 * Persistent configuration and lifecycle state for a single isolated ConcordeOS guest VM instance.
 */
@Entity(tableName = "vm_instances")
data class VmInstanceEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val romVersion: String,
    val rootEnabled: Boolean = true,
    val stealthUnmount: Boolean = false,
    val resolutionWidth: Int = 1080,
    val resolutionHeight: Int = 2400,
    val dpi: Int = 420,
    val fpsCap: Int = 120,
    val allocatedRamMb: Int = 6144,
    val trinityMode: String = "PERFORMANCE",
    val spoofProfileJson: String,
    val fluxThemeConfigJson: String = DEFAULT_FLUX_THEME_CONFIG_JSON,
    val state: String = "STOPPED",
    val uptimeSeconds: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis(),
    val bootTimestampMs: Long = 0L,
    val installedRootfsPath: String = "",
)

/**
 * Atomic (optionally Argon2id + AES-256-GCM encrypted) `.tar.zst` rootfs snapshot record.
 */
@Entity(
    tableName = "vm_snapshots",
    foreignKeys = [
        ForeignKey(
            entity = VmInstanceEntity::class,
            parentColumns = ["id"],
            childColumns = ["vmId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["vmId"])],
)
data class SnapshotEntity(
    @PrimaryKey
    val snapshotId: String,
    val vmId: String,
    val label: String,
    val archivePath: String,
    val sizeBytes: Long,
    val sha256: String,
    val encrypted: Boolean,
    val createdAtMs: Long = System.currentTimeMillis(),
)

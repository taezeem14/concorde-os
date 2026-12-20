package com.concorde.os.host.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface VmInstanceDao {
    @Query("SELECT * FROM vm_instances ORDER BY createdAtMs ASC")
    fun observeAll(): Flow<List<VmInstanceEntity>>

    @Query("SELECT * FROM vm_instances ORDER BY createdAtMs ASC")
    suspend fun getAll(): List<VmInstanceEntity>

    @Query("SELECT * FROM vm_instances WHERE id = :vmId LIMIT 1")
    suspend fun getById(vmId: String): VmInstanceEntity?

    @Upsert
    suspend fun upsert(entity: VmInstanceEntity)

    @Update
    suspend fun update(entity: VmInstanceEntity)

    @Query("UPDATE vm_instances SET state = :state WHERE id = :vmId")
    suspend fun updateState(vmId: String, state: String)

    @Query("UPDATE vm_instances SET state = :state, uptimeSeconds = :uptimeSeconds WHERE id = :vmId")
    suspend fun updateStateAndUptime(vmId: String, state: String, uptimeSeconds: Long)

    @Query("UPDATE vm_instances SET state = :state, uptimeSeconds = :uptimeSeconds, bootTimestampMs = :bootTimestampMs WHERE id = :vmId")
    suspend fun updateStateUptimeAndBootTimestamp(
        vmId: String,
        state: String,
        uptimeSeconds: Long,
        bootTimestampMs: Long,
    )

    @Query("UPDATE vm_instances SET bootTimestampMs = :bootTimestampMs WHERE id = :vmId")
    suspend fun updateBootTimestamp(vmId: String, bootTimestampMs: Long)

    @Query("UPDATE vm_instances SET resolutionWidth = :resolutionWidth, resolutionHeight = :resolutionHeight, dpi = :dpi, fpsCap = :fpsCap WHERE id = :vmId")
    suspend fun updateDisplayConfig(
        vmId: String,
        resolutionWidth: Int,
        resolutionHeight: Int,
        dpi: Int,
        fpsCap: Int,
    )

    @Query("UPDATE vm_instances SET allocatedRamMb = :allocatedRamMb WHERE id = :vmId")
    suspend fun updateRam(vmId: String, allocatedRamMb: Int)

    @Query("UPDATE vm_instances SET trinityMode = :trinityMode WHERE id = :vmId")
    suspend fun updateTrinityMode(vmId: String, trinityMode: String)

    @Query("UPDATE vm_instances SET rootEnabled = :rootEnabled, stealthUnmount = :stealthUnmount WHERE id = :vmId")
    suspend fun updateRootConfig(vmId: String, rootEnabled: Boolean, stealthUnmount: Boolean)

    @Query("UPDATE vm_instances SET romVersion = :romVersion, installedRootfsPath = :installedRootfsPath WHERE id = :vmId")
    suspend fun updateRomInfo(vmId: String, romVersion: String, installedRootfsPath: String)

    @Query("UPDATE vm_instances SET spoofProfileJson = :spoofProfileJson WHERE id = :vmId")
    suspend fun updateSpoofProfile(vmId: String, spoofProfileJson: String)

    @Query("UPDATE vm_instances SET state = :stoppedState, bootTimestampMs = 0 WHERE state IN (:bootingState, :runningState)")
    suspend fun reconcileStaleActiveStates(
        bootingState: String,
        runningState: String,
        stoppedState: String,
    ): Int

    @Query("DELETE FROM vm_instances WHERE id = :vmId")
    suspend fun deleteById(vmId: String)
}

@Dao
interface SnapshotDao {
    @Query("SELECT * FROM vm_snapshots WHERE vmId = :vmId ORDER BY createdAtMs DESC")
    fun observeForVm(vmId: String): Flow<List<SnapshotEntity>>

    @Query("SELECT * FROM vm_snapshots WHERE snapshotId = :snapshotId LIMIT 1")
    suspend fun getById(snapshotId: String): SnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SnapshotEntity)

    @Delete
    suspend fun delete(entity: SnapshotEntity)

    @Query("DELETE FROM vm_snapshots WHERE snapshotId = :snapshotId")
    suspend fun deleteById(snapshotId: String)
}

@Database(
    entities = [VmInstanceEntity::class, SnapshotEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class VmDatabase : RoomDatabase() {
    abstract fun vmInstanceDao(): VmInstanceDao
    abstract fun snapshotDao(): SnapshotDao

    companion object {
        private const val DATABASE_NAME = "concorde_hypervisor.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vm_instances ADD COLUMN bootTimestampMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE vm_instances ADD COLUMN installedRootfsPath TEXT NOT NULL DEFAULT ''")
            }
        }

        @Volatile
        private var instance: VmDatabase? = null

        fun getInstance(context: Context): VmDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VmDatabase::class.java,
                    DATABASE_NAME,
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}

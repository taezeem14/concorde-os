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
import kotlinx.coroutines.flow.Flow

@Dao
interface VmInstanceDao {
    @Query("SELECT * FROM vm_instances ORDER BY createdAtMs ASC")
    fun observeAll(): Flow<List<VmInstanceEntity>>

    @Query("SELECT * FROM vm_instances ORDER BY createdAtMs ASC")
    suspend fun getAll(): List<VmInstanceEntity>

    @Query("SELECT * FROM vm_instances WHERE id = :vmId LIMIT 1")
    suspend fun getById(vmId: String): VmInstanceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: VmInstanceEntity)

    @Update
    suspend fun update(entity: VmInstanceEntity)

    @Query("UPDATE vm_instances SET state = :state WHERE id = :vmId")
    suspend fun updateState(vmId: String, state: String)

    @Query("UPDATE vm_instances SET state = :state, uptimeSeconds = :uptimeSeconds WHERE id = :vmId")
    suspend fun updateStateAndUptime(vmId: String, state: String, uptimeSeconds: Long)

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
    version = 1,
    exportSchema = false,
)
abstract class VmDatabase : RoomDatabase() {
    abstract fun vmInstanceDao(): VmInstanceDao
    abstract fun snapshotDao(): SnapshotDao

    companion object {
        private const val DATABASE_NAME = "concorde_hypervisor.db"

        @Volatile
        private var instance: VmDatabase? = null

        fun getInstance(context: Context): VmDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VmDatabase::class.java,
                    DATABASE_NAME,
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}

package com.riyadm.syncpipit.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [AccountRow::class, PairRow::class, BaselineRow::class, CursorRow::class, RunRow::class, EventRow::class, ConflictRow::class, TrashRow::class],
    version = 1,
    exportSchema = true,
)
abstract class SyncDatabase : RoomDatabase() {
    abstract fun accounts(): AccountDao
    abstract fun pairs(): PairDao
    abstract fun baseline(): BaselineDao
    abstract fun activity(): ActivityDao
    abstract fun conflicts(): ConflictDao
    abstract fun trash(): TrashDao

    companion object {
        /** No destructive fallback: losing the baseline silently would turn the next run into a first run. */
        fun open(context: Context): SyncDatabase =
            Room.databaseBuilder(context.applicationContext, SyncDatabase::class.java, "syncpipit.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}

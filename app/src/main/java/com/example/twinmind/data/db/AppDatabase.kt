package com.example.twinmind.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.example.twinmind.data.dao.AudioChunkDao
import com.example.twinmind.data.dao.SessionDao
import com.example.twinmind.data.dao.SummaryDao
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.data.entity.SessionEntity
import com.example.twinmind.data.entity.StringListConverter
import com.example.twinmind.data.entity.SummaryEntity

@Database(
    entities = [SessionEntity::class, AudioChunkEntity::class, SummaryEntity::class],
    version = 2,
    exportSchema = false
)
@TypeConverters(StringListConverter::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun audioChunkDao(): AudioChunkDao
    abstract fun summaryDao(): SummaryDao
}



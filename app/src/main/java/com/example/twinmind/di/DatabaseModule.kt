package com.example.twinmind.di

import android.content.Context
import androidx.room.Room
import com.example.twinmind.data.dao.AudioChunkDao
import com.example.twinmind.data.dao.SessionDao
import com.example.twinmind.data.dao.SummaryDao
import com.example.twinmind.data.db.AppDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDb(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "twinmind.db")
            .fallbackToDestructiveMigration() // Allow schema changes by recreating the database
            .build()
    
    @Provides
    @Singleton
    fun provideSessionDao(db: AppDatabase): SessionDao = db.sessionDao()
    
    @Provides
    @Singleton
    fun provideAudioChunkDao(db: AppDatabase): AudioChunkDao = db.audioChunkDao()
    
    @Provides
    @Singleton
    fun provideSummaryDao(db: AppDatabase): SummaryDao = db.summaryDao()
}



package com.example.twinmind.di

import com.example.twinmind.api.OpenAIClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ApiModule {
    
    @Provides
    @Singleton
    fun provideOpenAIClient(): OpenAIClient {
        return OpenAIClient()
    }
}

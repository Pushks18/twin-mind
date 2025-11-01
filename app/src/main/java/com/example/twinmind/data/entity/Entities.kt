package com.example.twinmind.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long? = null,
    val status: RecordingStatus = RecordingStatus.RECORDING,
    val title: String = "Untitled Recording"
)

@Entity(tableName = "audio_chunks")
data class AudioChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val indexInSession: Int,
    val filePath: String,
    val durationMs: Long,
    val transcript: String? = null, 
    val status: ChunkStatus = ChunkStatus.PENDING,
    val error: String? = null
)

@Entity(tableName = "summaries")
data class SummaryEntity(
    @PrimaryKey val sessionId: Long,
    val status: SummaryStatus = SummaryStatus.PENDING,
    val title: String? = null,
    val summary: String? = null,
    val actionItems: List<String> = emptyList(),
    val keyPoints: List<String> = emptyList(),
    val draft: String? = null,
    val error: String? = null
)

enum class RecordingStatus {
    RECORDING,
    PAUSED,
    STOPPED,
    ERROR
}

enum class ChunkStatus {
    PENDING,
    UPLOADING,
    TRANSCRIBING,
    DONE,
    ERROR
}

enum class SummaryStatus {
    PENDING,
    GENERATING,
    DONE,
    ERROR
}

class StringListConverter {
    private val gson = Gson()
    
    @TypeConverter
    fun fromString(value: String?): List<String> {
        if (value == null) return emptyList()
        val listType = object : TypeToken<List<String>>() {}.type
        return gson.fromJson(value, listType)
    }
    
    @TypeConverter
    fun fromList(list: List<String>): String {
        return gson.toJson(list)
    }
}



package com.example.twinmind.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.data.entity.ChunkStatus
import com.example.twinmind.data.entity.RecordingStatus
import com.example.twinmind.data.entity.SessionEntity
import com.example.twinmind.data.entity.SummaryEntity
import com.example.twinmind.data.entity.SummaryStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: SessionEntity): Long

    @Query("UPDATE sessions SET endedAt = :endedAt, status = :status WHERE id = :id")
    suspend fun closeSession(id: Long, endedAt: Long, status: RecordingStatus)
    
    @Query("UPDATE sessions SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String)
    
    @Query("UPDATE sessions SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: RecordingStatus)

    @Query("SELECT * FROM sessions ORDER BY startedAt DESC")
    fun observeSessions(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions ORDER BY startedAt DESC LIMIT 1")
    fun observeLatestSession(): Flow<SessionEntity?>
    
    @Query("SELECT * FROM sessions WHERE id = :id")
    fun observeSessionById(id: Long): Flow<SessionEntity?>
    
    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun getSessionById(id: Long): SessionEntity?
}

@Dao
interface AudioChunkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(chunk: AudioChunkEntity): Long

    @Update
    suspend fun update(chunk: AudioChunkEntity)
    
    @Query("UPDATE audio_chunks SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: ChunkStatus)
    
    @Query("UPDATE audio_chunks SET transcript = :transcript, status = :status WHERE id = :id")
    suspend fun updateTranscript(id: Long, transcript: String, status: ChunkStatus)
    
    @Query("UPDATE audio_chunks SET error = :error, status = :status WHERE id = :id")
    suspend fun updateError(id: Long, error: String, status: ChunkStatus)

    @Query("SELECT * FROM audio_chunks WHERE id = :id")
    suspend fun getChunkById(id: Long): AudioChunkEntity?
    
    @Query("SELECT * FROM audio_chunks WHERE sessionId = :sessionId ORDER BY indexInSession ASC")
    fun observeChunks(sessionId: Long): Flow<List<AudioChunkEntity>>
    
    @Query("SELECT * FROM audio_chunks WHERE filePath = :filePath")
    suspend fun getChunkByPath(filePath: String): AudioChunkEntity?
    
    @Query("UPDATE audio_chunks SET transcript = :transcript, status = :status WHERE filePath = :filePath")
    suspend fun setTranscriptByPath(filePath: String, transcript: String, status: ChunkStatus = ChunkStatus.DONE)
    
    @Query("SELECT COUNT(*) FROM audio_chunks WHERE sessionId = :sessionId AND status != 'DONE'")
    fun countPendingChunks(sessionId: Long): Flow<Int>
    
    @Query("SELECT * FROM audio_chunks WHERE sessionId = :sessionId AND status = 'ERROR'")
    fun observeErrorChunks(sessionId: Long): Flow<List<AudioChunkEntity>>
    
    @Query("SELECT MAX(indexInSession) FROM audio_chunks WHERE sessionId = :sessionId")
    suspend fun getMaxChunkIndex(sessionId: Long): Int?
    
    @Query("SELECT * FROM audio_chunks WHERE sessionId = :sessionId ORDER BY indexInSession ASC")
    suspend fun getChunksBySession(sessionId: Long): List<AudioChunkEntity>
}

@Dao
interface SummaryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(summary: SummaryEntity): Long
    
    @Update
    suspend fun update(summary: SummaryEntity)
    
    @Query("SELECT * FROM summaries WHERE sessionId = :sessionId")
    fun observeSummary(sessionId: Long): Flow<SummaryEntity?>
    
    @Query("UPDATE summaries SET status = :status, draft = :draft, error = NULL WHERE sessionId = :sessionId")
    suspend fun updateDraft(sessionId: Long, draft: String, status: SummaryStatus = SummaryStatus.GENERATING)
    
    @Query(
        "UPDATE summaries SET title = :title, summary = :summary, actionItems = :actionItems, keyPoints = :keyPoints, status = :status, draft = NULL, error = NULL WHERE sessionId = :sessionId"
    )
    suspend fun updateFull(sessionId: Long, title: String, summary: String, actionItems: List<String>, keyPoints: List<String>, status: SummaryStatus = SummaryStatus.DONE)
    
    @Query("UPDATE summaries SET error = :error, status = :status WHERE sessionId = :sessionId")
    suspend fun updateError(sessionId: Long, error: String, status: SummaryStatus = SummaryStatus.ERROR)
}

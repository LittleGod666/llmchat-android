package com.example.llmchat.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.llmchat.data.local.entity.PersonaEntity
import kotlinx.coroutines.flow.Flow

/**
 * 人格 DAO（契约 §3 通用约定）
 */
@Dao
interface PersonaDao {

    @Insert
    suspend fun insert(entity: PersonaEntity): Long

    @Update
    suspend fun update(entity: PersonaEntity)

    @Delete
    suspend fun delete(entity: PersonaEntity)

    @Query("SELECT * FROM personas WHERE id = :id")
    fun observeById(id: Long): Flow<PersonaEntity?>

    @Query("SELECT * FROM personas ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PersonaEntity>>
}

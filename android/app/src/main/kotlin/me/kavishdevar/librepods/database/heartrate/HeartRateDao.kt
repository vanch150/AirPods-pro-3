package me.kavishdevar.librepods.database.heartrate

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

@Dao
interface HeartRateDao {
    @Insert
    suspend fun insert(sample: HeartRateSampleEntity)

    @Query("SELECT * FROM HeartRateSampleEntity ORDER BY timestamp DESC LIMIT 1")
    suspend fun latest(): HeartRateSampleEntity?

    @Query("""
        SELECT * FROM HeartRateSampleEntity
        WHERE timestamp >= :start
        AND timestamp < :end
        ORDER BY timestamp ASC
    """)
    suspend fun get(
        start: Instant,
        end: Instant,
    ): List<HeartRateSampleEntity>

    @Query("""
        SELECT * FROM HeartRateSampleEntity
        WHERE timestamp >= :start
        AND timestamp < :end
        ORDER BY timestamp ASC
    """)
    fun observe(
        start: Instant,
        end: Instant,
    ): Flow<List<HeartRateSampleEntity>>
}

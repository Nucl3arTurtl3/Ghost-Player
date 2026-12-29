package org.imdtv.iptvtv.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** [DEAD]: it doesn't play. [BLACK]: it plays, without a picture. [AUDIO]: a radio station that plays. */
enum class StreamState { OK, DEAD, BLACK, AUDIO }

/** What a channel really sent when it was last checked or watched: measured, never read from its name. */
@Entity(tableName = "channel_check", foreignKeys = [ForeignKey(entity = ChannelEntity::class, parentColumns = ["id"], childColumns = ["channelId"], onDelete = ForeignKey.CASCADE)])
data class ChannelCheckEntity(
    @PrimaryKey val channelId: Long, val state: StreamState,
    /** 0 = no picture. */ @ColumnInfo(defaultValue = "0") val height: Int = 0,
    /** Frames a second, 0 = not known. */ @ColumnInfo(defaultValue = "0") val fps: Int = 0,
    val checkedAt: Long,
)

@Dao
abstract class ChannelCheckDao {
    @Query("SELECT * FROM channel_check") abstract fun observeAll(): Flow<List<ChannelCheckEntity>>
    @Query("SELECT * FROM channel_check WHERE channelId = :id") abstract suspend fun get(id: Long): ChannelCheckEntity?
    @Query("SELECT channelId FROM channel_check") abstract suspend fun known(): List<Long>
    @Upsert protected abstract suspend fun put(c: ChannelCheckEntity)
    @Query("DELETE FROM channel_check") abstract suspend fun clear()

    /** False when the channel has gone meanwhile (its playlist was updated or removed). */
    suspend fun save(c: ChannelCheckEntity): Boolean = try { put(c); true } catch (e: android.database.sqlite.SQLiteConstraintException) { false }
}

private const val WEEK_MS = 7 * 24 * 3_600_000L

/** What watching a channel says about it, or null when that is nothing new: a slow line makes some streams play smaller for a while, which isn't the channel's doing. */
fun learned(old: ChannelCheckEntity?, channelId: Long, height: Int, fps: Int, now: Long): ChannelCheckEntity? {
    if (old?.state == StreamState.OK && now - old.checkedAt < WEEK_MS && height <= old.height) return null
    return ChannelCheckEntity(channelId, StreamState.OK, height, fps, now)
}

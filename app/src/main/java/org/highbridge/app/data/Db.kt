// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** A conversation is "PROTOCOL:ch:<index>" for a channel or "PROTOCOL:dm:<nodeId>" for a direct chat. */
@Entity(tableName = "messages", indices = [Index("conversation"), Index("packetId")])
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val packetId: String,
    val protocol: String,
    val conversation: String,
    val fromId: String,
    val fromName: String,
    val text: String,
    val timeMs: Long,
    val outgoing: Boolean,
    /** 0 sending, 1 sent, 2 delivered, 3 failed, 4 received */
    val status: Int = 4,
    val mediaType: String? = null,
    val mediaPath: String? = null,
    val snr: Float? = null,
    val viaBridge: Boolean = false,
    val read: Boolean = outgoing,
    /** Packet id this message answers (a reply), or the message a reaction belongs to. */
    val replyTo: String? = null,
    /** A tapback reaction: [text] is one emoji. */
    @ColumnInfo(defaultValue = "0") val emoji: Boolean = false,
    /** Repeaters a received message passed through, and (MeshCore) the bytes per hop its sender used. */
    val hops: Int? = null,
    val pathBytes: Int? = null,
    /** MeshCore channel messages: each copy heard on air, as [org.highbridge.app.ui.HeardCopy] lines. */
    val repeats: String? = null,
    /** Meshtastic: the repeater that passed a received message on to us (a node id, or the last byte of one in hex). */
    val relay: String? = null,
)

@Entity(tableName = "nodes")
data class NodeEntity(
    @PrimaryKey val key: String, // PROTOCOL:id
    val protocol: String,
    val id: String,
    val shortName: String,
    val longName: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val battery: Int? = null,
    val voltage: Float? = null,
    val snr: Float? = null,
    val rssi: Int? = null,
    val hops: Int? = null,
    val lastHeardMs: Long = 0,
    val favorite: Boolean = false,
    /** Hidden from lists and maps, and its messages are not shown. */
    @ColumnInfo(defaultValue = "0") val ignored: Boolean = false,
    val altM: Int? = null,
)

/** A shared map pin (Meshtastic waypoint), or one you dropped. */
@Entity(tableName = "waypoints")
data class WaypointEntity(
    @PrimaryKey val key: String, // PROTOCOL:id
    val protocol: String, val wid: Int, val name: String, val description: String,
    val lat: Double, val lon: Double, val icon: Int, val expireMs: Long, val fromId: String, val timeMs: Long,
)

/**
 * One wardriving observation. kind 0 = heard something here (passive), 1 = our ping (heard = how many
 * nodes or repeaters picked it up), 2 = nothing heard for a while here (dead spot).
 */
@Entity(tableName = "wardrive_samples", indices = [Index("session"), Index("uploaded")])
data class WardriveSampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val session: Long, val protocol: String, val lat: Double, val lon: Double, val timeMs: Long,
    val kind: Int, val snr: Float?, val rssi: Int?, val heard: Int, val source: String?,
    @ColumnInfo(defaultValue = "0") val uploaded: Boolean = false,
    /** Since database 6: the radio's noise floor, how well the repeater heard us, extra detail (heard repeats, node type), the mode. */
    val noise: Int? = null, val remoteSnr: Float? = null, val detail: String? = null, val mode: String? = null,
    /** Sent to the wardriving endpoint you set up yourself (Wardriving › Also send to). */
    @ColumnInfo(defaultValue = "0") val forwarded: Boolean = false,
)

data class WardriveSession(val session: Long, val protocol: String, val samples: Int, val firstMs: Long, val lastMs: Long, val pending: Int,
                           val mode: String? = null, val pings: Int = 0, val disc: Int = 0, val traces: Int = 0, val noiseReadings: Int = 0)

data class WardrivePoint(val lat: Double, val lon: Double)

@Entity(tableName = "telemetry", indices = [Index("nodeKey")])
data class TelemetryEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val nodeKey: String, val timeMs: Long,
    val battery: Int? = null, val voltage: Float? = null, val channelUtil: Float? = null, val airUtilTx: Float? = null,
    val temperatureC: Float? = null, val humidityPct: Float? = null, val pressureHpa: Float? = null,
)

@Entity(tableName = "range_test")
data class RangeTestEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val protocol: String, val fromId: String, val text: String, val snr: Float?, val rssi: Int?,
    val lat: Double?, val lon: Double?, val timeMs: Long,
)

@Entity(tableName = "track_points", indices = [Index("trackId")])
data class TrackPointEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val trackId: Long, val lat: Double, val lon: Double, val altM: Double?, val timeMs: Long,
)

@Entity(tableName = "routes")
data class RouteEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val protocol: String, val destId: String, val hops: String, val snrs: String, val hopsBack: String, val snrsBack: String, val timeMs: Long,
)

/** CIRCLE: points = "lat,lon", radiusM. POLYGON: points = "lat,lon;lat,lon;...". TRAIL: drift alert when a node leaves a corridor. */
@Entity(tableName = "geofences")
data class GeofenceEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val name: String, val kind: String, val points: String, val radiusM: Double, val nodeKey: String?, val active: Boolean = true,
    val alertOnExit: Boolean = true,
)

/** Channel keys made or imported in the app. */
@Entity(tableName = "channels")
data class ChannelEntity(
    @PrimaryKey val id: String, val protocol: String, val slot: Int, val name: String, val keyB64: String, val createdMs: Long,
)

data class ConversationRow(val conversation: String, val protocol: String, val lastText: String, val lastFrom: String, val lastTime: Long, val unread: Int, val lastSenderId: String = "", val sentByMe: Boolean = false)

@Dao
interface MeshDao {
    @Insert suspend fun insertMessage(m: MessageEntity): Long
    @Query("UPDATE messages SET text = :text, mediaPath = :path, timeMs = :timeMs WHERE packetId = :packetId") suspend fun updateMedia(packetId: String, text: String, path: String, timeMs: Long)
    @Query("UPDATE messages SET status = :status WHERE packetId = :packetId AND outgoing = 1") suspend fun setStatus(packetId: String, status: Int)
    @Query("UPDATE messages SET packetId = :newId, status = :status WHERE rowId = :rowId") suspend fun setSent(rowId: Long, newId: String, status: Int)
    @Query("SELECT * FROM messages WHERE conversation = :c ORDER BY timeMs ASC") fun messages(c: String): Flow<List<MessageEntity>>
    @Query("SELECT COUNT(*) FROM messages WHERE packetId = :packetId AND protocol = :protocol") suspend fun countPacket(packetId: String, protocol: String): Int
    @Query("SELECT repeats FROM messages WHERE packetId = :packetId AND protocol = 'MESHCORE' LIMIT 1") suspend fun repeatsOf(packetId: String): String?
    @Query("UPDATE messages SET repeats = :repeats WHERE packetId = :packetId AND protocol = 'MESHCORE'") suspend fun setRepeats(packetId: String, repeats: String): Int
    /** Recent MeshCore texts with ids that carry their send time, for matching reactions after a restart. */
    @Query("SELECT * FROM messages WHERE protocol = 'MESHCORE' AND emoji = 0 AND mediaType IS NULL AND packetId LIKE 'mc-%' ORDER BY timeMs DESC LIMIT :n")
    suspend fun recentMeshCoreTexts(n: Int): List<MessageEntity>
    @Query("UPDATE messages SET read = 1 WHERE conversation = :c") suspend fun markRead(c: String)
    /** Marks the newest message someone else sent in a conversation as unread again, so the chat shows as unread. */
    @Query("UPDATE messages SET read = 0 WHERE rowId = (SELECT rowId FROM messages WHERE conversation = :c AND outgoing = 0 ORDER BY timeMs DESC LIMIT 1)")
    suspend fun markUnread(c: String)
    @Query("SELECT DISTINCT conversation FROM messages WHERE conversation LIKE '%:ch:%' AND timeMs < :before") suspend fun channelConversationsBefore(before: Long): List<String>
    @Query("DELETE FROM messages WHERE conversation = :c AND timeMs < :before") suspend fun deleteConversationBefore(c: String, before: Long)
    @Query("SELECT COUNT(*) FROM messages WHERE read = 0") fun unreadCount(): Flow<Int>
    @Query("""SELECT m.conversation AS conversation, m.protocol AS protocol, m.fromId AS lastSenderId, m.outgoing AS sentByMe, m.text AS lastText, m.fromName AS lastFrom, m.timeMs AS lastTime,
              (SELECT COUNT(*) FROM messages u WHERE u.conversation = m.conversation AND u.read = 0) AS unread
              FROM messages m WHERE m.timeMs = (SELECT MAX(timeMs) FROM messages x WHERE x.conversation = m.conversation)
              GROUP BY m.conversation ORDER BY m.timeMs DESC""") fun conversations(): Flow<List<ConversationRow>>
    @Query("""SELECT m.conversation AS conversation, m.protocol AS protocol, m.fromId AS lastSenderId, m.outgoing AS sentByMe, m.text AS lastText, m.fromName AS lastFrom, m.timeMs AS lastTime,
              (SELECT COUNT(*) FROM messages u WHERE u.conversation = m.conversation AND u.read = 0) AS unread
              FROM messages m WHERE m.timeMs = (SELECT MAX(timeMs) FROM messages x WHERE x.conversation = m.conversation)
              GROUP BY m.conversation ORDER BY m.timeMs DESC LIMIT :n""") suspend fun recentConversations(n: Int): List<ConversationRow>
    @Query("SELECT * FROM messages ORDER BY timeMs DESC LIMIT :n") suspend fun recentMessages(n: Int): List<MessageEntity>
    @Query("SELECT * FROM messages WHERE conversation = :c ORDER BY timeMs DESC LIMIT :n") suspend fun lastMessages(c: String, n: Int): List<MessageEntity>

    @Upsert suspend fun upsertNode(n: NodeEntity)
    @Query("SELECT * FROM nodes WHERE `key` = :key") suspend fun node(key: String): NodeEntity?
    @Query("SELECT * FROM nodes ORDER BY lastHeardMs DESC") fun nodes(): Flow<List<NodeEntity>>
    @Query("SELECT * FROM nodes ORDER BY lastHeardMs DESC") suspend fun nodesNow(): List<NodeEntity>
    @Query("UPDATE nodes SET favorite = :fav WHERE `key` = :key") suspend fun setFavorite(key: String, fav: Boolean)

    @Insert suspend fun insertTelemetry(t: TelemetryEntity)
    @Query("SELECT * FROM telemetry WHERE nodeKey = :key ORDER BY timeMs DESC LIMIT 500") fun telemetry(key: String): Flow<List<TelemetryEntity>>
    @Query("SELECT * FROM telemetry WHERE pressureHpa IS NOT NULL AND timeMs > :since ORDER BY timeMs ASC") suspend fun pressureSince(since: Long): List<TelemetryEntity>

    @Insert suspend fun insertRange(r: RangeTestEntity)
    @Query("SELECT * FROM range_test ORDER BY timeMs DESC") fun rangeTests(): Flow<List<RangeTestEntity>>
    @Query("DELETE FROM range_test") suspend fun clearRange()

    @Insert suspend fun insertTrackPoint(p: TrackPointEntity)
    @Query("SELECT * FROM track_points WHERE trackId = :id ORDER BY timeMs ASC") suspend fun track(id: Long): List<TrackPointEntity>
    @Query("SELECT DISTINCT trackId FROM track_points ORDER BY trackId DESC") fun trackIds(): Flow<List<Long>>
    @Query("DELETE FROM track_points WHERE trackId = :id") suspend fun deleteTrack(id: Long)

    @Insert suspend fun insertRoute(r: RouteEntity)
    @Query("SELECT * FROM routes ORDER BY timeMs DESC LIMIT 200") fun routes(): Flow<List<RouteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertGeofence(g: GeofenceEntity): Long
    @Query("SELECT * FROM geofences") fun geofences(): Flow<List<GeofenceEntity>>
    @Query("SELECT * FROM geofences WHERE active = 1") suspend fun activeGeofences(): List<GeofenceEntity>
    @Query("DELETE FROM geofences WHERE rowId = :id") suspend fun deleteGeofence(id: Long)

    @Upsert suspend fun upsertWaypoint(w: WaypointEntity)
    @Query("SELECT * FROM waypoints WHERE expireMs = 0 OR expireMs > :now ORDER BY timeMs DESC") fun waypoints(now: Long): Flow<List<WaypointEntity>>
    @Query("DELETE FROM waypoints WHERE `key` = :key") suspend fun deleteWaypoint(key: String)
    @Query("SELECT * FROM waypoints WHERE `key` = :key") suspend fun waypointNow(key: String): WaypointEntity?

    @Insert suspend fun insertWardrive(s: WardriveSampleEntity): Long
    // Kind 7 is a noise floor reading, not coverage: kept out of the maps and counted on its own.
    @Query("SELECT * FROM wardrive_samples WHERE session = :session AND kind != 7 ORDER BY timeMs ASC") fun wardriveSession(session: Long): Flow<List<WardriveSampleEntity>>
    @Query("SELECT * FROM wardrive_samples WHERE protocol = :protocol AND kind != 7 ORDER BY timeMs DESC LIMIT 5000") fun wardriveAll(protocol: String): Flow<List<WardriveSampleEntity>>
    @Query("SELECT * FROM wardrive_samples WHERE kind NOT IN (6, 7) ORDER BY timeMs DESC LIMIT 5000") fun wardriveAllProtocols(): Flow<List<WardriveSampleEntity>>
    @Query("SELECT * FROM wardrive_samples WHERE session = :session AND noise IS NOT NULL ORDER BY timeMs ASC") suspend fun wardriveNoise(session: Long): List<WardriveSampleEntity>
    @Query("SELECT * FROM wardrive_samples WHERE uploaded = 0 AND protocol = :protocol ORDER BY timeMs ASC LIMIT :n") suspend fun wardrivePending(protocol: String, n: Int): List<WardriveSampleEntity>
    @Query("UPDATE wardrive_samples SET uploaded = 1 WHERE rowId IN (:ids)") suspend fun markUploaded(ids: List<Long>)
    @Query("UPDATE wardrive_samples SET heard = :heard, snr = :snr WHERE rowId = :rowId") suspend fun markPing(rowId: Long, heard: Int, snr: Float?)
    @Query("UPDATE wardrive_samples SET heard = :heard, snr = :snr, detail = :detail WHERE rowId = :rowId") suspend fun markPingHeard(rowId: Long, heard: Int, snr: Float?, detail: String?)
    /**
     * Where the mesh heard you since [since] on [protocol] (a ping repeated, a repeater answering): what smart pinging
     * counts as already covered. Only overhearing the mesh doesn't count, since pings measure the other direction.
     */
    @Query("SELECT lat, lon FROM wardrive_samples WHERE protocol = :protocol AND timeMs >= :since AND (kind IN (3, 4) OR (kind = 1 AND heard > 0))")
    suspend fun wardriveCovered(protocol: String, since: Long): List<WardrivePoint>
    @Query("SELECT * FROM wardrive_samples WHERE forwarded = 0 AND protocol = 'MESHCORE' ORDER BY timeMs ASC LIMIT :n") suspend fun wardriveToForward(n: Int): List<WardriveSampleEntity>
    @Query("UPDATE wardrive_samples SET forwarded = 1 WHERE rowId IN (:ids)") suspend fun markForwarded(ids: List<Long>)
    /** A new forwarding address starts from now: nothing recorded before it was set goes there. */
    @Query("UPDATE wardrive_samples SET forwarded = 1") suspend fun markAllForwarded()
    @Query("SELECT * FROM wardrive_samples WHERE session = :session ORDER BY timeMs ASC") suspend fun wardriveSessionNow(session: Long): List<WardriveSampleEntity>
    @Query("""SELECT session, protocol, SUM(CASE WHEN kind != 7 THEN 1 ELSE 0 END) AS samples, MIN(timeMs) AS firstMs, MAX(timeMs) AS lastMs,
              SUM(CASE WHEN uploaded = 0 AND (kind IN (0, 1, 2, 3, 4) OR (kind = 5 AND detail != 'trace')) THEN 1 ELSE 0 END) AS pending, MAX(mode) AS mode,
              SUM(CASE WHEN kind = 1 THEN 1 ELSE 0 END) AS pings, SUM(CASE WHEN kind = 3 THEN 1 ELSE 0 END) AS disc,
              SUM(CASE WHEN kind = 4 THEN 1 ELSE 0 END) AS traces, SUM(CASE WHEN kind = 7 THEN 1 ELSE 0 END) AS noiseReadings
              FROM wardrive_samples GROUP BY session ORDER BY session DESC""")
    fun wardriveSessions(): Flow<List<WardriveSession>>
    @Query("DELETE FROM wardrive_samples WHERE session = :session") suspend fun deleteWardriveSession(session: Long)

    @Query("UPDATE nodes SET ignored = :ignored WHERE `key` = :key") suspend fun setIgnored(key: String, ignored: Boolean)
    @Query("SELECT * FROM messages WHERE text LIKE '%' || :q || '%' AND emoji = 0 ORDER BY timeMs DESC LIMIT 200") suspend fun searchMessages(q: String): List<MessageEntity>
    @Query("DELETE FROM messages WHERE rowId = :rowId") suspend fun deleteMessage(rowId: Long)
    /** Every message of one chat, from the chat list's long-press menu. */
    @Query("DELETE FROM messages WHERE conversation = :c") suspend fun deleteConversation(c: String)
    @Query("SELECT MAX(timeMs) FROM messages WHERE conversation = :c") suspend fun lastTime(c: String): Long?

    @Upsert suspend fun upsertChannel(c: ChannelEntity)
    @Query("SELECT * FROM channels ORDER BY createdMs DESC") fun channels(): Flow<List<ChannelEntity>>
    @Query("SELECT * FROM channels") suspend fun channelsNow(): List<ChannelEntity>
    @Query("DELETE FROM channels WHERE id = :id") suspend fun deleteChannel(id: String)
}

@Database(entities = [MessageEntity::class, NodeEntity::class, TelemetryEntity::class, RangeTestEntity::class, TrackPointEntity::class,
    RouteEntity::class, GeofenceEntity::class, ChannelEntity::class, WaypointEntity::class, WardriveSampleEntity::class], version = 6, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): MeshDao
    companion object {
        const val NAME = "highbridge.db"
        /** 1 → 2: replies and reactions, ignored nodes and altitude, shared waypoints, wardriving. */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `replyTo` TEXT")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `emoji` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `nodes` ADD COLUMN `ignored` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `nodes` ADD COLUMN `altM` INTEGER")
                db.execSQL("CREATE TABLE IF NOT EXISTS `waypoints` (`key` TEXT NOT NULL, `protocol` TEXT NOT NULL, `wid` INTEGER NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL, `icon` INTEGER NOT NULL, `expireMs` INTEGER NOT NULL, `fromId` TEXT NOT NULL, `timeMs` INTEGER NOT NULL, PRIMARY KEY(`key`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `wardrive_samples` (`rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `session` INTEGER NOT NULL, `protocol` TEXT NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL, `timeMs` INTEGER NOT NULL, `kind` INTEGER NOT NULL, `snr` REAL, `rssi` INTEGER, `heard` INTEGER NOT NULL, `source` TEXT, `uploaded` INTEGER NOT NULL DEFAULT 0)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_wardrive_samples_session` ON `wardrive_samples` (`session`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_wardrive_samples_uploaded` ON `wardrive_samples` (`uploaded`)")
            }
        }

        /** 2 → 3: hops and path hash size on received messages. */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `hops` INTEGER")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `pathBytes` INTEGER")
            }
        }

        /** 3 → 4: repeats heard for MeshCore channel messages. */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `repeats` TEXT")
            }
        }

        /** 4 → 5: the repeater that passed a Meshtastic message on. */
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `relay` TEXT")
            }
        }

        /**
         * 5 → 6: wardriving keeps the noise floor, how well a repeater heard us, detail and the mode, and whether a
         * sample went to an endpoint of your own. Samples from before can't go there.
         */
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `wardrive_samples` ADD COLUMN `noise` INTEGER")
                db.execSQL("ALTER TABLE `wardrive_samples` ADD COLUMN `remoteSnr` REAL")
                db.execSQL("ALTER TABLE `wardrive_samples` ADD COLUMN `detail` TEXT")
                db.execSQL("ALTER TABLE `wardrive_samples` ADD COLUMN `mode` TEXT")
                db.execSQL("ALTER TABLE `wardrive_samples` ADD COLUMN `forwarded` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `wardrive_samples` SET `forwarded` = 1")
            }
        }

        // Never wipe people's messages on an app update: every schema change gets a migration.
        fun build(ctx: Context) = Room.databaseBuilder(ctx, AppDatabase::class.java, NAME)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).fallbackToDestructiveMigrationOnDowngrade().build()
    }
}

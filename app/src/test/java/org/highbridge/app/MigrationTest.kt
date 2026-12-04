// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.highbridge.app.data.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** An app update must keep people's messages: data from each older version survives the move to the next. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun v1ToV2KeepsMessagesAndNodes() {
        helper.createDatabase("mig.db", 1).apply {
            execSQL("INSERT INTO messages (packetId, protocol, conversation, fromId, fromName, text, timeMs, outgoing, status, viaBridge, read) " +
                "VALUES ('!1', 'MESHTASTIC', 'MESHTASTIC:ch:0', '!a', 'IRVP', 'Hello from v1', 1, 0, 4, 0, 1)")
            execSQL("INSERT INTO nodes (`key`, protocol, id, shortName, longName, lastHeardMs, favorite) VALUES ('MESHTASTIC:!a', 'MESHTASTIC', '!a', 'IRVP', 'Irvine Park', 1, 1)")
            close()
        }
        val db = helper.runMigrationsAndValidate("mig.db", 2, true, AppDatabase.MIGRATION_1_2)
        db.query("SELECT text, emoji, replyTo FROM messages").use { c -> c.moveToFirst(); assertEquals("Hello from v1", c.getString(0)); assertEquals(0, c.getInt(1)) }
        db.query("SELECT favorite, ignored FROM nodes").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)); assertEquals(0, c.getInt(1)) }
        db.query("SELECT COUNT(*) FROM wardrive_samples").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
    }

    @Test fun v2ToV3AddsHopsAndKeepsMessages() {
        helper.createDatabase("mig3.db", 2).apply {
            execSQL("INSERT INTO messages (packetId, protocol, conversation, fromId, fromName, text, timeMs, outgoing, status, viaBridge, read, emoji) " +
                "VALUES ('mc-1', 'MESHCORE', 'MESHCORE:ch:0', 'name:Ann', 'Ann', 'Hello from v2', 1, 0, 4, 0, 1, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate("mig3.db", 3, true, AppDatabase.MIGRATION_2_3)
        db.query("SELECT text, hops, pathBytes FROM messages").use { c -> c.moveToFirst(); assertEquals("Hello from v2", c.getString(0)); assertEquals(true, c.isNull(1)); assertEquals(true, c.isNull(2)) }
        db.execSQL("UPDATE messages SET hops = 3, pathBytes = 2")
        db.query("SELECT hops, pathBytes FROM messages").use { c -> c.moveToFirst(); assertEquals(3, c.getInt(0)); assertEquals(2, c.getInt(1)) }
    }

    @Test fun v3ToV4AddsRepeatsAndKeepsMessages() {
        helper.createDatabase("mig4.db", 3).apply {
            execSQL("INSERT INTO messages (packetId, protocol, conversation, fromId, fromName, text, timeMs, outgoing, status, viaBridge, read, emoji, hops) " +
                "VALUES ('mc-out-5-1', 'MESHCORE', 'MESHCORE:ch:0', 'me', 'You', 'Hello from v3', 1, 1, 1, 0, 1, 0, 2)")
            close()
        }
        val db = helper.runMigrationsAndValidate("mig4.db", 4, true, AppDatabase.MIGRATION_3_4)
        db.query("SELECT text, hops, repeats FROM messages").use { c -> c.moveToFirst(); assertEquals("Hello from v3", c.getString(0)); assertEquals(2, c.getInt(1)); assertEquals(true, c.isNull(2)) }
        db.execSQL("UPDATE messages SET repeats = '1|6.5|-97|1a,2b'")
        db.query("SELECT repeats FROM messages").use { c -> c.moveToFirst(); assertEquals("1|6.5|-97|1a,2b", c.getString(0)) }
    }

    @Test fun v4ToV5AddsRelayAndKeepsMessages() {
        val db = helper.createDatabase("mig5.db", 4).apply {
            execSQL("INSERT INTO messages (packetId, protocol, conversation, fromId, fromName, text, timeMs, outgoing, status, viaBridge, read, emoji, hops, repeats) " +
                "VALUES ('!5', 'MESHTASTIC', 'MESHTASTIC:ch:0', '!a', 'IRVP', 'Hello from v4', 1, 0, 4, 0, 1, 0, 1, NULL)")
        }
        AppDatabase.MIGRATION_4_5.migrate(db)
        db.query("SELECT text, hops, relay FROM messages").use { c -> c.moveToFirst(); assertEquals("Hello from v4", c.getString(0)); assertEquals(1, c.getInt(1)); assertEquals(true, c.isNull(2)) }
        db.execSQL("UPDATE messages SET relay = 'a7'")
        db.query("SELECT relay FROM messages").use { c -> c.moveToFirst(); assertEquals("a7", c.getString(0)) }
        db.close()
    }
}

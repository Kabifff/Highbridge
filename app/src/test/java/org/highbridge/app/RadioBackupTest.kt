// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.runBlocking
import org.highbridge.app.flasher.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.InflaterInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Backups, restores and USB installs against pretend radios, and the saved release lists. */
class RadioBackupTest {
    private fun le(vararg v: Int) = ByteBuffer.allocate(4 * v.size).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putInt(it) } }.array()

    /** An ESP32 whose bootloader accepts Espressif's stub, after which it answers as the stub does. */
    private class FakeEsp(var flash: ByteArray, private val sizeId: Int = 0x164020) : EspPort {
        val out = ByteArrayOutputStream(); var stub = false; var spoil = false; var restarted = false
        private val frame = ByteArrayOutputStream(); private var esc = false; private var inFrame = false
        private val regs = HashMap<Int, Int>(); private val packed = ByteArrayOutputStream(); private var reading = -1
        private fun slip(b: ByteArray) { out.write(0xC0); b.forEach { when (it.toInt() and 0xFF) { 0xC0 -> { out.write(0xDB); out.write(0xDC) }; 0xDB -> { out.write(0xDB); out.write(0xDD) }; else -> out.write(it.toInt()) } }; out.write(0xC0) }
        private fun reply(op: Int, value: Int = 0, body: ByteArray = ByteArray(0)) { val st = if (stub) 2 else 4
            slip(ByteBuffer.allocate(8 + body.size + st).order(ByteOrder.LITTLE_ENDIAN).put(1).put(op.toByte()).putShort((body.size + st).toShort()).putInt(value).put(body).array()) }
        private fun nextPart() { val n = minOf(0x1000, flash.size - reading); val p = flash.copyOfRange(reading, reading + n); reading += n; if (spoil && reading > 0x2000) { p[5] = (p[5] + 1).toByte(); spoil = false }; slip(p) }
        private fun handle(p: ByteArray) {
            if (reading >= 0 && p.size == 4) { if (reading < flash.size) nextPart() else { reading = -1; slip(MessageDigest.getInstance("MD5").digest(flash)) }; return }
            val bb = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN); val op = p[1].toInt() and 0xFF
            when (op) {
                0x08 -> repeat(8) { reply(op) }
                0x09 -> { val a = bb.getInt(8); val v = bb.getInt(12); if (a == 0x3FF42000 && v and (1 shl 18) != 0) { regs[a] = 0; regs[0x3FF42080] = sizeId } else regs[a] = v; reply(op) }
                0x0A -> { val a = bb.getInt(8); reply(op, regs[a] ?: if (a == 0x40001000) 0x00f01d83 else 0) }
                0x06 -> { reply(op); stub = true; slip("OHAI".toByteArray()) }
                0x10 -> { packed.reset(); reply(op) }
                0x11 -> { packed.write(p, 8 + 16, bb.getInt(8)); reply(op) }
                0x12 -> { flash = InflaterInputStream(packed.toByteArray().inputStream()).readBytes(); reply(op) }
                0x13 -> reply(op, 0, MessageDigest.getInstance("MD5").digest(flash))
                0xD0 -> { flash.fill(-1); reply(op) }
                0xD2 -> { reply(op); reading = 0; nextPart() }
                else -> reply(op)
            }
        }
        override fun write(data: ByteArray, timeoutMs: Int) = data.forEach { x ->
            val v = x.toInt() and 0xFF
            if (v == 0xC0) { if (inFrame && frame.size() > 0) { handle(frame.toByteArray()); frame.reset(); inFrame = false } else { inFrame = true; frame.reset() } }
            else if (esc) { frame.write(if (v == 0xDC) 0xC0 else 0xDB); esc = false } else if (v == 0xDB) esc = true else frame.write(v)
        }
        override fun read(buf: ByteArray, timeoutMs: Int): Int { val a = out.toByteArray(); if (a.isEmpty()) { Thread.sleep(1); return 0 }; val n = minOf(a.size, buf.size); a.copyInto(buf, 0, 0, n); out.reset(); out.write(a, n, a.size - n); return n }
        override fun setDtr(on: Boolean) {}; override fun setRts(on: Boolean) { restarted = true }; override fun setBaud(baud: Int) {}; override fun purge() { out.reset() }
    }
    private fun sample(n: Int) = ByteArray(n) { (it * 31 + it / 251).toByte() }

    @Test fun esp32BackupEraseRestore() = runBlocking {
        val original = sample(0x10000); val radio = FakeEsp(original.copyOf()); val f = EspRomFlasher(radio, false) {}
        assertEquals("ESP32", f.connect()); f.startStub(); f.speedUp()
        assertEquals(4 * 1024 * 1024, f.flashSize())
        var last = 0f; assertArrayEquals(original, f.readAll(original.size) { last = it }); assertEquals(1f, last)
        f.eraseAll(); assertTrue(radio.flash.all { it == (-1).toByte() })
        f.writeAll(original) {}; assertArrayEquals(original, radio.flash)
        radio.spoil = true; assertTrue("a damaged copy is refused", runCatching { f.readAll(original.size) {} }.isFailure)
    }

    @Test fun wrongFilesAreRefused() {
        val s3 = ByteArray(64).also { it[0] = 0xE9.toByte(); it[12] = 9 }
        assertNull(EspRomFlasher.imageProblem(s3, 0, "ESP32-S3")); assertNotNull(EspRomFlasher.imageProblem(s3, 0x10000, "ESP32")); assertNull(EspRomFlasher.imageProblem(ByteArray(64), 0, "ESP32"))
        val old = ByteArray(0x1100).also { it[0x1000] = 0xE9.toByte() }; assertNull(EspRomFlasher.imageProblem(old, 0, "ESP32")); assertNotNull(EspRomFlasher.imageProblem(old, 0, "ESP32-C3"))
        assertEquals(8 shl 20, EspRomFlasher.flashSizeOf(0x174020)); assertNull(EspRomFlasher.flashSizeOf(0)); assertNull(EspRomFlasher.flashSizeOf(0xFFFFFF))
    }

    @Test fun stubsAreInTheApp() { for (c in listOf("esp32", "esp32s2", "esp32s3", "esp32c3", "esp32c6")) assertNotNull(c, EspRomFlasher::class.java.getResource("/esp-stubs/$c.json")) }

    /** An nRF52 bootloader that checks every packet, and misses some of them. */
    private class FakeNrf(private val loseEvery: Int = 0, private val dead: Boolean = false) : EspPort {
        private val out = ByteArrayOutputStream(); private val frame = ByteArrayOutputStream(); private var inFrame = false; private var esc = false
        private var expect = 1; private var count = 0; val payloads = mutableListOf<ByteArray>(); var bad = 0
        private fun handle(p: ByteArray) {
            if (dead || loseEvery > 0 && ++count % loseEvery == 0) return
            val body = p.copyOf(p.size - 2); val crc = (p[p.size - 2].toInt() and 0xFF) or ((p[p.size - 1].toInt() and 0xFF) shl 8)
            val h = p.take(4).sumOf { it.toInt() and 0xFF } and 0xFF; val len = ((p[1].toInt() and 0xF0) shr 4) or ((p[2].toInt() and 0xFF) shl 4)
            if (Nrf52Dfu.crc16(body) != crc || h != 0 || len != body.size - 4) { bad++; return }
            val seq = p[0].toInt() and 7
            if (seq == expect) { payloads += body.copyOfRange(4, body.size); expect = (expect + 1) % 8 }
            val a = expect shl 3; out.write(byteArrayOf(0xC0.toByte(), a.toByte(), 0, 0, (-a).toByte(), 0xC0.toByte()))
        }
        override fun write(data: ByteArray, timeoutMs: Int) = data.forEach { x ->
            val v = x.toInt() and 0xFF
            if (v == 0xC0) { if (inFrame && frame.size() > 0) { handle(frame.toByteArray()); frame.reset(); inFrame = false } else { inFrame = true; frame.reset() } }
            else if (esc) { frame.write(if (v == 0xDC) 0xC0 else 0xDB); esc = false } else if (v == 0xDB) esc = true else frame.write(v)
        }
        override fun read(buf: ByteArray, timeoutMs: Int): Int { val a = out.toByteArray(); if (a.isEmpty()) { Thread.sleep(1); return 0 }; val n = minOf(a.size, buf.size); a.copyInto(buf, 0, 0, n); out.reset(); out.write(a, n, a.size - n); return n }
        override fun setDtr(on: Boolean) {}; override fun setRts(on: Boolean) {}; override fun setBaud(baud: Int) {}; override fun purge() { out.reset() }
    }

    @Test fun nrf52Install() = runBlocking {
        assertEquals(0x29B1, Nrf52Dfu.crc16("123456789".toByteArray()))
        val fw = sample(5000).also { it[3] = 0xC0.toByte(); it[4] = 0xDB.toByte() }; val p = Nrf52Package(byteArrayOf(1, 2, 3), fw)
        for (lose in listOf(0, 5)) {
            val r = FakeNrf(lose); var last = 0f; Nrf52Dfu(r, {}, 0.02).install(p) { last = it }
            assertEquals(1f, last); assertEquals(0, r.bad); assertArrayEquals(le(3, 4, 0, 0, fw.size), r.payloads.first()); assertArrayEquals(le(1) + byteArrayOf(1, 2, 3, 0, 0), r.payloads[1]); assertArrayEquals(le(5), r.payloads.last())
            assertArrayEquals(fw, r.payloads.drop(2).dropLast(1).fold(ByteArray(0)) { a, b -> a + b.copyOfRange(4, b.size) })
        }
        assertTrue(runCatching { Nrf52Dfu(FakeNrf(dead = true), {}, 0.02).install(p) {} }.exceptionOrNull() is Nrf52Dfu.NoAnswer)
    }

    private fun uf2(pages: Map<Int, ByteArray>): ByteArray { val out = ByteArrayOutputStream()
        pages.entries.forEachIndexed { i, (at, d) -> val b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN); intArrayOf(0x0A324655, 0x9E5D5157.toInt(), 0x2000, at, 256, i, pages.size, 0xADA52840.toInt()).forEach { b.putInt(it) }; b.put(d.copyOf(256)); b.putInt(508, 0x0AB16F30); out.write(b.array()) }
        return out.toByteArray() }

    @Test fun nrf52Packages() {
        val dir = Files.createTempDirectory("hb").toFile()
        try {
            val info = ByteArray(256).also { le(0x51B1E5DB, 0x26000, 0x00B6).copyInto(it, 4) }; val app = sample(512)
            val p = Nrf52Package.fromBackup(uf2(mapOf(0x3000 to info, 0x26000 to app.copyOf(256), 0x26100 to app.copyOfRange(256, 512))))
            assertArrayEquals(app, p.firmware); assertEquals(14, p.initPacket.size); assertEquals(0xB6.toByte(), p.initPacket[10]); assertEquals(Nrf52Dfu.crc16(app), (p.initPacket[12].toInt() and 0xFF) or ((p.initPacket[13].toInt() and 0xFF) shl 8))
            assertTrue(runCatching { Nrf52Package.fromBackup(uf2(mapOf(0x26000 to app))) }.isFailure); assertTrue(runCatching { Nrf52Package.fromBackup(uf2(mapOf(0x3000 to info))) }.isFailure)
            fun zip(manifest: String) = File(dir, "p.zip").also { f -> ZipOutputStream(f.outputStream()).use { z -> for ((n, d) in listOf("manifest.json" to manifest.toByteArray(), "a.bin" to app, "a.dat" to byteArrayOf(9))) { z.putNextEntry(ZipEntry(n)); z.write(d) } } }
            Nrf52Package.read(zip("""{"manifest":{"application":{"bin_file":"a.bin","dat_file":"a.dat"}}}""")).let { assertArrayEquals(app, it.firmware); assertArrayEquals(byteArrayOf(9), it.initPacket) }
            assertTrue(runCatching { Nrf52Package.read(zip("""{"manifest":{"bootloader":{}}}""")) }.isFailure)
        } finally { dir.deleteRecursively() }
    }

    @Test fun backupsOnDisk() {
        val dir = Files.createTempDirectory("hb").toFile()
        try {
            val b = RadioBackups(dir); val image = sample(4000).also { "\u0000v1.11.0-6d32193\u0000".toByteArray().copyInto(it, 1000) }
            val one = b.save(image, "Heltec V3 / A", false, 1_800_000_000_000); val two = b.save(uf2(mapOf(0x26000 to ByteArray(256))), "RAK4631", true, 1_800_000_100_000)
            assertEquals("MeshCore v1.11.0", one.firmware); assertEquals(listOf("RAK4631", "Heltec V3 A"), b.list().map { it.board }); assertTrue(two.isUf2); assertArrayEquals(image, b.list().last().file.readBytes())
            assertEquals("Meshtastic 2.7.15", RadioBackups.describe("x 2.7.15.567b8ea y".toByteArray())); assertNull(RadioBackups.describe(ByteArray(100)))
            assertTrue(runCatching { b.save(image, "x", true) }.isFailure); b.delete(one); b.delete(two); assertTrue(dir.list()!!.isEmpty()); assertEquals("radio", RadioBackups.safeName("../"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun releaseListsAndSources() {
        val dir = Files.createTempDirectory("hb").toFile(); val before = UpdateChecker.cacheDir
        try {
            UpdateChecker.cacheDir = dir; val now = System.currentTimeMillis(); val day = 86_400_000L
            assertEquals("a", UpdateChecker.cached("u", now) { "a" }); assertFalse(UpdateChecker.fromCache)
            assertEquals("a", UpdateChecker.cached("u", now + day) { error("offline") }); assertTrue(UpdateChecker.fromCache)
            assertEquals("b", UpdateChecker.cached("u", now) { "b" }); assertFalse(UpdateChecker.fromCache)
            assertTrue(runCatching { UpdateChecker.cached("u", now + 40 * day) { error("offline") } }.isFailure); assertTrue(runCatching { UpdateChecker.cached("other", now) { error("offline") } }.isFailure)
            assertEquals("a-b/c.d", UpdateChecker.parseSource(" https://github.com/a-b/c.d/releases ")); assertEquals("a/b", UpdateChecker.parseSource("a/b.git"))
            for (bad in listOf("", "abc", "a/..", "a b/c", "https://evil.org/a/b?x")) assertTrue(bad, UpdateChecker.parseSource(bad).let { it == null || !it.contains("..") && it.count { c -> c == '/' } == 1 })
            UpdateChecker.setSources("a/b\njunk\na/b\nc/d"); assertEquals(listOf("a/b", "c/d"), UpdateChecker.customSources); assertTrue("a/b" in UpdateChecker.projects()); assertEquals("MeshCore", UpdateChecker.kind("a/b")); assertEquals("RNode", UpdateChecker.kind("RNode"))
        } finally { UpdateChecker.cacheDir = before; UpdateChecker.setSources(null); dir.deleteRecursively() }
    }
}

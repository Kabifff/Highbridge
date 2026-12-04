// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshcore

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Emoji reactions in the text form other MeshCore apps use. MeshCore has no reaction field, so a reaction is an
 * ordinary message that names its target by a short hash every receiver can work out for itself:
 *
 *  - channel: `@[target sender]👍` + newline + hash (older apps put the emoji first: `👍@[target sender]`)
 *  - private chat: `👍` + newline + hash
 *  - room server: `@[author key prefix]👍` + newline + hash
 *
 * The hash is SHA-256 over the target's UTF-8 text and its sender's 4-byte little-endian send time (room posts,
 * which carry no send time of their own, use a 0x01 byte and the text instead); its first 5 bytes are written as
 * 8 characters of Crockford base 32. Two shorter forms some apps send (`r:` + a 4-digit hash + an emoji number,
 * and `r:` + time_namehash_texthash + emoji) are read too.
 */
object MeshReactions {
    private const val ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz"

    /** Where a message lives: its channel, private chat or room. */
    enum class Kind { CHANNEL, DIRECT, ROOM }

    fun hash(text: String, timestamp: Int): String =
        encode(sha(text.toByteArray(Charsets.UTF_8) + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(timestamp).array()))

    /** For room posts, which have no sender time. */
    fun untimedHash(text: String): String = encode(sha(byteArrayOf(1) + text.toByteArray(Charsets.UTF_8)))

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

    /** First 5 bytes as 8 base-32 characters, most significant bits first. */
    fun encode(b: ByteArray): String {
        var v = 0L
        for (i in 0 until 5) v = (v shl 8) or (b[i].toLong() and 0xFF)
        return buildString { for (shift in 35 downTo 0 step 5) append(ALPHABET[((v shr shift) and 31).toInt()]) }
    }

    /** Lower case, with the letters people mistake for digits (O, I, L) read as 0 and 1. Null if it isn't a hash. */
    fun normalize(h: String): String? {
        if (h.length != 8) return null
        val out = StringBuilder(8)
        for (ch in h.lowercase()) out.append(when (ch) { 'o' -> '0'; 'i', 'l' -> '1'; else -> if (ch in ALPHABET) ch else return null })
        return out.toString()
    }

    /** A reaction read from a message's text. */
    sealed interface Parsed {
        val emoji: String
        /** The usual form. [targetSender] is the target's sender name (channel) or key prefix (room); null in a private chat. */
        data class Hashed(override val emoji: String, val hash: String, val targetSender: String?) : Parsed
        /** `r:abcd:05`: a 16-bit hash of time, sender name and the first 5 characters, and an emoji number. */
        data class Short(override val emoji: String, val hash16: String) : Parsed
        /** `r:<ms>_<namehash>_<texthash>:👍`. */
        data class Stamped(override val emoji: String, val timestamp: Long, val nameHash: Long, val textHash: Long) : Parsed
    }

    /** The reaction [text] carries, or null if it's an ordinary message. */
    fun parse(text: String, kind: Kind): Parsed? {
        parseShort(text)?.let { return it }
        parseStamped(text)?.let { return it }
        val nl = text.lastIndexOf('\n')
        if (nl < 1) return null
        val hash = normalize(text.substring(nl + 1)) ?: return null
        val head = text.substring(0, nl)
        return when (kind) {
            Kind.DIRECT -> if (head.contains("@[") || !isSingleEmoji(head)) null else Parsed.Hashed(head, hash, null)
            Kind.CHANNEL, Kind.ROOM -> {
                val at = head.indexOf("@[")
                if (at < 0) return null
                val (emoji, sender) = if (at == 0) {
                    val close = head.indexOf(']', 2)
                    if (close < 0) return null
                    head.substring(close + 1) to head.substring(2, close)
                } else {
                    if (kind == Kind.ROOM || !head.endsWith("]")) return null
                    head.substring(0, at) to head.substring(at + 2, head.length - 1)
                }
                if (sender.isEmpty() || !isSingleEmoji(emoji)) null else Parsed.Hashed(emoji, hash, sender)
            }
        }
    }

    private fun parseShort(text: String): Parsed.Short? {
        if (text.length != 9 || !text.startsWith("r:") || text[6] != ':') return null
        val h = text.substring(2, 6); val i = text.substring(7)
        if (!h.all { it in '0'..'9' || it in 'a'..'f' } || !i.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return EMOJI_TABLE.getOrNull(i.toInt(16))?.let { Parsed.Short(it, h) }
    }

    private fun parseStamped(text: String): Parsed.Stamped? {
        if (!text.startsWith("r:")) return null
        val colon = text.lastIndexOf(':')
        if (colon <= 2) return null
        val parts = text.substring(2, colon).split('_')
        val emoji = text.substring(colon + 1)
        if (parts.size != 3 || emoji.isEmpty()) return null
        val ms = parts[0].toLongOrNull() ?: return null
        val n = parts[1].toLongOrNull() ?: return null
        val t = parts[2].toLongOrNull() ?: return null
        if (ms < 0 || ms / 1000 > 0xFFFFFFFFL) return null
        return Parsed.Stamped(emoji, ms / 1000, n, t)
    }

    /** The text to send for a reaction with [emoji] to [target]. */
    fun wireText(target: ReactionIndex.Target, emoji: String): String = when (target.kind) {
        Kind.DIRECT -> "$emoji\n${target.hash}"
        Kind.CHANNEL, Kind.ROOM -> "@[${target.sender.orEmpty()}]$emoji\n${target.hash}"
    }

    /**
     * True when [s] is one emoji: a base symbol with its variation selector, skin tone, keycap or tag marks, or
     * several joined by zero-width joiners, or a flag (two regional letters). Text that only starts with an emoji isn't.
     */
    fun isSingleEmoji(s: String): Boolean {
        if (s.isEmpty() || s.length > 40) return false
        val cps = s.codePoints().toArray()
        var i = 0
        var bases = 0
        if (cps.size == 2 && cps.all { it in 0x1F1E6..0x1F1FF }) return true
        if (cps[0] in '0'.code..'9'.code || cps[0] == '#'.code || cps[0] == '*'.code) {
            // Keycaps: digit, optional VS16, then the enclosing keycap mark.
            return (cps.size == 2 && cps[1] == 0x20E3) || (cps.size == 3 && cps[1] == 0xFE0F && cps[2] == 0x20E3)
        }
        while (i < cps.size) {
            val c = cps[i]
            when {
                c == 0x200D -> { if (i == 0 || i == cps.lastIndex || !isBase(cps[i + 1])) return false; i += 2; continue }
                c == 0xFE0F || c == 0xFE0E || c in 0x1F3FB..0x1F3FF || c in 0xE0020..0xE007F || c == 0x20E3 -> if (i == 0) return false
                isBase(c) -> bases++
                else -> return false
            }
            i++
        }
        return bases == 1
    }

    private fun isBase(c: Int) = c in 0x1F000..0x1FAFF || c in 0x2100..0x2BFF || c in 0x2300..0x23FF || c == 0x00A9 || c == 0x00AE ||
        c == 0x203C || c == 0x2049 || c == 0x3030 || c == 0x303D || c == 0x3297 || c == 0x3299

    /** The string hash those apps use (Jenkins one-at-a-time over UTF-16 units, 30 bits, never 0). */
    fun dartHash(s: String): Long {
        var h = 0L
        for (u in s) {
            h = (h + u.code) and 0xFFFFFFFFL
            h = (h + (h shl 10)) and 0xFFFFFFFFL
            h = h xor (h ushr 6)
        }
        h = (h + (h shl 3)) and 0xFFFFFFFFL
        h = h xor (h ushr 11)
        h = (h + (h shl 15)) and 0xFFFFFFFFL
        h = h and ((1L shl 30) - 1)
        return if (h == 0L) 1 else h
    }

    /** The 16-bit form: send time in decimal, then the sender name (channels only), then the first 5 characters. */
    fun shortHash(timestamp: Int, senderName: String?, text: String): String =
        "%04x".format(dartHash(Integer.toUnsignedString(timestamp) + senderName.orEmpty() + text.take(5)) and 0xFFFF)

    /** The emoji numbers of the short form. */
    val EMOJI_TABLE: List<String> = listOf(
        "👍", "❤️", "😂", "🎉", "👏", "🔥",
        "😀", "😃", "😄", "😁", "😅", "😂", "🤣", "😊", "😇", "🙂", "🙃", "😉", "😌", "😍", "🥰", "😘",
        "😗", "😙", "😚", "😋", "😛", "😝", "😜", "🤪", "🤨", "🧐", "🤓", "😎", "🥸", "🤩", "🥳", "😏",
        "😒", "😞", "😔", "😟", "😕", "🙁", "😣", "😖", "😫", "😩", "🥺", "😢", "😭", "😤", "😠", "😡",
        "🤬", "🤯", "😳", "🥵", "🥶", "😱", "😨", "😰", "😥", "😓", "🤗", "🤔", "🤭", "🤫", "🤥", "😶",
        "👍", "👎", "👊", "✊", "🤛", "🤜", "🤞", "✌️", "🤟", "🤘", "👌", "🤌", "🤏", "👈", "👉", "👆",
        "👇", "☝️", "👋", "🤚", "🖐️", "✋", "🖖", "👏", "🙌", "👐", "🤲", "🤝", "🙏", "✍️", "💅", "🤳",
        "💪",
        "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "🤎", "💔", "❤️‍🔥", "❤️‍🩹", "💕", "💞", "💓", "💗",
        "💖", "💘", "💝", "💟", "💌", "💢", "💥", "💫", "💦", "💨", "🕳️", "💬", "👁️‍🗨️", "🗨️", "🗯️", "💭",
        "🎉", "🎊", "🎈", "🎁", "🎀", "🪅", "🪆", "🏆", "🥇", "🥈", "🥉", "⚽", "⚾", "🥎", "🏀", "🏐",
        "🏈", "🏉", "🎾", "🥏", "🎳", "🏏", "🏑", "🏒", "🥍", "🏓", "🏸", "🥊", "🥋", "🥅", "⛳", "🔥",
        "⭐", "🌟", "✨", "⚡", "💡", "🔦", "🏮", "🪔", "📱", "💻", "⌚", "📷", "📺", "📻", "🎵", "🎶",
        "🚀",
    )
}

/**
 * The messages a reaction can point at, newest last, and the reactions still waiting for theirs (on a mesh a
 * reaction often arrives before the message it answers). Thread-safe.
 */
class ReactionIndex(private val capacity: Int = 4000, private val waitMs: Long = 6 * 3_600_000L, val clock: () -> Long = System::currentTimeMillis) {
    /** [scope] is "ch:<slot>", "dm:<contact>" or "room:<contact>"; [sender] the channel sender name or the room author's key prefix. */
    data class Target(val packetId: String, val kind: MeshReactions.Kind, val scope: String, val sender: String?, val text: String, val timestamp: Int) {
        val hash: String by lazy { if (kind == MeshReactions.Kind.ROOM) MeshReactions.untimedHash(text) else MeshReactions.hash(text, timestamp) }
    }
    /** A reaction waiting for its message, with what's needed to deliver it once the message turns up. */
    data class Waiting<T>(val scope: String, val reaction: MeshReactions.Parsed.Hashed, val payload: T, val atMs: Long)

    private val targets = ArrayDeque<Target>()
    private val byPacket = HashMap<String, Target>()
    private val waiting = ArrayList<Waiting<*>>()
    private val seen = LinkedHashSet<String>()

    @Synchronized fun add(t: Target) {
        if (byPacket.containsKey(t.packetId)) return
        targets.addLast(t); byPacket[t.packetId] = t
        while (targets.size > capacity) targets.removeFirst().let { byPacket.remove(it.packetId) }
    }

    @Synchronized fun target(packetId: String): Target? = byPacket[packetId]

    /**
     * The message [r] points at in [scope], newest copy first. When the reaction names whose message it is, only that
     * person's message (or one whose author isn't known) counts: room hashes come from the text alone, so two people's
     * identical posts share one, and the reaction must not land on the wrong one while the right one is still on its way.
     */
    @Synchronized fun find(scope: String, r: MeshReactions.Parsed): Target? {
        val inScope = targets.asReversed().asSequence().filter { it.scope == scope }
        return when (r) {
            is MeshReactions.Parsed.Hashed -> inScope.firstOrNull { it.hash == r.hash && senderMatches(it, r.targetSender) }
            is MeshReactions.Parsed.Short -> inScope.take(400).firstOrNull {
                MeshReactions.shortHash(it.timestamp, if (it.kind == MeshReactions.Kind.CHANNEL) it.sender else null, it.text) == r.hash16
            }
            is MeshReactions.Parsed.Stamped -> inScope.take(400).firstOrNull {
                kotlin.math.abs((it.timestamp.toLong() and 0xFFFFFFFFL) - r.timestamp) <= 600 && MeshReactions.dartHash(it.text) == r.textHash &&
                    (it.sender == null || it.kind != MeshReactions.Kind.CHANNEL || MeshReactions.dartHash(it.sender) == r.nameHash)
            }
        }
    }

    private fun senderMatches(t: Target, s: String?): Boolean {
        if (s == null || t.sender == null) return true
        return if (t.kind == MeshReactions.Kind.ROOM) t.sender.startsWith(s, ignoreCase = true) || s.startsWith(t.sender, ignoreCase = true)
        else t.sender == s
    }

    /**
     * False the second time the same person sends the same emoji for the same message (relays repeat them). [key]
     * names the message; for a hashed reaction use [hashedKey], which keeps identical posts by different authors apart.
     */
    @Synchronized fun firstTime(scope: String, key: String, reactor: String, emoji: String): Boolean {
        val k = "$scope|$key|$reactor|$emoji"
        if (!seen.add(k)) return false
        while (seen.size > 4000) seen.remove(seen.first())
        return true
    }

    /** The [firstTime] key of a hashed reaction: its hash and whose message it names (rooms share hashes across authors). */
    fun hashedKey(r: MeshReactions.Parsed.Hashed): String = r.hash + "|" + r.targetSender?.lowercase().orEmpty()

    /** Keeps the newest 300 waiting reactions; each waits up to [waitMs] (six hours) for its message. */
    @Synchronized fun wait(w: Waiting<*>) {
        expire()
        waiting.add(w)
        while (waiting.size > 300) waiting.removeAt(0)
    }

    /** Takes the waiting reactions [t] answers. One that waited longer than [waitMs] is dropped instead. */
    @Synchronized fun claim(t: Target): List<Waiting<*>> {
        expire()
        val hit = waiting.filter { it.scope == t.scope && it.reaction.hash == t.hash && senderMatches(t, it.reaction.targetSender) }
        waiting.removeAll(hit.toSet())
        return hit
    }

    @Synchronized fun waitingCount(): Int { expire(); return waiting.size }

    private fun expire() { val now = clock(); waiting.removeAll { now - it.atMs > waitMs } }
}

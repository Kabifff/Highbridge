// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.Properties

/**
 * Takes out anything personal from text that may leave the device in a bug report. [basic] is for reports the
 * person reads before sending; [strict] also takes out node IDs, network and Bluetooth addresses, quoted text,
 * user folder names and the details of web links, for reports that can go without anyone reading them first.
 */
object Scrub {
    private val B64 = Regex("[A-Za-z0-9+/]{20,}={0,2}")
    private val HEX = Regex("\\b[0-9a-fA-F]{16,}\\b")
    private val EMAIL = Regex("[^\\s@<>]+@[^\\s@<>]+\\.[A-Za-z]{2,}")
    private val COORD = Regex("-?\\b\\d{1,3}\\.\\d{4,}\\b")
    private val COORD_INT = Regex("(?i)\\b(lat|lon|latitude|longitude)(_i)?\\s*[=:]\\s*-?\\d+")
    private val SECRET = Regex("(?i)\\b(password|passwd|psk|pin|private[_ ]?key|secret|token)\\b\\s*[=:]\\s*\\S+")
    private val MESSAGE = Regex("(?i)\\b(msg|text|payload)\\s*[=:]\\s*.*$")
    private val NODE = Regex("!\\b[0-9a-fA-F]{8}\\b")
    private val IPV4 = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
    private val IPV6 = Regex("\\b(?:[0-9a-fA-F]{1,4}:){3,7}[0-9a-fA-F]{1,4}\\b")
    private val MAC = Regex("\\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b")
    private val DOUBLE_QUOTED = Regex("[\"“][^\"”\\n]{1,300}[\"”]")
    private val SINGLE_QUOTED = Regex("(?<![A-Za-z])['‘][^'’\\n]{1,300}['’](?![A-Za-z])")
    private val HOME = Regex("(?i)([/\\\\](?:Users|home|Documents and Settings)[/\\\\])[^/\\\\\\s]+")
    private val LINK = Regex("(https?://[^\\s/?#]+)[^\\s]*")
    private val FRAME = Regex("^\\s*(at [\\w.$<>\\-/]+\\(.*\\)|\\.\\.\\. \\d+ more|\\.\\.\\. \\d+ common frames omitted)\\s*$")

    /** Keys and other long codes, email addresses, positions, passwords and message text. */
    fun basic(line: String): String = line
        .replace(SECRET) { it.groupValues[1] + "=[hidden]" }
        .replace(MESSAGE) { it.groupValues[1] + "=[message]" }
        .replace(COORD_INT) { it.groupValues[1] + (it.groupValues[2]) + "=[position]" }
        .replace(EMAIL, "[email]")
        // A long run of letters with no digit is a word or a name in the code (JobCancellationException), not a key.
        .replace(B64) { if (it.value.any { c -> c.isDigit() || c == '+' || c == '/' }) "[code]" else it.value }
        .replace(HEX, "[code]")
        .replace(COORD, "[position]")

    fun strict(text: String): String = text.lineSequence().joinToString("\n") { line ->
        basic(line
            .replace(LINK) { it.groupValues[1] + "/[…]" }
            .replace(HOME) { it.groupValues[1] + "[user]" }
            .replace(MAC, "[device]").replace(IPV6, "[ip]").replace(IPV4, "[ip]").replace(NODE, "[node]")
            .replace(DOUBLE_QUOTED, "[text]").replace(SINGLE_QUOTED, "[text]"))
    }

    /** A stack trace: code locations stay as they are; the error messages between them are [strict]ly cleaned. */
    fun trace(text: String): String = text.lineSequence().joinToString("\n") { if (FRAME.matches(it)) it else strict(it) }
}

/**
 * What the app did recently, kept on this device only, for bug reports: connections, screens, errors and timings.
 * Callers write plain facts, never names, message text, positions or keys, and every line is cleaned again here.
 * The lines also go to a small file, so a freeze found on the next start still shows what led up to it.
 */
object ActivityLog {
    private const val MAX = 300
    private val lines = ArrayDeque<String>()
    @Volatile private var file: File? = null
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "hb-activity").apply { isDaemon = true } }
    /** The end of the previous run's log, read once at start. */
    @Volatile var previousRun: List<String> = emptyList(); private set

    fun start(dir: File) {
        runCatching {
            dir.mkdirs()
            val f = File(dir, "activity.log")
            previousRun = if (f.exists()) f.readLines().takeLast(MAX) else emptyList()
            f.writeText("")
            file = f
        }
    }

    fun add(tag: String, text: String) {
        val line = Instant.ofEpochMilli(System.currentTimeMillis()).toString() + " [" + tag + "] " + Scrub.strict(text).replace('\n', ' ').take(240)
        synchronized(lines) { lines.addLast(line); while (lines.size > MAX) lines.removeFirst() }
        val f = file ?: return
        io.execute {
            runCatching {
                f.appendText(line + "\n")
                if (f.length() > 96_000) f.writeText(recent().joinToString("\n", postfix = "\n"))
            }
        }
    }

    fun recent(n: Int = MAX): List<String> = synchronized(lines) { lines.toList().takeLast(n) }

    /** Forgets everything, including the file (the duress PIN and tests use this). */
    fun clear() {
        synchronized(lines) { lines.clear() }
        previousRun = emptyList()
        file?.let { f -> io.execute { runCatching { f.writeText("") } } }
    }
}

/**
 * Crash, freeze and problem reports. When something goes wrong a report is saved on the device straight away. It is
 * then sent to the developer in the background (through stpaulmesh.com, which emails it to the bug inbox and keeps
 * nothing) if the person chose "Send automatically", or offered with a Send button if they chose "Ask me" (the
 * default, so nothing leaves the device until they say so). Reports carry the error, the app's state and its recent
 * [ActivityLog], cleaned by [Scrub.strict]: no names, messages, places, keys or addresses.
 */
object CrashReports {
    enum class Kind(val word: String) { CRASH("crash"), FREEZE("freeze"), PROBLEM("problem") }
    enum class Policy(val key: String) {
        ASK("ask"), AUTO("auto"), OFF("off");
        companion object { fun of(s: String?) = entries.firstOrNull { it.key == s } ?: ASK }
    }

    data class Report(
        val id: String, val kind: Kind, val signature: String, val title: String, val version: String, val platform: String,
        val timeMs: Long, val thread: String, val trace: String, val state: String, val activity: String, val count: Int = 1,
        val source: String = "app",
    )

    /** What each app tells the reporter: where to keep reports, how to describe itself, and the person's choice. */
    class Setup(
        val dir: File, val version: String, val platform: String,
        val policy: () -> Policy, val setPolicy: (Policy) -> Unit,
        /** The app's state right now: version, device, screen, radios. Nothing personal. */
        val state: () -> String,
        /**
         * Whether an uncaught error on this thread ends the app. On Android any thread's does; on a computer only the
         * main and window threads' do, and an error on another thread is reported as a problem instead.
         */
        val fatal: (Thread) -> Boolean = { true },
    )

    const val MAX_PENDING = 25
    const val MAX_AUTO_PER_DAY = 10
    const val SAME_BUG_EVERY_MS = 24 * 3_600_000L

    @Volatile private var setup: Setup? = null
    private val _pending = MutableStateFlow<List<Report>>(emptyList())
    /** Reports saved and not sent yet, oldest first. */
    val pending: StateFlow<List<Report>> = _pending
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sending = Mutex()
    @Volatile private var soon: Job? = null
    /** Sends one report and returns the server's reference for it. Tests replace it. */
    @Volatile var sender: suspend (Report) -> Result<String> = { r -> BugReport.post(json(r), r.version) }
    /** The clock, which tests can set. */
    @Volatile var clock: () -> Long = System::currentTimeMillis
    /** A pause between reports sent in a row, so a backlog stays under the server's per-minute limit. */
    @Volatile var pauseBetweenMs = 12_000L

    /** Turns a coroutine's unexpected error into a problem report instead of a crash. */
    val handler = CoroutineExceptionHandler { _, e -> problem("Background task", e) }

    fun install(s: Setup) {
        setup = s
        runCatching { s.dir.mkdirs() }
        _pending.value = load()
        if (s.policy() == Policy.OFF) discard()
    }

    /** Records crashes from any thread, then lets the platform handle them as it would have. */
    fun catchCrashes() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is Catcher) return
        Thread.setDefaultUncaughtExceptionHandler(Catcher(previous))
    }

    private class Catcher(val previous: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching {
                if (setup?.fatal?.invoke(t) != false) { ActivityLog.add("crash", "${e.javaClass.simpleName} on ${t.name}"); record(Kind.CRASH, e, t.name) }
                else problem("Background thread", e)
            }
            previous?.uncaughtException(t, e) ?: run { System.err.println("Exception in thread \"${t.name}\""); e.printStackTrace() }
        }
    }

    /** Something went wrong that the app recovered from. [where] says what it was doing, in a few plain words. */
    fun problem(where: String, e: Throwable) {
        if (e is CancellationException) return
        ActivityLog.add("problem", "$where: ${e.javaClass.simpleName}")
        if (record(Kind.PROBLEM, e, Thread.currentThread().name, where) != null) sendSoon()
    }

    fun record(kind: Kind, e: Throwable, thread: String, where: String? = null): Report? {
        val top = topFrame(e)
        val what = e.javaClass.simpleName + (top?.let { " in $it" } ?: "")
        val title = when (kind) {
            Kind.CRASH -> "Crash: $what"
            Kind.FREEZE -> "Froze: $what"
            Kind.PROBLEM -> "Problem ${where?.let { "(${it.lowercase()})" } ?: ""}: $what".replace("  ", " ")
        }
        return save(kind, signature(e), title, thread, Scrub.trace(e.stackTraceToString()), ActivityLog.recent(150))
    }

    /** A report from a trace the app read rather than caught: a freeze, a crash in native code, or one from the watch. */
    fun recordTrace(kind: Kind, title: String, thread: String, trace: String, activity: List<String>, timeMs: Long? = null,
                    platform: String? = null, source: String = "app"): Report? {
        val frames = trace.lineSequence().map { it.trim() }.filter { it.startsWith("at ") }.take(6).map { it.substringBefore('(') }.toList()
        return save(kind, hash(listOf(kind.word, title.substringBefore(" in ")) + frames.ifEmpty { listOf(title) }), title, thread,
            Scrub.trace(trace), activity.map { Scrub.strict(it) }, timeMs, platform, source)
    }

    private fun save(kind: Kind, sig: String, title: String, thread: String, trace: String, activity: List<String>,
                     timeMs: Long? = null, platform: String? = null, source: String = "app"): Report? {
        val s = setup ?: return null
        val policy = runCatching { s.policy() }.getOrDefault(Policy.ASK)
        if (policy == Policy.OFF) return null
        if (policy == Policy.ASK && declined(sig)) return null
        synchronized(this) {
            val now = timeMs ?: clock()
            val same = _pending.value.firstOrNull { it.signature == sig && it.version == s.version && it.source == source }
            val r = same?.copy(count = same.count + 1, timeMs = now, trace = trace, activity = activity.joinToString("\n"),
                state = runCatching { s.state() }.getOrDefault(same.state))
                ?: Report(newId(now), kind, sig, title.take(150), s.version, platform ?: s.platform, now, thread.take(100),
                    trace.take(14_000), runCatching { Scrub.strict(s.state()) }.getOrDefault(""), activity.joinToString("\n").take(24_000),
                    source = source)
            write(s.dir, r)
            var list = _pending.value.filterNot { it.id == r.id } + r
            while (list.size > MAX_PENDING) { File(s.dir, list.first().id + ".report").delete(); list = list.drop(1) }
            _pending.value = list
            return r
        }
    }

    /** "Send": sends what's waiting now, whatever the daily limits say. */
    fun sendNow(approved: Set<String> = _pending.value.map { it.id }.toSet()) {
        scope.launch { flush(force = true, approved = approved) }
    }

    /** "Always send": from now on reports go in the background without asking. */
    fun sendAlways() { setup?.setPolicy?.invoke(Policy.AUTO); sendNow() }

    /** "Don't send": drops what's waiting, and doesn't ask about these same problems again. */
    fun dontSend() {
        val s = setup ?: return
        val ledger = ledger(s.dir)
        _pending.value.forEach { ledger.setProperty("declined.${it.signature}", "1") }
        saveLedger(s.dir, ledger)
        discard()
    }

    /** Remove pending reports without suppressing future occurrences. */
    fun discardPending() = discard()

    /** The person changed their choice in Settings. */
    fun policyChanged(p: Policy) {
        if (p != Policy.AUTO) { soon?.cancel(); soon = null }
        when (p) {
            Policy.OFF -> discard()
            Policy.AUTO -> sendSoon(0)
            Policy.ASK -> {}
        }
    }

    /** At start, and after a problem: sends what's waiting if the person chose "Send automatically". */
    fun sendSoon(afterMs: Long = 15_000) {
        if (setup?.policy?.invoke() != Policy.AUTO) return
        if (soon?.isActive == true) return
        soon = scope.launch { delay(afterMs); flush(force = false) }
    }

    /**
     * Sends waiting reports, oldest first. Automatic sending holds back a bug already reported from this version in
     * the last day (its later copies are counted and the count goes with the next report) and sends at most
     * [MAX_AUTO_PER_DAY] a day. Stops at the first failure (no internet, or the server is busy) and tries again later.
     */
    suspend fun flush(force: Boolean, approved: Set<String>? = null): Int = sending.withLock {
        val s = setup ?: return 0
        var sent = 0
        val ledger = ledger(s.dir)
        val now = clock()
        val recent = ledger.getProperty("sentTimes", "").split(',').mapNotNull { it.toLongOrNull() }.filter { now - it < 24 * 3_600_000L }.toMutableList()
        for (r in _pending.value.toList()) {
            val last = ledger.getProperty("sent.${r.signature}")?.split('|')
            val sameRecently = last != null && last[0] == r.version && now - (last.getOrNull(1)?.toLongOrNull() ?: 0) < SAME_BUG_EVERY_MS
            if (!force && (sameRecently || recent.size >= MAX_AUTO_PER_DAY)) continue
            if (sent > 0) delay(pauseBetweenMs)
            if (s.policy() == Policy.OFF || (!force && s.policy() != Policy.AUTO)) break
            if (approved != null && r.id !in approved) continue
            if (_pending.value.none { it.id == r.id }) continue
            val result = runCatching { sender(r) }.getOrElse { Result.failure(it) }
            if (result.isFailure) break
            recent += now; sent++
            ledger.setProperty("sent.${r.signature}", "${r.version}|$now")
            File(s.dir, r.id + ".report").delete()
            _pending.value = _pending.value.filterNot { it.id == r.id }
            ActivityLog.add("report", "Sent ${r.kind.word} report ${result.getOrNull().orEmpty()}")
        }
        ledger.setProperty("sentTimes", recent.joinToString(","))
        saveLedger(s.dir, ledger)
        sent
    }

    /** The report as plain text, exactly as it is sent (also what "What's in it?" shows). */
    fun text(r: Report): String = buildString {
        appendLine("Highbridge ${r.kind.word} report")
        appendLine("Title: ${r.title}")
        appendLine("App: Highbridge ${r.version}${if (r.source != "app") " (${r.source})" else ""}")
        appendLine("Platform: ${r.platform}")
        appendLine("Time: ${Instant.ofEpochMilli(r.timeMs)}")
        appendLine("Thread: ${r.thread}")
        appendLine("Signature: ${r.signature}" + if (r.count > 1) " (happened ${r.count} times)" else "")
        appendLine(); appendLine("== Error =="); appendLine(r.trace.trimEnd().ifBlank { "(no trace)" })
        if (r.state.isNotBlank()) { appendLine(); appendLine("== App state =="); appendLine(r.state.trimEnd()) }
        if (r.activity.isNotBlank()) { appendLine(); appendLine("== Recent activity, oldest first =="); appendLine(r.activity.trimEnd()) }
    }

    /** The report as the server expects it (version 1 of the bug report format, with the crash fields). */
    fun json(r: Report): String = "{\"v\":1,\"app\":\"Highbridge\"," + listOf(
        "kind" to r.kind.word, "version" to r.version, "platform" to r.platform, "title" to r.title,
        "details" to "Sent by the app (${r.kind.word}${if (r.count > 1) ", ${r.count} times" else ""}).",
        "steps" to "", "email" to "", "diagnostics" to r.state, "log" to "", "activity" to r.activity, "trace" to r.trace,
        "thread" to r.thread, "signature" to r.signature, "count" to r.count.toString(), "source" to r.source,
        "time" to Instant.ofEpochMilli(r.timeMs).toString(),
    ).joinToString(",") { (k, v) -> js(k) + ":" + js(v) } + "}"

    // ---------------------------------------------------------------- internals

    /** Same bug, same signature: the exception classes and the first few places in the code, without line numbers. */
    fun signature(e: Throwable): String {
        val chain = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(6).toList()
        val frames = e.stackTrace.filter { it.className.startsWith("org.highbridge") }.ifEmpty { e.stackTrace.toList() }
            .take(6).map { it.className + "." + it.methodName }
        return hash(chain.map { it.javaClass.name } + frames)
    }

    private fun topFrame(e: Throwable): String? {
        val root = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.last()
        val f = (root.stackTrace.firstOrNull { it.className.startsWith("org.highbridge") }
            ?: e.stackTrace.firstOrNull { it.className.startsWith("org.highbridge") } ?: e.stackTrace.firstOrNull()) ?: return null
        return f.className.substringAfterLast('.').substringBefore('$') + "." + f.methodName
    }

    private fun hash(parts: List<String>): String =
        MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\n").toByteArray()).take(5).joinToString("") { "%02x".format(it) }

    /** A name no waiting report has, even for several reports made in the same millisecond (called under the lock in save). */
    private fun newId(now: Long): String {
        val dir = setup?.dir
        while (true) {
            val id = "r$now-" + (1000..9999).random()
            if (_pending.value.none { it.id == id } && (dir == null || !File(dir, "$id.report").exists())) return id
        }
    }

    private fun declined(sig: String): Boolean = setup?.let { ledger(it.dir).getProperty("declined.$sig") != null } ?: false

    private fun discard() {
        val s = setup ?: return
        _pending.value.forEach { File(s.dir, it.id + ".report").delete() }
        _pending.value = emptyList()
    }

    private fun write(dir: File, r: Report) = runCatching {
        val p = Properties()
        p.setProperty("id", r.id); p.setProperty("kind", r.kind.word); p.setProperty("signature", r.signature); p.setProperty("title", r.title)
        p.setProperty("version", r.version); p.setProperty("platform", r.platform); p.setProperty("time", r.timeMs.toString())
        p.setProperty("thread", r.thread); p.setProperty("trace", r.trace); p.setProperty("state", r.state); p.setProperty("activity", r.activity)
        p.setProperty("count", r.count.toString()); p.setProperty("source", r.source)
        val tmp = File(dir, r.id + ".tmp")
        tmp.outputStream().use { p.store(it, null) }
        tmp.renameTo(File(dir, r.id + ".report")) || run { tmp.copyTo(File(dir, r.id + ".report"), true); tmp.delete() }
    }

    private fun load(): List<Report> {
        val s = setup ?: return emptyList()
        return (s.dir.listFiles { f -> f.name.endsWith(".report") } ?: emptyArray()).mapNotNull { f ->
            runCatching {
                val p = Properties(); f.inputStream().use { p.load(it) }
                Report(p.getProperty("id"), Kind.entries.first { it.word == p.getProperty("kind") }, p.getProperty("signature"),
                    p.getProperty("title"), p.getProperty("version"), p.getProperty("platform"), p.getProperty("time").toLong(),
                    p.getProperty("thread", ""), p.getProperty("trace", ""), p.getProperty("state", ""), p.getProperty("activity", ""),
                    p.getProperty("count", "1").toInt(), p.getProperty("source", "app"))
            }.getOrElse { f.delete(); null }
        }.sortedBy { it.timeMs }
    }

    private fun ledger(dir: File) = Properties().apply { runCatching { File(dir, "sent.properties").inputStream().use { load(it) } } }
    private fun saveLedger(dir: File, p: Properties) { runCatching { File(dir, "sent.properties").outputStream().use { p.store(it, null) } } }

    private fun js(s: String): String = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\""); c == '\\' -> append("\\\\"); c == '\n' -> append("\\n"); c == '\r' -> append("\\r"); c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code)); else -> append(c)
        }
        append('"')
    }

    /** Forgets the reporter's state (tests). */
    fun resetForTests() { setup = null; _pending.value = emptyList(); soon?.cancel(); soon = null }
}

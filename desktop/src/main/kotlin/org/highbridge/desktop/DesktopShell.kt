// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import org.json.JSONObject
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.Taskbar
import java.awt.image.BufferedImage
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

/**
 * What Highbridge was asked to do when it started: the taskbar's jump list, Start with Windows and a second launch
 * pass one of these on the command line.
 */
enum class LaunchCommand(val arg: String) {
    SHOW("--show"), TRAY("--tray"), CHECKIN("--checkin"), EXIT("--exit");
    companion object {
        fun parse(args: Array<String>): LaunchCommand = args.firstNotNullOfOrNull { a -> entries.firstOrNull { it.arg.equals(a, ignoreCase = true) } } ?: SHOW
    }
}

/**
 * Keeps one copy of Highbridge running per data folder. A second launch (double-clicking the shortcut again, a jump
 * list task) hands its command to the running copy over a loopback socket and quits. The port and a random token
 * are kept in the data folder, so only this user's processes can send commands.
 */
object SingleInstance {
    private const val FILE = "instance.lock"
    @Volatile private var server: ServerSocket? = null

    /** Passes [command] to a running Highbridge. True if one took it, so this copy should quit. */
    fun forward(dir: File, command: LaunchCommand): Boolean = runCatching {
        val (port, token) = File(dir, FILE).readText().trim().split(' ').let { it[0].toInt() to it[1] }
        Socket().use { s ->
            s.connect(java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_000)
            s.soTimeout = 2_000
            s.getOutputStream().write("$token ${command.arg}\n".toByteArray())
            s.getOutputStream().flush()
            s.getInputStream().bufferedReader().readLine() == "ok"
        }
    }.getOrDefault(false)

    /** Listens for commands from later launches. */
    fun listen(dir: File, onCommand: (LaunchCommand) -> Unit) {
        val ss = runCatching { ServerSocket(0, 10, InetAddress.getLoopbackAddress()) }.getOrNull() ?: return
        server = ss
        val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        runCatching { File(dir, FILE).writeText("${ss.localPort} $token") }
        Thread({
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: continue
                runCatching {
                    s.use {
                        it.soTimeout = 2_000
                        val line = it.getInputStream().bufferedReader().readLine().orEmpty().trim()
                        if (!line.startsWith("$token ")) return@use
                        val cmd = LaunchCommand.parse(arrayOf(line.substringAfter(' ')))
                        it.getOutputStream().write("ok\n".toByteArray()); it.getOutputStream().flush()
                        onCommand(cmd)
                    }
                }
            }
        }, "highbridge-instance").apply { isDaemon = true }.start()
    }

    fun close(dir: File) {
        runCatching { server?.close() }
        runCatching { File(dir, FILE).delete() }
    }
}

/** Windows-only bits that need the Windows API (through JNA): the jump list and Start with Windows. */
object WinShell {
    val isWindows: Boolean get() = System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Suppress("FunctionName")
    private interface Ole32 : Library {
        fun CoInitializeEx(reserved: Pointer?, coInit: Int): Int
        fun CoUninitialize()
        fun CoCreateInstance(clsid: Pointer, outer: Pointer?, context: Int, iid: Pointer, out: PointerByReference): Int
    }

    @Suppress("FunctionName")
    private interface Advapi32 : Library {
        fun RegCreateKeyExW(key: Pointer, subKey: WString, reserved: Int, cls: WString?, options: Int, sam: Int, security: Pointer?, result: PointerByReference, disposition: IntByReference?): Int
        fun RegSetValueExW(key: Pointer, name: WString, reserved: Int, type: Int, data: Pointer, size: Int): Int
        fun RegQueryValueExW(key: Pointer, name: WString, reserved: Pointer?, type: IntByReference?, data: Pointer?, size: IntByReference?): Int
        fun RegDeleteValueW(key: Pointer, name: WString): Int
        fun RegCloseKey(key: Pointer): Int
    }

    private val ole32 by lazy { Native.load("ole32", Ole32::class.java) }
    private val advapi32 by lazy { Native.load("advapi32", Advapi32::class.java) }

    /** A GUID in memory, from "77f10cf0-3db5-4966-b520-b7c54fd35ed6". */
    internal fun guid(s: String, extra: Int = 0): Memory {
        val h = s.replace("-", "")
        return Memory(16L + extra).apply {
            clear()
            setInt(0, h.substring(0, 8).toLong(16).toInt())
            setShort(4, h.substring(8, 12).toInt(16).toShort())
            setShort(6, h.substring(12, 16).toInt(16).toShort())
            for (i in 0 until 8) setByte(8L + i, h.substring(16 + 2 * i, 18 + 2 * i).toInt(16).toByte())
        }
    }

    /** Calls method [index] of a COM object's table. */
    private fun com(obj: Pointer, index: Int, vararg args: Any?): Int =
        Function.getFunction(obj.getPointer(0).getPointer(index.toLong() * Native.POINTER_SIZE)).invokeInt(arrayOf(obj, *args))

    private fun release(obj: Pointer?) { if (obj != null) runCatching { com(obj, 2) } }

    private fun create(clsid: String, iid: String): Pointer {
        val out = PointerByReference()
        val hr = ole32.CoCreateInstance(guid(clsid), null, 1 /* CLSCTX_INPROC_SERVER */, guid(iid), out)
        check(hr == 0) { "CoCreateInstance failed: 0x%08x".format(hr) }
        return out.value
    }

    private fun wide(s: String) = Memory((s.length + 1) * 2L).apply { setWideString(0, s) }

    data class JumpTask(val title: String, val args: String)

    /**
     * Puts [tasks] in Highbridge's jump list: right-click its taskbar button, or its entry on the Start menu. Each one
     * starts Highbridge.exe with its arguments, which the running copy picks up through [SingleInstance].
     */
    fun setJumpList(exe: File, tasks: List<JumpTask>) {
        if (!isWindows) return
        Thread({
            runCatching {
                ole32.CoInitializeEx(null, 2 /* COINIT_APARTMENTTHREADED */)
                var list: Pointer? = null
                var collection: Pointer? = null
                try {
                    list = create("77f10cf0-3db5-4966-b520-b7c54fd35ed6", "6332debf-87b5-4670-90c0-5e57b408a49e") // DestinationList, ICustomDestinationList
                    val removed = PointerByReference()
                    check(com(list, 4, IntByReference(), guid("92ca9dcd-5622-4bba-a805-5e9f541bd8c9"), removed) == 0) // BeginList(…, IObjectArray)
                    release(removed.value)
                    collection = create("2d3468c1-36a7-43b6-ac24-d3f02fd9607a", "5632b1a4-e38a-400a-928a-d4cd63230295") // EnumerableObjectCollection, IObjectCollection
                    for (t in tasks) {
                        val link = create("00021401-0000-0000-c000-000000000046", "000214f9-0000-0000-c000-000000000046") // ShellLink, IShellLinkW
                        try {
                            com(link, 20, WString(exe.absolutePath))          // SetPath
                            com(link, 11, WString(t.args))                    // SetArguments
                            com(link, 17, WString(exe.absolutePath), 0)       // SetIconLocation
                            com(link, 7, WString(t.title))                    // SetDescription
                            // The title the jump list shows is the link's System.Title property.
                            val store = PointerByReference()
                            if (com(link, 0, guid("886d8eeb-8cf2-4446-8d02-cdba1dbdcf99"), store) == 0) { // QueryInterface(IPropertyStore)
                                val key = guid("f29f85e0-4ff9-1068-ab91-08002b27b3d9", extra = 4).apply { setInt(16, 2) } // PKEY_Title
                                val title = wide(t.title)
                                val value = Memory(24).apply { clear(); setShort(0, 31 /* VT_LPWSTR */); setPointer(8, title) }
                                com(store.value, 6, key, value)               // SetValue
                                com(store.value, 7)                           // Commit
                                release(store.value)
                            }
                            com(collection, 5, link)                          // AddObject
                        } finally { release(link) }
                    }
                    check(com(list, 7, collection) == 0)                      // AddUserTasks
                    com(list, 8)                                              // CommitList
                } finally {
                    release(collection); release(list)
                    ole32.CoUninitialize()
                }
            }.onFailure { System.err.println("Jump list: ${it.message}") }
        }, "highbridge-jumplist").apply { isDaemon = true }.start()
    }

    // ---------- Start with Windows ----------

    private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val RUN_NAME = "Highbridge"
    private val HKCU = Pointer(-2147483647L) // HKEY_CURRENT_USER (0x80000001, sign-extended)

    /** Only the installed app: the portable one moves between computers, and a development run has no .exe. */
    val canStartWithWindows: Boolean get() = isWindows && Install.exe != null && !Install.portable

    private fun startCommand(exe: File) = "\"${exe.absolutePath}\" ${LaunchCommand.TRAY.arg}"

    private fun <T> runKey(block: (Pointer) -> T): T? = runCatching {
        val key = PointerByReference()
        check(advapi32.RegCreateKeyExW(HKCU, WString(RUN_KEY), 0, null, 0, 0x2001B /* KEY_READ | KEY_SET_VALUE */, null, key, null) == 0)
        try { block(key.value) } finally { advapi32.RegCloseKey(key.value) }
    }.getOrNull()

    fun startsWithWindows(): Boolean = canStartWithWindows && runKey { k -> advapi32.RegQueryValueExW(k, WString(RUN_NAME), null, null, null, IntByReference()) == 0 } == true

    fun setStartWithWindows(on: Boolean): Boolean {
        val exe = Install.exe ?: return false
        if (!canStartWithWindows) return false
        return runKey { k ->
            if (on) {
                val cmd = startCommand(exe)
                advapi32.RegSetValueExW(k, WString(RUN_NAME), 0, 1 /* REG_SZ */, wide(cmd), (cmd.length + 1) * 2) == 0
            } else advapi32.RegDeleteValueW(k, WString(RUN_NAME)).let { it == 0 || it == 2 /* not there */ }
        } == true
    }

    /** Keeps the entry pointing at this copy if Highbridge was reinstalled somewhere else. */
    fun refreshStartWithWindows() { if (startsWithWindows()) setStartWithWindows(true) }
}

/** The unread count on Highbridge's taskbar button (Windows) or Dock icon (macOS). */
object UnreadBadge {
    private var last = -1

    fun set(window: java.awt.Window?, unread: Int) {
        if (unread == last || !Taskbar.isTaskbarSupported()) return
        last = unread
        javax.swing.SwingUtilities.invokeLater {
            runCatching {
                val tb = Taskbar.getTaskbar()
                when {
                    tb.isSupported(Taskbar.Feature.ICON_BADGE_TEXT) -> tb.setIconBadge(if (unread > 0) unread.toString() else null)
                    window != null && tb.isSupported(Taskbar.Feature.ICON_BADGE_IMAGE_WINDOW) ->
                        tb.setWindowIconBadge(window, if (unread > 0) image(unread) else null)
                }
            }
        }
    }

    /** A red dot with the count in white, the way Windows shows other apps' badges. */
    internal fun image(count: Int): BufferedImage {
        val text = if (count > 99) "99+" else count.toString()
        return BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).apply {
            createGraphics().apply {
                setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                color = Color(0xD3, 0x2F, 0x2F); fillOval(0, 0, 32, 32)
                color = Color.WHITE
                font = Font(Font.SANS_SERIF, Font.BOLD, if (text.length > 2) 13 else if (text.length > 1) 17 else 21)
                val fm = fontMetrics
                drawString(text, (32 - fm.stringWidth(text)) / 2, (32 - fm.height) / 2 + fm.ascent)
                dispose()
            }
        }
    }
}

/**
 * Windows notifications you can reply to. The Bluetooth helper (HighbridgeBle.exe --toasts) shows them with
 * Windows' own notification API and reports clicks and replies back, one JSON object per line. If the helper
 * can't start, [show] returns false and Highbridge falls back to the tray's plain notifications.
 */
class WinToasts(private val iconFile: File?, private val onActivated: (conv: String, reply: String?) -> Unit) {
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private val lock = Any()

    fun start(): Boolean {
        if (!WinShell.isWindows) return false
        val exe = BleHelper.helperExe() ?: return false
        return runCatching {
            val p = ProcessBuilder(listOfNotNull(exe.absolutePath, "--toasts", AUMID, iconFile?.absolutePath))
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process = p
            writer = BufferedWriter(OutputStreamWriter(p.outputStream, Charsets.UTF_8))
            Thread({
                p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                    runCatching {
                        val o = JSONObject(line)
                        if (o.optString("ev") == "activated")
                            onActivated(o.optString("conv"), o.optString("text").takeIf { o.optString("action") == "reply" && it.isNotBlank() })
                    }
                }
                synchronized(lock) { if (process === p) { process = null; writer = null } }
            }, "highbridge-toasts").apply { isDaemon = true }.start()
            true
        }.getOrDefault(false)
    }

    /** Shows a notification; [canReply] adds a reply box. False if the helper isn't running. */
    fun show(title: String, text: String, conv: String, canReply: Boolean): Boolean = synchronized(lock) {
        val w = writer ?: return false
        runCatching {
            w.write(JSONObject().put("cmd", "show").put("title", title).put("text", text).put("conv", conv).put("reply", canReply)
                .put("replyHint", tr("Reply")).put("send", tr("Send")).toString())
            w.newLine(); w.flush()
        }.isSuccess
    }

    fun close() = synchronized(lock) {
        runCatching { writer?.apply { write("{\"cmd\":\"quit\"}"); newLine(); flush() } }
        val p = process
        process = null; writer = null
        if (p != null) Thread { if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.destroy() }.start()
    }

    companion object { const val AUMID = "StPaulRadioAuthority.Highbridge" }
}

package com.youfeng.pabox.steam

import android.graphics.Rect
import android.graphics.Region
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.youfeng.pabox.steam.install.InstallDialog
import com.youfeng.pabox.steam.install.SteamAgreementButton
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import kotlin.math.abs

/** The pixels and input of the app-private Xvfb display. */
class SteamX11Display @Throws(IOException::class) constructor(path: String) : X11FrameCapture.Monitor {
    private val socket = LocalSocket()
    private val input: DataInputStream
    private val output: OutputStream
    private val root: Int
    private val resourceId: Int
    @JvmField val width: Int
    @JvmField val height: Int
    private val minimumKeycode: Int
    private val maximumKeycode: Int

    private val reply = ByteArray(32)
    private val keycodes = mutableMapOf<Int, Int>()
    private var xtest = 0
    private var touchpad: X11Touchpad? = null
    private var wheelRemainder = 0f
    private var xfixesOpcode = -1
    private var cursorHidden = false
    private var lastSteamWindow = 0
    private var lastGameWindow = 0
    private var webWake: ParcelFileDescriptor? = null
    private val signal = ByteArray(8)
    private var damageEvent = -1
    override val damage = X11Damage()
    private var image: ByteArray? = null
    private var lastFrame: ByteArray? = null

    init {
        try {
            socket.connect(LocalSocketAddress(path, LocalSocketAddress.Namespace.FILESYSTEM))
            socket.soTimeout = 3000
            input = DataInputStream(socket.inputStream)
            output = socket.outputStream
            val hello = buffer(12).put('l'.code.toByte()).put(0).putShort(11)
            output.write(hello.array())

            val header = ByteArray(8)
            input.readFully(header)
            val words = wrap(header).getShort(6).toInt() and 0xffff
            if (header[0] != 1.toByte() || words < 8) throw IOException("X11 setup failed")
            val setup = ByteArray(words * 4)
            input.readFully(setup)
            val info = wrap(setup)
            val formats = setup[21].toInt() and 0xff
            val vendor = info.getShort(16).toInt() and 0xffff
            val firstScreen = 32 + ((vendor + 3) and 3.inv()) + formats * 8
            if (setup[20] != 1.toByte() || firstScreen > setup.size - 40) {
                throw IOException("Unsupported X11 screen")
            }
            root = info.getInt(firstScreen)
            resourceId = info.getInt(4) or Integer.lowestOneBit(info.getInt(8))
            width = info.getShort(firstScreen + 20).toInt() and 0xffff
            height = info.getShort(firstScreen + 22).toInt() and 0xffff
            minimumKeycode = setup[26].toInt() and 0xff
            maximumKeycode = setup[27].toInt() and 0xff
            if (width !in 1..MAX_FRAME_WIDTH || height !in 1..MAX_FRAME_HEIGHT || setup[22] != 0.toByte()) {
                throw IOException("Unsupported X11 framebuffer")
            }
        } catch (error: IOException) {
            socket.close()
            throw error
        }
    }

    @Throws(IOException::class)
    fun mapFramebuffer(file: Path): ByteBuffer = FileChannel.open(file, READ).use { channel ->
        // Xvfb writes an XWD header and color table before the live pixel data.
        val header = ByteBuffer.allocate(100).order(ByteOrder.BIG_ENDIAN)
        while (header.hasRemaining()) {
            if (channel.read(header) < 0) throw IOException("Incomplete Xvfb framebuffer header")
        }
        val headerSize = header.getInt(0)
        val colors = header.getInt(76)
        if (headerSize < header.capacity() || colors !in 0..65536 ||
            header.getInt(4) != 7 || header.getInt(8) != 2 ||
            header.getInt(16) != width || header.getInt(20) != height ||
            header.getInt(28) != 0 || header.getInt(44) != 32 || header.getInt(48) != width * 4 ||
            header.getInt(56) != 0xff0000 || header.getInt(60) != 0xff00 || header.getInt(64) != 0xff
        ) throw IOException("Unsupported Xvfb framebuffer format")
        val offset = headerSize + 12L * colors
        val bytes = 4L * width * height
        if (channel.size() < offset + bytes) throw IOException("Incomplete Xvfb framebuffer")
        channel.map(FileChannel.MapMode.READ_ONLY, offset, bytes)
    }

    @Throws(IOException::class)
    fun captureFrame(force: Boolean = false): ByteArray? {
        val bytes = width * height * 4
        val pixels = image ?: ByteArray(bytes).also { image = it }
        val request = request(73, 2, 20)
        request.putInt(root).putShort(0).putShort(0)
        request.putShort(width.toShort()).putShort(height.toShort()).putInt(-1)
        output.write(request.array())
        if (readReply() != bytes) throw IOException("Unexpected X11 image format")
        input.readFully(pixels)
        if (!force && pixels.contentEquals(lastFrame)) return null
        image = lastFrame
        lastFrame = pixels
        return pixels
    }

    private fun rootWindows(): ByteBuffer = children(root) ?: throw IOException("X11 root unavailable")

    private fun children(parent: Int): ByteBuffer? {
        output.write(request(15, 0, 8).putInt(parent).array()) // QueryTree
        val bytes = readReply(windowMayClose = true)
        if (bytes < 0) return null
        val count = wrap(reply).getShort(16).toInt() and 0xffff
        if (bytes != count * 4) throw IOException("Invalid X11 window tree")
        val children = ByteArray(bytes)
        input.readFully(children)
        return wrap(children)
    }

    @Throws(IOException::class)
    fun foregroundGame(directOutput: Boolean): Boolean {
        // X11 reverts focus when the focused window is unmapped or destroyed. With
        // direct output we only need input focus, not the stacking order of X11 pixels.
        if (directOutput && lastGameWindow != 0) {
            output.write(INPUT_FOCUS_REQUEST)
            if (readReply() != 0) throw IOException("Invalid X11 focus reply")
            if (wrap(reply).getInt(8) == lastGameWindow) return true
        }
        lastGameWindow = 0
        val ids = rootWindows()
        for (index in (ids.limit() / Int.SIZE_BYTES - 1) downTo 0) {
            val window = ids.getInt(index * Int.SIZE_BYTES)
            if (!isViewable(window) || !isGameWindow(window)) continue
            lastSteamWindow = 0
            lastGameWindow = window
            raiseAndFocus(window)
            return true
        }
        return false
    }

    // Xvfb has no window manager to minimize the desktop when PABox stops showing it.
    // Leave login, Guard and install dialogs alone. maximizeSteamWindow maps it again.
    @Throws(IOException::class)
    internal fun hideSteamDesktop() {
        val ids = rootWindows()
        while (ids.hasRemaining()) {
            val window = ids.int
            if (readWindowString(window, WM_CLASS) != STEAM_WINDOW_CLASS ||
                readWindowString(window, WM_NAME, Charsets.UTF_8) != "Steam" || !isViewable(window)
            ) continue
            output.write(request(10, 0, 8).putInt(window).array()) // UnmapWindow
            if (lastSteamWindow == window) lastSteamWindow = 0
        }
    }

    @Throws(IOException::class)
    fun foregroundSteam(prioritizeDialog: Boolean = false, dialogTitles: Set<String> = emptySet()): Boolean {
        lastGameWindow = 0
        val ids = rootWindows()
        var desktop = 0
        var visibleClient = 0
        for (index in (ids.limit() / Int.SIZE_BYTES - 1) downTo 0) {
            val window = ids.getInt(index * Int.SIZE_BYTES)
            if (readWindowString(window, WM_CLASS) != STEAM_WINDOW_CLASS) continue

            val title = readWindowString(window, WM_NAME, Charsets.UTF_8)
            if (title == "Steam") {
                if (desktop == 0) desktop = window
                if (!prioritizeDialog) break
                continue
            }
            // Ignore unnamed menus/tooltips when choosing the login-window fallback.
            if (title.isEmpty() || !isViewable(window)) continue
            val bounds = windowBounds(window) ?: continue
            if (bounds.width < 320 || bounds.height < 180) continue
            if (visibleClient == 0) visibleClient = window
            if (!prioritizeDialog || title !in dialogTitles) continue

            val dialogWidth = bounds.width.coerceAtMost(width)
            val dialogHeight = bounds.height.coerceAtMost(height)
            val x = bounds.x.coerceIn(0, width - dialogWidth)
            val y = bounds.y.coerceIn(0, height - dialogHeight)
            if (bounds != WindowBounds(x, y, dialogWidth, dialogHeight)) {
                configureWindow(window, x, y, dialogWidth, dialogHeight)
            }
            if (lastSteamWindow != window) raiseAndFocus(window)
            lastSteamWindow = window
            return true
        }

        if (desktop == 0) {
            // Before sign-in, Steam shows a localized login/Guard window instead of its desktop.
            return visibleClient != 0 && maximizeSteamWindow(visibleClient)
        }
        return maximizeSteamWindow(desktop)
    }

    private fun maximizeSteamWindow(window: Int): Boolean {
        val bounds = windowBounds(window) ?: return false
        if (bounds != WindowBounds(0, 0, width, height)) configureWindow(window, 0, 0, width, height)
        val viewable = isViewable(window)
        // A silent Steam launch can leave the desktop window unmapped.
        if (!viewable) output.write(request(8, 0, 8).putInt(window).array())
        if (lastSteamWindow != window || !viewable) raiseAndFocus(window)
        lastSteamWindow = window
        return true
    }

    // Never search behind another visible window, including a Steam popup.
    internal fun foregroundInstallDialog(titles: Set<String>): InstallDialog? {
        val ids = rootWindows()
        for (index in (ids.limit() / Int.SIZE_BYTES - 1) downTo 0) {
            val window = ids.getInt(index * Int.SIZE_BYTES)
            if (!isViewable(window)) continue
            val bounds = windowBounds(window) ?: return null
            if (bounds.width <= 1 || bounds.height <= 1 || bounds.x >= width || bounds.y >= height ||
                bounds.x + bounds.width <= 0 || bounds.y + bounds.height <= 0) continue
            if (readWindowString(window, WM_CLASS) != STEAM_WINDOW_CLASS) return null
            val title = readWindowString(window, WM_NAME, Charsets.UTF_8)
            if (title.isBlank() || title !in titles || bounds.x < 0 || bounds.y < 0 ||
                bounds.x + bounds.width > width || bounds.y + bounds.height > height) return null
            return InstallDialog(window, title, bounds.x, bounds.y, bounds.width, bounds.height)
        }
        return null
    }

    internal fun clickInstallButton(dialog: InstallDialog, point: SteamAgreementButton, allowed: () -> Boolean): Boolean {
        if (xtest == 0) enableInput()
        if (foregroundInstallDialog(setOf(dialog.title)) != dialog || !allowed()) return false
        pointer(4, 1, dialog.x + point.x, dialog.y + point.y)
        button(1, false)
        return true
    }

    // Walk mapped children from top to bottom. The X server clips XPutImage
    // against siblings and ancestors. Reproduce that clip for the GPU layers.
    internal fun webLayers(ids: IntArray, target: X11GpuPresenter.Target, web: WebFrames): List<WebFrames.Layer> {
        if (ids.isEmpty()) return emptyList()
        val layout = WebFrames.Layout(width, height, target)
        val result = ArrayList<WebFrames.Layer>()
        fun visit(parent: Int, bounds: Rect, visible: Region, depth: Int) {
            if (depth > 12 || visible.isEmpty) return
            val tree = children(parent) ?: return
            val mapped = ArrayList<Int>()
            // Batch attribute queries so hidden Steam menus cost one round trip.
            val count = tree.remaining() / 4
            if (count > 0) {
                val requests = buffer(count * 8)
                for (i in count - 1 downTo 0) requests.put(request(3, 0, 8).putInt(tree.getInt(i * 4)).array())
                output.write(requests.array())
                for (i in count - 1 downTo 0) {
                    val bytes = readReply(windowMayClose = true)
                    if (bytes < 0) continue
                    input.readFully(ByteArray(bytes))
                    if ((reply[26].toInt() and 255) == WINDOW_VIEWABLE && wrap(reply).getShort(12).toInt() == 1) {
                        mapped.add(tree.getInt(i * 4))
                    }
                }
            }
            for (id in mapped) {
                if (visible.isEmpty) break
                val b = windowBounds(id) ?: continue
                val x = bounds.left + b.x
                val y = bounds.top + b.y
                val child = Rect(x, y, x + b.width, y + b.height)
                val clip = Region(visible)
                if (clip.op(child, Region.Op.INTERSECT)) {
                    visit(id, child, clip, depth + 1)
                    visible.op(child, Region.Op.DIFFERENCE)
                }
            }
            if (parent in ids && !visible.isEmpty) result.add(layout.layer(parent, bounds, visible))
        }
        // BadWindow is definitive. Keep unmapped windows for Steam's reusable menus.
        val attrs = buffer(ids.size * 8)
        for (id in ids) attrs.put(request(3, 0, 8).putInt(id).array())
        output.write(attrs.array())
        for (id in ids) {
            val bytes = readReply(windowMayClose = true)
            if (bytes < 0) web.forget(id) else input.readFully(ByteArray(bytes))
        }
        val screen = Rect(0, 0, width, height)
        visit(root, screen, Region(screen), 0)
        return result
    }

    private data class WindowBounds(val x: Int, val y: Int, val width: Int, val height: Int)

    private fun windowBounds(window: Int): WindowBounds? {
        output.write(request(14, 0, 8).putInt(window).array()) // GetGeometry
        val bytes = readReply(windowMayClose = true)
        if (bytes < 0) return null
        if (bytes != 0) throw IOException("Invalid X11 window geometry")
        val info = wrap(reply)
        return WindowBounds(
            info.getShort(12).toInt(), info.getShort(14).toInt(),
            info.getShort(16).toInt() and 0xffff, info.getShort(18).toInt() and 0xffff
        )
    }

    private fun configureWindow(window: Int, x: Int, y: Int, windowWidth: Int, windowHeight: Int) {
        val request = request(12, 0, 28) // ConfigureWindow: X, Y, Width, Height
        request.putInt(window).putShort(15).putShort(0)
        request.putInt(x).putInt(y).putInt(windowWidth).putInt(windowHeight)
        output.write(request.array())
    }

    private fun raiseAndFocus(window: Int) {
        val raise = request(12, 0, 16) // StackMode Above
        raise.putInt(window).putShort((1 shl 6).toShort()).putShort(0).putInt(0)
        output.write(raise.array())

        val focus = request(42, 1, 12) // Revert to PointerRoot
        focus.putInt(window).putInt(0)
        output.write(focus.array())
    }

    private fun isViewable(window: Int): Boolean {
        output.write(request(3, 0, 8).putInt(window).array()) // GetWindowAttributes
        val bytes = readReply(windowMayClose = true)
        if (bytes < 0) return false
        input.readFully(ByteArray(bytes))
        return reply[26].toInt() and 255 == WINDOW_VIEWABLE
    }

    private fun isGameWindow(window: Int): Boolean {
        val windowClass = readWindowString(window, WM_CLASS)
        if (windowClass.startsWith(GAME_WINDOW_CLASS + '\u0000')) return true
        // Recreated SDL windows can use the Linux loader's class.
        return windowClass.startsWith("ld-linux-aarch64.so.1\u0000") &&
            readWindowString(window, WM_NAME).trimEnd('\u0000').trim() == "Prison Architect"
    }

    private fun readWindowString(
        window: Int, property: Int, charset: java.nio.charset.Charset = Charsets.ISO_8859_1
    ): String {
        val request = request(20, 0, 24) // GetProperty
        request.putInt(window).putInt(property).putInt(0).putInt(0).putInt(32)
        output.write(request.array())
        val bytes = readReply(windowMayClose = true)
        if (bytes <= 0) return ""
        val value = ByteArray(bytes)
        input.readFully(value)
        val length = wrap(reply).getInt(16)
        if (reply[1] != 8.toByte() || length !in 0..bytes) return ""
        return String(value, 0, length, charset)
    }

    private fun queryExtension(name: String): Boolean {
        val extension = name.toByteArray(Charsets.US_ASCII)
        val paddedSize = (extension.size + 3) and 3.inv()
        val query = request(98, 0, 8 + paddedSize)
        query.putShort(extension.size.toShort()).putShort(0).put(extension)
        output.write(query.array())
        return readReply() == 0 && reply[8] == 1.toByte()
    }

    @Throws(IOException::class)
    fun setCursorHidden(hidden: Boolean) {
        if (cursorHidden == hidden) return
        if (xfixesOpcode == -1) {
            xfixesOpcode = 0
            if (!queryExtension("XFIXES")) return
            val opcode = reply[9].toInt() and 0xff
            output.write(request(opcode, 0, 12).putInt(4).putInt(0).array()) // QueryVersion
            if (readReply() != 0 || wrap(reply).getInt(8) < 4) return
            xfixesOpcode = opcode
        }
        if (xfixesOpcode == 0) return

        val operation = if (hidden) 29 else 30 // XFixes HideCursor / ShowCursor
        output.write(request(xfixesOpcode, operation, 8).putInt(root).array())
        output.write(INPUT_FOCUS_REQUEST) // GetInputFocus waits for the visibility change.
        readReply()
        cursorHidden = hidden
    }

    private fun enableDamageEvents(): Boolean {
        if (!queryExtension("DAMAGE")) return false
        val opcode = reply[9].toInt() and 0xff
        damageEvent = reply[10].toInt() and 0xff
        output.write(request(opcode, 0, 12).putInt(1).putInt(1).array())
        if (readReply() != 0) throw IOException("Unexpected X11 Damage version reply")

        val create = request(opcode, 1, 16)
        create.putInt(resourceId).putInt(root).putInt(0) // ReportRawRectangles
        output.write(create.array())
        // Mapping, unmapping or restacking an opaque GPU window can change
        // visibility without changing a single pixel in Xvfb.
        output.write(request(2, 0, 16).putInt(root).putInt(1 shl 11).putInt(1 shl 19).array())
        output.write(INPUT_FOCUS_REQUEST) // GetInputFocus confirms creation.
        readReply()
        return true
    }

    @Throws(IOException::class)
    override fun awaitDamage(timeoutMillis: Int): Boolean {
        if (damage.empty && !damage.layoutChanged && timeoutMillis > 0) {
            val descriptor = StructPollfd().apply {
                fd = socket.fileDescriptor
                events = OsConstants.POLLIN.toShort()
            }
            try {
                val wake = webWake?.let {
                    StructPollfd().apply {
                        fd = it.fileDescriptor
                        events = OsConstants.POLLIN.toShort()
                    }
                }
                val fds = if (wake == null) arrayOf(descriptor) else arrayOf(descriptor, wake)
                if (Os.poll(fds, timeoutMillis) == 0) return false
                if (wake != null && wake.revents.toInt() != 0) Os.read(wake.fd, signal, 0, signal.size)
                if (descriptor.revents.toInt() == 0) return false
            } catch (failure: ErrnoException) {
                if (failure.errno == OsConstants.EINTR) return false
                throw IOException("Waiting for X11 Damage", failure)
            }
            readDamageEvent()
        }
        while (input.available() >= reply.size) readDamageEvent()
        return !damage.empty
    }

    private fun readDamageEvent() {
        input.readFully(reply)
        val type = reply[0].toInt() and 127
        if (type == 0) throw IOException("X11 Damage monitor failed")
        if (type in 16..27) damage.layoutChanged = true
        if (type == damageEvent) damage.add(reply, width, height)
    }

    @Throws(IOException::class)
    fun enableInput() {
        if (!queryExtension("XTEST")) throw IOException("No XTEST extension")
        xtest = reply[9].toInt() and 0xff
        val count = maximumKeycode - minimumKeycode + 1
        if (count !in 1..255) throw IOException("Invalid X11 keymap")
        output.write(request(101, 0, 8).put(minimumKeycode.toByte()).put(count.toByte()).array())
        val size = readReply()
        val perKey = reply[1].toInt() and 0xff
        if (perKey < 2 || size != count * perKey * 4) throw IOException("Invalid X11 keymap")
        val keys = ByteArray(size)
        input.readFully(keys)
        val map = wrap(keys)
        for (index in 0 until count) {
            val base = index * perKey * 4
            val unshifted = map.getInt(base)
            val shifted = map.getInt(base + 4)
            val keycode = minimumKeycode + index
            if (unshifted != 0) keycodes.putIfAbsent(unshifted, keycode)
            if (shifted != 0) keycodes.putIfAbsent(shifted, keycode or 256)
        }
    }

    /** Negotiate once on the dedicated input connection, before it enters the FIFO. */
    internal fun enableTouchpad(uiScale: Float): Boolean {
        if (!queryExtension("XInputExtension")) return false
        val opcode = reply[9].toInt() and 0xff
        val eventBase = reply[10].toInt() and 0xff
        output.write(request(opcode, 47, 8).putShort(2).putShort(1).array()) // XIQueryVersion
        if (readReply() != 0 || wrap(reply).getShort(8).toInt() != 2 || wrap(reply).getShort(10) < 1) return false
        output.write(request(opcode, 48, 8).array()) // XIQueryDevice, XIAllDevices
        val devices = ByteArray(readReply())
        val count = wrap(reply).getShort(8).toInt() and 0xffff
        input.readFully(devices)
        touchpad = X11Touchpad.find(xtest, eventBase, count, devices, uiScale)
        return touchpad != null
    }

    /** Scroll at a fixed target, without moving the pointer across nested lists. */
    internal fun clientScroll(x: Int, y: Int, dx: Float, dy: Float, first: Boolean, wheelStep: Float) {
        val pad = touchpad
        if (pad == null) {
            if (first) wheelRemainder = 0f
            wheelRemainder += dy
            val steps = (wheelRemainder / wheelStep).toInt()
            wheelRemainder -= steps * wheelStep
            scroll(-steps, x, y)
            return
        }
        if (first) {
            pointer(0, 0, x, y)
            output.write(pad.baseline())
        }
        output.write(pad.motion(dx, dy))
    }

    @Throws(IOException::class)
    fun pointer(event: Int, button: Int, x: Int, y: Int) {
        sendInput(6, 0, root, x, y)
        if (event != 0) sendInput(event, button, 0, 0, 0)
    }

    @Throws(IOException::class)
    fun button(button: Int, pressed: Boolean) = sendInput(if (pressed) 4 else 5, button, 0, 0, 0)

    @Throws(IOException::class)
    fun key(keysym: Int, pressed: Boolean) {
        val mapped = keycodes[keysym] ?: return
        sendInput(if (pressed) 2 else 3, mapped and 255, 0, 0, 0)
    }

    @Throws(IOException::class)
    fun scroll(steps: Int, x: Int, y: Int) {
        if (steps == 0) return
        pointer(0, 0, x, y)
        val button = if (steps > 0) 4 else 5
        for (index in 0 until abs(steps)) {
            sendInput(4, button, 0, 0, 0)
            sendInput(5, button, 0, 0, 0)
        }
    }

    @Throws(IOException::class)
    fun type(keysyms: IntArray) {
        for (keysym in keysyms) {
            val mapped = keycodes[keysym] ?: continue
            val shift = if (mapped and 256 != 0) keycodes[0xffe1] else null
            if (shift != null) sendInput(2, shift and 255, 0, 0, 0)
            sendInput(2, mapped and 255, 0, 0, 0)
            sendInput(3, mapped and 255, 0, 0, 0)
            if (shift != null) sendInput(3, shift and 255, 0, 0, 0)
        }
    }

    private fun sendInput(event: Int, detail: Int, window: Int, x: Int, y: Int) {
        val request = request(xtest, 2, 36)
        request.put(event.toByte()).put(detail.toByte()).putShort(0)
        request.putInt(0).putInt(window).putLong(0)
        request.putShort(x.toShort()).putShort(y.toShort())
        output.write(request.array())
    }

    private fun readReply(windowMayClose: Boolean = false): Int {
        while (true) {
            input.readFully(reply)
            val type = reply[0].toInt() and 127
            if (type == 0) {
                val code = reply[1].toInt() and 255
                val opcode = reply[10].toInt() and 255
                // A client can destroy its window between inspection and a window operation.
                if (opcode == 10 && code == 3) continue
                if ((opcode == 12 || opcode == 42) && (code == 3 || code == 8)) continue
                if (windowMayClose && (code == 3 || (opcode == 14 && code == 9))) return -1
                throw IOException("X11 request $opcode failed: $code")
            }
            if (type == damageEvent) damage.add(reply, width, height)
            if (type != 1 && type != 35) continue // Core events use 32 bytes.
            val words = wrap(reply).getInt(4).toLong() and 0xffffffffL
            if (words > MAX_FRAME_WIDTH.toLong() * MAX_FRAME_HEIGHT) throw IOException("X11 reply too large")
            val bytes = words.toInt() * 4
            if (type == 1) return bytes
            var remaining = bytes
            while (remaining > 0) {
                val skipped = input.skipBytes(remaining)
                if (skipped > 0) {
                    remaining -= skipped
                } else {
                    input.readUnsignedByte()
                    remaining--
                }
            }
        }
    }

    @Throws(IOException::class)
    override fun close() {
        webWake?.close()
        socket.close()
    }

    companion object {
        const val MAX_FRAME_WIDTH = 3840
        const val MAX_FRAME_HEIGHT = 2160
        private val INPUT_FOCUS_REQUEST = request(43, 0, 4).array()
        private const val WM_NAME = 39
        private const val WM_CLASS = 67
        private const val STEAM_WINDOW_CLASS = "steamwebhelper\u0000steam\u0000"
        private const val WINDOW_VIEWABLE = 2
        private const val GAME_WINDOW_CLASS = "PrisonArchitect.x86_64"

        @JvmStatic
        @Throws(IOException::class)
        internal fun watchFrames(path: String, web: WebFrames? = null): SteamX11Display? {
            val monitor = SteamX11Display(path)
            var enabled = false
            try {
                enabled = monitor.enableDamageEvents()
                if (enabled) monitor.webWake = web?.wakeDescriptor()
                return if (enabled) monitor else null
            } finally {
                if (!enabled) monitor.close()
            }
        }

        private fun request(opcode: Int, detail: Int, bytes: Int): ByteBuffer =
            buffer(bytes).put(opcode.toByte()).put(detail.toByte()).putShort((bytes / 4).toShort())

        private fun buffer(bytes: Int): ByteBuffer = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN)

        private fun wrap(data: ByteArray): ByteBuffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    }
}

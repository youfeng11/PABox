package com.youfeng.pabox.gamepatch

import com.youfeng.pabox.gamepatch.GameTouchProtocol.ROTATION_AVAILABLE
import com.youfeng.pabox.gamepatch.GameTouchProtocol.ROTATION_READY
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE

/** Android's view of the state shared with the Linux touch patch. */
class GameTouchState private constructor(private val buffer: ByteBuffer) {
    val characterMode: Boolean get() = buffer.get(0) == 1.toByte()
    val avatarMode: Int get() = when (buffer.get(4).toInt()) {
        GameTouchProtocol.AVATAR_ESCAPE -> GameTouchProtocol.AVATAR_ESCAPE
        GameTouchProtocol.AVATAR_WARDEN -> GameTouchProtocol.AVATAR_WARDEN
        else -> if (characterMode) GameTouchProtocol.AVATAR_WARDEN else GameTouchProtocol.AVATAR_NONE
    }
    val supportsEscapeTarget: Boolean get() = buffer.get(5) == 1.toByte()
    val escapeFeedback: Long get() = readEscapeFeedback(buffer)
    fun queueEscapeTarget(x: Int, y: Int, radius: Int, context: Boolean) =
        queueEscapeTarget(buffer, x, y, radius, context)
    fun clearEscapeTarget() = clearEscapeTarget(buffer)
    fun pickUpFloorItem() = pickUpFloorItem(buffer)
    fun cycleEscapeTarget() = cycleEscapeTarget(buffer)

    val supportsZoom: Boolean get() = buffer.get(1) == 1.toByte()
    val supportsPan: Boolean get() = buffer.get(2) == 1.toByte()
    val mapTool: Int get() = buffer.get(44).toInt()
    val selectingArea: Boolean get() = when (mapTool) {
        GameTouchProtocol.CANCEL_JOBS, GameTouchProtocol.CLEAR_ROOMS -> true
        else -> false
    }
    var roomToolEnabled: Boolean
        get() = buffer.get(45) != 0.toByte()
        set(value) { buffer.put(45, if (value) 1 else 0) }

    /** IconBox stores captions as native-endian UTF-32. Leave a terminating zero. */
    fun configureRoomTool(label: String, enabled: Boolean) {
        val points = label.codePoints().limit(31).toArray()
        points.forEachIndexed { i, point -> buffer.putInt(6208 + 4 * i, point) }
        buffer.putInt(6208 + 4 * points.size, 0)
        roomToolEnabled = enabled
    }

    val staffMultiselect: Boolean get() = buffer.get(7) != 0.toByte()
    val selectedStaff: Int get() = buffer.getShort(46).toInt() and 0xffff
    val areaBounds: Long get() = readTouchArea(buffer)
    val areaSize: Int get() = readTouchAreaSize(buffer)

    fun hasPlacement(flag: Int): Boolean = buffer.get(3).toInt() and flag != 0

    fun showsRotationButton(): Boolean {
        if (buffer.get(0).toInt() == -1) return false
        val flags = buffer.get(3).toInt()
        return flags and ROTATION_READY == 0 || flags and ROTATION_AVAILABLE != 0
    }

    fun queueZoom(logScale: Int, x: Int, y: Int) =
        queueTouchZoom(buffer, logScale, x, y)

    fun queueDrag(gesture: Int, x: Int, y: Int, endX: Int, endY: Int, dx: Int, dy: Int, flags: Int) =
        queueTouchDrag(buffer, gesture, x, y, endX, endY, dx, dy, flags)

    fun queuePlacement(command: Int, x: Int, y: Int) =
        queueTouchPlacement(buffer, command, x, y)

    companion object {
        init {
            System.loadLibrary("pabox_game_touch")
        }

        internal fun create(marker: Path): GameTouchState {
            val size = stateSize()
            try {
                Files.write(marker, ByteArray(size).apply { this[0] = -1 })
                return FileChannel.open(marker, READ, WRITE).use { file ->
                    GameTouchState(file.map(FileChannel.MapMode.READ_WRITE, 0, size.toLong()).order(ByteOrder.nativeOrder()))
                }
            } catch (failure: IOException) {
                try {
                    Files.deleteIfExists(marker)
                } catch (cleanupFailure: IOException) {
                    failure.addSuppressed(cleanupFailure)
                }
                throw failure
            }
        }

        @JvmStatic
        private external fun queueEscapeTarget(buffer: ByteBuffer, x: Int, y: Int, radius: Int, context: Boolean)
        @JvmStatic
        private external fun readEscapeFeedback(buffer: ByteBuffer): Long
        @JvmStatic
        private external fun clearEscapeTarget(buffer: ByteBuffer)
        @JvmStatic
        private external fun pickUpFloorItem(buffer: ByteBuffer)
        @JvmStatic
        private external fun cycleEscapeTarget(buffer: ByteBuffer)

        @JvmStatic
        private external fun stateSize(): Int

        @JvmStatic
        private external fun queueTouchZoom(buffer: ByteBuffer, logScale: Int, x: Int, y: Int)

        @JvmStatic
        private external fun queueTouchDrag(
            buffer: ByteBuffer, gesture: Int, x: Int, y: Int, endX: Int, endY: Int, dx: Int, dy: Int, flags: Int,
        )

        @JvmStatic
        private external fun readTouchArea(buffer: ByteBuffer): Long

        @JvmStatic
        private external fun readTouchAreaSize(buffer: ByteBuffer): Int

        @JvmStatic
        private external fun queueTouchPlacement(buffer: ByteBuffer, command: Int, x: Int, y: Int)
    }
}

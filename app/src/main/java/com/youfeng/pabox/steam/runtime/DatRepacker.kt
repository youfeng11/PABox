package com.youfeng.pabox.steam.runtime

import android.content.Context
import android.util.Log
import net.sf.sevenzipjbinding.ArchiveFormat
import net.sf.sevenzipjbinding.ExtractAskMode
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.IArchiveExtractCallback
import net.sf.sevenzipjbinding.IInArchive
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.util.function.BooleanSupplier
import java.util.function.Consumer
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Converts solid RAR data into uncompressed ZIPs the game can read on demand. */
object DatRepacker {
    private const val TAG = "DatRepacker"
    private val ARCHIVES = listOf("main.dat", "sounds.dat", "collectables.dat", "prisons.dat")
    private var sevenZipReady = false

    @JvmStatic
    @Synchronized
    @Throws(InterruptedException::class)
    fun prepare(
        context: Context, game: Path, cancelled: BooleanSupplier, progress: Consumer<String>
    ): Map<String, Path> {
        val directory = context.filesDir.toPath().resolve("steam-archives-1")
        val prepared = linkedMapOf<String, Path>()
        for (name in ARCHIVES) {
            checkCancelled(cancelled)
            val source = game.resolve(name)
            if (!Files.isRegularFile(source)) continue
            val target = directory.resolve(name)
            try {
                if (!isRar(source)) continue
                val stamp = sourceStamp(source)
                if (!isCurrent(target, stamp)) {
                    if (!loadSevenZip()) break
                    progress.accept(name)
                    Files.createDirectories(directory)
                    repack(source, target, stamp, cancelled)
                }
                prepared[name] = target
            } catch (failure: Exception) {
                if (failure !is IOException && failure !is RuntimeException) throw failure
                checkCancelled(cancelled)
                Log.w(TAG, "Could not prepare $name; using Steam archive", failure)
            }
        }
        return prepared
    }

    private fun loadSevenZip(): Boolean {
        if (sevenZipReady) return true
        try {
            System.loadLibrary("7-Zip-JBinding")
            SevenZip.initLoadedLibraries()
            sevenZipReady = true
        } catch (failure: Throwable) {
            if (failure !is Exception && failure !is LinkageError) throw failure
            Log.w(TAG, "Could not initialize the RAR decoder", failure)
        }
        return sevenZipReady
    }

    private fun isRar(source: Path): Boolean = RandomAccessFile(source.toFile(), "r").use { file ->
        file.length() >= 4 && file.readInt() == 0x52617221
    }

    private fun sourceStamp(source: Path): String {
        val attributes = Files.readAttributes(source, BasicFileAttributes::class.java)
        return "${attributes.size()}/${attributes.lastModifiedTime()}/${attributes.fileKey()}"
    }

    private fun isCurrent(target: Path, stamp: String): Boolean {
        if (!Files.isRegularFile(target)) return false
        return try {
            ZipFile(target.toFile()).use { it.comment == stamp }
        } catch (_: IOException) {
            false
        }
    }

    private fun repack(source: Path, target: Path, stamp: String, cancelled: BooleanSupplier) {
        val temporary = Files.createTempFile(target.parent, target.fileName.toString(), ".part")
        try {
            RandomAccessFile(source.toFile(), "r").use { file ->
                SevenZip.openInArchive(ArchiveFormat.RAR, RandomAccessFileInStream(file)).use { archive ->
                    ZipOutputStream(Files.newOutputStream(temporary)).use { zip ->
                        val count = archive.numberOfItems
                        val indices = IntArray(count)
                        var files = 0
                        for (index in 0 until count) {
                            if (archive.getProperty(index, PropID.IS_FOLDER) != true) indices[files++] = index
                        }
                        zip.setComment(stamp)
                        // Solid RAR decoding must walk the archive in one batch.
                        archive.extract(indices.copyOf(files), false, Callback(archive, zip, cancelled))
                    }
                }
            }
            checkCancelled(cancelled)
            if (stamp != sourceStamp(source)) throw IOException("Steam archive changed during conversion")
            Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun checkCancelled(cancelled: BooleanSupplier) {
        if (cancelled.asBoolean || Thread.currentThread().isInterrupted) {
            throw InterruptedException("Game archive preparation cancelled")
        }
    }

    private class Callback(
        private val archive: IInArchive,
        private val zip: ZipOutputStream,
        private val cancelled: BooleanSupplier
    ) : IArchiveExtractCallback {
        private val seen = hashSetOf<String>()
        private var entryOpen = false

        override fun getStream(index: Int, mode: ExtractAskMode): ISequentialOutStream? {
            checkRunning()
            if (mode != ExtractAskMode.EXTRACT) return null
            val path = archive.getProperty(index, PropID.PATH).toString().replace('\\', '/')
            // sounds.dat has duplicate paths. Keep the first entry.
            if (!seen.add(path)) return null

            val size = (archive.getProperty(index, PropID.SIZE) as Number).toLong()
            val crc = (archive.getProperty(index, PropID.CRC) as Number).toLong() and 0xffffffffL
            try {
                val entry = ZipEntry(path)
                entry.method = ZipEntry.STORED
                entry.size = size
                entry.compressedSize = size
                entry.crc = crc
                zip.putNextEntry(entry)
                entryOpen = true
            } catch (failure: IOException) {
                throw SevenZipException("Could not write $path", failure)
            }
            return ISequentialOutStream { data ->
                checkRunning()
                try {
                    zip.write(data)
                    data.size
                } catch (failure: IOException) {
                    throw SevenZipException("Could not write $path", failure)
                }
            }
        }

        override fun setOperationResult(result: ExtractOperationResult) {
            if (result != ExtractOperationResult.OK) throw SevenZipException("RAR extraction failed: $result")
            if (!entryOpen) return
            try {
                zip.closeEntry()
                entryOpen = false
            } catch (failure: IOException) {
                throw SevenZipException("Could not finish the ZIP entry", failure)
            }
        }

        private fun checkRunning() {
            if (cancelled.asBoolean || Thread.currentThread().isInterrupted) {
                throw SevenZipException("Game archive preparation cancelled")
            }
        }

        override fun prepareOperation(mode: ExtractAskMode) = Unit
        override fun setTotal(total: Long) = Unit
        override fun setCompleted(complete: Long) = Unit
    }
}

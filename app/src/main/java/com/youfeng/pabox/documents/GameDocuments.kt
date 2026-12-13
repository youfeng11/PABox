package com.youfeng.pabox.documents

import com.youfeng.pabox.steam.install.SteamGameInstallation
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes

/** Stable SAF IDs never contain the Android path or the current runtime staging location. */
internal class GameDocuments(private val runtime: Path) {
    companion object {
        const val ROOT = "game"
        private val folders = mapOf(
            "Prison Architect" to "profile/.Prison Architect",
            "workshop" to "profile/Steam/steamapps/workshop/content/${SteamGameInstallation.APP_ID}",
        )
    }

    data class Entry(val id: String, val path: Path?, val directory: Boolean, val fixed: Boolean) {
        val name get() = id.substringAfterLast('/')
    }

    private fun invalid(): Nothing = throw FileNotFoundException("Invalid game document")

    private fun name(value: String): String {
        if (value.isEmpty() || value == "." || value == ".." ||
            '/' in value || '\\' in value || '\u0000' in value) invalid()
        return value
    }

    private fun checked(path: Path): Path {
        if (Files.isSymbolicLink(path)) invalid()
        return path
    }

    fun entry(id: String): Entry {
        if (id == ROOT) return Entry(ROOT, null, true, true)
        val parts = id.split('/')
        if (parts.first() != ROOT) invalid()
        val folder = folders[parts[1]] ?: invalid()
        var path = checked(runtime)
        for (part in folder.split('/')) path = checked(path.resolve(part))
        if (parts.size == 2) {
            if (Files.exists(path, NOFOLLOW_LINKS) && !Files.isDirectory(path, NOFOLLOW_LINKS)) invalid()
            return Entry(id, path, true, true)
        }
        for (part in parts.drop(2)) path = checked(path.resolve(name(part)))
        return fileEntry(id, path)
    }

    private fun fileEntry(id: String, path: Path): Entry {
        val directory = Files.isDirectory(path, NOFOLLOW_LINKS)
        if (!directory && !Files.isRegularFile(path, NOFOLLOW_LINKS)) invalid()
        return Entry(id, path, directory, false)
    }

    fun children(id: String): List<Entry> {
        val parent = entry(id)
        if (!parent.directory) invalid()
        val path = parent.path
        if (path == null) return folders.keys.mapNotNull { visible { entry("$ROOT/$it") } }
        if (parent.fixed && !Files.exists(path, NOFOLLOW_LINKS)) return emptyList()
        return Files.newDirectoryStream(path).use { stream ->
            stream.mapNotNull { child ->
                visible { fileEntry("$id/${name(child.fileName.toString())}", child) }
            }
        }
    }

    private inline fun visible(read: () -> Entry): Entry? = try {
        read()
    } catch (_: FileNotFoundException) {
        null // Ignore links, special files and files removed during enumeration.
    }

    fun create(parentId: String, displayName: String, directory: Boolean): String {
        val parent = entry(parentId)
        val path = parent.path ?: invalid()
        if (!parent.directory) invalid()
        val original = name(displayName)
        if (parent.fixed) Files.createDirectories(path)
        val dot = original.lastIndexOf('.').takeIf { !directory && it > 0 } ?: original.length
        for (index in 0..999) {
            val candidate = if (index == 0) original else
                original.take(dot) + " ($index)" + original.substring(dot)
            try {
                val file = path.resolve(candidate)
                if (directory) Files.createDirectory(file) else Files.createFile(file)
                return "$parentId/$candidate"
            } catch (_: FileAlreadyExistsException) {
                // Never overwrite a save while importing another with the same name.
            }
        }
        throw IOException("Too many duplicate names")
    }

    fun rename(id: String, displayName: String): String {
        val item = entry(id)
        if (item.fixed) invalid()
        val path = item.path ?: invalid()
        if (item.name == displayName) return id
        val target = path.resolveSibling(name(displayName))
        if (Files.exists(target, NOFOLLOW_LINKS)) throw FileAlreadyExistsException(displayName)
        Files.move(path, target)
        return id.substringBeforeLast('/') + "/" + displayName
    }

    fun delete(id: String) {
        val item = entry(id)
        if (item.fixed) invalid()
        Files.walkFileTree(item.path ?: invalid(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }
}

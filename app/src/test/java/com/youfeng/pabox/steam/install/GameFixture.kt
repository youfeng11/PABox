package com.youfeng.pabox.steam.install

import com.youfeng.pabox.game.GAME_EXECUTABLE
import com.youfeng.pabox.game.GameFiles
import java.nio.file.Files
import java.nio.file.Path

internal fun completeGameFiles() = GameFiles.required.associateWith { name ->
    if (name == GAME_EXECUTABLE) ByteArray(64).apply {
        byteArrayOf(127, 69, 76, 70, 2, 1).copyInto(this)
        this[18] = 62
    } else "data".toByteArray()
}

internal fun writeGame(root: Path) {
    for ((name, data) in completeGameFiles()) {
        val file = root.resolve(name)
        Files.createDirectories(file.parent)
        Files.write(file, data)
    }
    check(root.resolve(GAME_EXECUTABLE).toFile().setExecutable(true))
}

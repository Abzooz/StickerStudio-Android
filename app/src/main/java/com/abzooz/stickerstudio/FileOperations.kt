package com.abzooz.stickerstudio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class StickerFileItem(
    val name: String,
    val path: String,
    val size: Long,
    val modified: Long
)

object FileOperations {

    suspend fun listJsonFilesDirect(folderPath: String): List<StickerFileItem> = withContext(Dispatchers.IO) {
        val root = File(folderPath)
        if (!root.exists() || !root.isDirectory) return@withContext emptyList()
        val result = mutableListOf<StickerFileItem>()

        fun walk(dir: File) {
            val list = dir.listFiles() ?: return
            for (file in list) {
                if (file.isDirectory) {
                    walk(file)
                } else if (file.name.endsWith(".json", ignoreCase = true)) {
                    result.add(
                        StickerFileItem(
                            name = file.name,
                            path = file.absolutePath,
                            size = file.length(),
                            modified = file.lastModified()
                        )
                    )
                }
            }
        }
        walk(root)
        result
    }

    suspend fun copyFilesFast(sourcePaths: List<String>, destDir: File): Int = withContext(Dispatchers.IO) {
        if (!destDir.exists()) destDir.mkdirs()
        val existingNames = (destDir.list() ?: emptyArray()).toHashSet()

        val jobs = sourcePaths.map { srcPath ->
            async {
                try {
                    val srcFile = File(srcPath)
                    if (!srcFile.exists()) return@async false
                    val safeName = getUniqueNameInMemory(existingNames, srcFile.name)
                    existingNames.add(safeName)
                    val destFile = File(destDir, safeName)

                    FileInputStream(srcFile).channel.use { inChannel ->
                        FileOutputStream(destFile).channel.use { outChannel ->
                            inChannel.transferTo(0, inChannel.size(), outChannel)
                        }
                    }
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }
        jobs.awaitAll().count { it }
    }

    suspend fun moveFilesFast(sourcePaths: List<String>, destDir: File): Int = withContext(Dispatchers.IO) {
        if (!destDir.exists()) destDir.mkdirs()
        val existingNames = (destDir.list() ?: emptyArray()).toHashSet()

        val jobs = sourcePaths.map { srcPath ->
            async {
                try {
                    val srcFile = File(srcPath)
                    if (!srcFile.exists()) return@async false
                    val safeName = getUniqueNameInMemory(existingNames, srcFile.name)
                    existingNames.add(safeName)
                    val destFile = File(destDir, safeName)

                    if (srcFile.renameTo(destFile)) return@async true

                    FileInputStream(srcFile).channel.use { inCh ->
                        FileOutputStream(destFile).channel.use { outCh ->
                            inCh.transferTo(0, inCh.size(), outCh)
                        }
                    }
                    srcFile.delete()
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }
        jobs.awaitAll().count { it }
    }

    private fun getUniqueNameInMemory(existing: Set<String>, requested: String): String {
        if (!existing.contains(requested)) return requested
        val dot = requested.lastIndexOf('.')
        val base = if (dot > 0) requested.substring(0, dot) else requested
        val ext = if (dot > 0) requested.substring(dot) else ""
        var index = 2
        while (existing.contains("$base ($index)$ext")) index++
        return "$base ($index)$ext"
    }
}

package com.htmake.reader.utils

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.Bookmark
import io.legado.app.utils.MD5Utils
import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.UUID

object BookStorageMigrator {

    private val invalidNameChars = Regex("[\\\\/:*?\"<>|\\r\\n\\u0000]")

    data class FolderMigrationResult(
        val folderRenamed: Boolean,
        val oldDir: File,
        val newDir: File,
        val oldBookUrl: String,
        val newBookUrl: String,
        val oldOriginName: String,
        val newOriginName: String,
        val oldMd5: String,
        val newMd5: String,
        val movedDirectory: Boolean,
        val renamedChapterListJson: Boolean,
        val renamedCacheDir: Boolean
    )

    /**
     * Validate book name and author so they are safe to use in `storage/data/<ns>/<name>_<author>`.
     * Returns an error message string if invalid, or null if valid.
     */
    fun validateBookNameAndAuthor(name: String, author: String): String? {
        if (name.isBlank()) {
            return "书籍名称不能为空"
        }
        if (invalidNameChars.containsMatchIn(name)) {
            return "书籍名称不能包含 \\ / : * ? \" < > | 等特殊字符"
        }
        if (invalidNameChars.containsMatchIn(author)) {
            return "作者名称不能包含 \\ / : * ? \" < > | 等特殊字符"
        }
        if (name == "." || name == ".." || name.contains("..")) {
            return "书籍名称不能包含非法路径字符 .."
        }
        if (author == "." || author == ".." || author.contains("..")) {
            return "作者名称不能包含非法路径字符 .."
        }
        val folderKey = "${name}_${author}"
        if (folderKey.endsWith(".")) {
            return "作者名称不能以英文句点结尾"
        }
        if (folderKey.length > 200) {
            return "书名与作者名称总长度过长"
        }
        return null
    }

    /**
     * Rewrite a relative path pointing inside `storage/data/<userNameSpace>/<oldFolderKey>/...`
     * to `storage/data/<userNameSpace>/<newFolderKey>/...`.
     * Returns the original path unchanged if it does not reside inside the old book folder.
     */
    fun rewriteBookFolderPath(
        rawPath: String,
        userNameSpace: String,
        oldFolderKey: String,
        newFolderKey: String
    ): String {
        if (rawPath.isEmpty() || oldFolderKey == newFolderKey) {
            return rawPath
        }
        val normalized = rawPath.replace('\\', '/')
        val oldPrefix = "storage/data/$userNameSpace/$oldFolderKey"
        return when {
            normalized == oldPrefix -> {
                Paths.get("storage", "data", userNameSpace, newFolderKey).toString()
            }
            normalized.startsWith("$oldPrefix/") -> {
                val suffix = normalized.substring(oldPrefix.length + 1)
                val suffixParts = suffix.split('/').filter { it.isNotEmpty() }
                if (suffixParts.isEmpty()) {
                    Paths.get("storage", "data", userNameSpace, newFolderKey).toString()
                } else {
                    Paths.get("storage", "data", userNameSpace, newFolderKey, *suffixParts.toTypedArray()).toString()
                }
            }
            else -> rawPath
        }
    }

    /**
     * Move a book's storage folder from `<rootDir>/storage/data/<ns>/<oldName>_<oldAuthor>`
     * to `<rootDir>/storage/data/<ns>/<newName>_<newAuthor>`, compute updated bookUrl/originName,
     * and rename MD5 chapter list / cache entries when bookUrl changes.
     */
    fun migrateBookFolder(
        rootDir: String,
        userNameSpace: String,
        book: Book,
        oldName: String,
        oldAuthor: String,
        newName: String,
        newAuthor: String
    ): FolderMigrationResult {
        val oldFolderKey = "${oldName}_${oldAuthor}"
        val newFolderKey = "${newName}_${newAuthor}"
        val userDataDir = Paths.get(rootDir, "storage", "data", userNameSpace).toFile()
        val oldDir = File(userDataDir, oldFolderKey)
        val newDir = File(userDataDir, newFolderKey)
        val oldBookUrl = book.bookUrl
        val oldOriginName = book.originName
        val oldMd5 = MD5Utils.md5Encode(oldBookUrl).toString()

        if (oldFolderKey == newFolderKey) {
            return FolderMigrationResult(
                folderRenamed = false,
                oldDir = oldDir,
                newDir = newDir,
                oldBookUrl = oldBookUrl,
                newBookUrl = oldBookUrl,
                oldOriginName = oldOriginName,
                newOriginName = oldOriginName,
                oldMd5 = oldMd5,
                newMd5 = oldMd5,
                movedDirectory = false,
                renamedChapterListJson = false,
                renamedCacheDir = false
            )
        }

        // Guard against path traversal
        val canonicalUserData = userDataDir.canonicalFile
        val canonicalNewDir = newDir.canonicalFile
        if (canonicalNewDir.parentFile != canonicalUserData) {
            throw IllegalArgumentException("目标书籍目录路径不合法")
        }

        val isCaseOnlyRename = oldDir.exists() && newDir.exists() &&
            oldDir.canonicalFile == newDir.canonicalFile

        if (!isCaseOnlyRename && newDir.exists()) {
            val existingChildren = newDir.list()
            if (newDir.isDirectory && (existingChildren == null || existingChildren.isEmpty())) {
                newDir.delete()
            } else {
                throw IllegalStateException("目标书籍文件夹已存在，无法重命名：${newFolderKey}")
            }
        }

        var movedDirectory = false
        if (oldDir.exists()) {
            if (!userDataDir.exists()) {
                userDataDir.mkdirs()
            }
            if (isCaseOnlyRename) {
                val tempDir = File(userDataDir, ".rename_tmp_${UUID.randomUUID()}")
                moveDirectory(oldDir, tempDir)
                try {
                    moveDirectory(tempDir, newDir)
                } catch (e: Exception) {
                    runCatching { moveDirectory(tempDir, oldDir) }
                    throw e
                }
            } else {
                moveDirectory(oldDir, newDir)
            }
            movedDirectory = true
        }

        val newBookUrl = if (book.isLocalBook()) {
            rewriteBookFolderPath(oldBookUrl, userNameSpace, oldFolderKey, newFolderKey)
        } else {
            oldBookUrl
        }
        val isManagedUpload = oldOriginName.indexOf("localStore") < 0 && oldOriginName.indexOf("webdav") < 0
        val newOriginName = if (book.isLocalBook() && isManagedUpload) {
            rewriteBookFolderPath(oldOriginName, userNameSpace, oldFolderKey, newFolderKey)
        } else {
            oldOriginName
        }

        val newMd5 = MD5Utils.md5Encode(newBookUrl).toString()
        var renamedChapterListJson = false
        var renamedCacheDir = false

        if (newDir.exists() && oldMd5 != newMd5) {
            val oldChapterJson = File(newDir, "$oldMd5.json")
            val newChapterJson = File(newDir, "$newMd5.json")
            if (oldChapterJson.exists()) {
                if (newChapterJson.exists()) {
                    newChapterJson.delete()
                }
                moveFileOrDir(oldChapterJson, newChapterJson)
                rewriteChapterListBookUrl(newChapterJson, newBookUrl)
                renamedChapterListJson = true
            }

            val oldCacheDir = File(newDir, oldMd5)
            val newCacheDir = File(newDir, newMd5)
            if (oldCacheDir.exists()) {
                if (newCacheDir.exists()) {
                    newCacheDir.deleteRecursively()
                }
                moveDirectory(oldCacheDir, newCacheDir)
                renamedCacheDir = true
            }
        }

        return FolderMigrationResult(
            folderRenamed = true,
            oldDir = oldDir,
            newDir = newDir,
            oldBookUrl = oldBookUrl,
            newBookUrl = newBookUrl,
            oldOriginName = oldOriginName,
            newOriginName = newOriginName,
            oldMd5 = oldMd5,
            newMd5 = newMd5,
            movedDirectory = movedDirectory,
            renamedChapterListJson = renamedChapterListJson,
            renamedCacheDir = renamedCacheDir
        )
    }

    /**
     * Best-effort rollback of a prior [migrateBookFolder] call if a later step fails.
     */
    fun rollbackBookFolder(result: FolderMigrationResult) {
        if (!result.folderRenamed) return
        runCatching {
            if (result.newDir.exists() && result.oldMd5 != result.newMd5) {
                if (result.renamedChapterListJson) {
                    val newChapterJson = File(result.newDir, "${result.newMd5}.json")
                    val oldChapterJson = File(result.newDir, "${result.oldMd5}.json")
                    if (newChapterJson.exists() && !oldChapterJson.exists()) {
                        moveFileOrDir(newChapterJson, oldChapterJson)
                        rewriteChapterListBookUrl(oldChapterJson, result.oldBookUrl)
                    }
                }
                if (result.renamedCacheDir) {
                    val newCacheDir = File(result.newDir, result.newMd5)
                    val oldCacheDir = File(result.newDir, result.oldMd5)
                    if (newCacheDir.exists() && !oldCacheDir.exists()) {
                        moveDirectory(newCacheDir, oldCacheDir)
                    }
                }
            }
            if (result.movedDirectory && result.newDir.exists()) {
                val isCaseOnly = result.oldDir.exists() &&
                    result.oldDir.canonicalFile == result.newDir.canonicalFile
                if (isCaseOnly) {
                    val tempDir = File(result.newDir.parentFile, ".rename_rb_${UUID.randomUUID()}")
                    moveDirectory(result.newDir, tempDir)
                    moveDirectory(tempDir, result.oldDir)
                } else if (!result.oldDir.exists()) {
                    moveDirectory(result.newDir, result.oldDir)
                }
            }
        }
    }

    /**
     * Migrate all bookmarks belonging to (oldName, oldAuthor) to (newName, newAuthor).
     * Returns Pair(updatedJsonArray, migratedCount).
     */
    fun migrateBookmarks(
        bookmarkList: JsonArray,
        oldName: String,
        oldAuthor: String,
        newName: String,
        newAuthor: String
    ): Pair<JsonArray, Int> {
        if (oldName == newName && oldAuthor == newAuthor) {
            return Pair(bookmarkList, 0)
        }
        val result = JsonArray()
        var count = 0
        for (i in 0 until bookmarkList.size()) {
            val obj = bookmarkList.getJsonObject(i)
            val bm = obj.mapTo(Bookmark::class.java)
            if (bm.bookName == oldName && bm.bookAuthor == oldAuthor) {
                val updated = bm.copy(bookName = newName, bookAuthor = newAuthor)
                result.add(JsonObject.mapFrom(updated))
                count++
            } else {
                result.add(obj)
            }
        }
        return Pair(result, count)
    }

    private fun rewriteChapterListBookUrl(chapterJsonFile: File, newBookUrl: String) {
        runCatching {
            val raw = chapterJsonFile.readText()
            val arr = asJsonArray(raw) ?: return
            for (i in 0 until arr.size()) {
                val ch = arr.getJsonObject(i)
                if (ch != null) {
                    ch.put("bookUrl", newBookUrl)
                }
            }
            chapterJsonFile.writeText(arr.encodePrettily())
        }
    }

    private fun moveDirectory(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return
        } catch (_: Exception) {
            // Fall through to standard move
        }
        try {
            Files.move(source.toPath(), target.toPath())
            return
        } catch (_: Exception) {
            // Fall through to copy + delete (e.g., cross-device or transient Windows handle quirk)
        }
        if (!source.copyRecursively(target, overwrite = true)) {
            target.deleteRecursively()
            throw IllegalStateException("移动书籍目录失败：${source.name} -> ${target.name}")
        }
        source.deleteRecursively()
    }

    private fun moveFileOrDir(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return
        } catch (_: Exception) {
            // Fallback
        }
        source.copyTo(target, overwrite = true)
        source.delete()
    }
}

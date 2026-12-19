package com.htmake.reader.utils

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Bookmark
import io.legado.app.utils.MD5Utils
import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Paths

class BookStorageMigratorTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun testValidateBookNameAndAuthor() {
        assertNull(BookStorageMigrator.validateBookNameAndAuthor("凡人修仙传", "忘语"))
        assertNull(BookStorageMigrator.validateBookNameAndAuthor("Re.Zero", ""))
        assertNotNull(BookStorageMigrator.validateBookNameAndAuthor("", "作者"))
        assertNotNull(BookStorageMigrator.validateBookNameAndAuthor("   ", "作者"))
        assertNotNull(BookStorageMigrator.validateBookNameAndAuthor("foo/bar", "作者"))
        assertNotNull(BookStorageMigrator.validateBookNameAndAuthor("foo\\bar", "作者"))
        assertNotNull(BookStorageMigrator.validateBookNameAndAuthor("书名", "作者:1"))
        assertNotNull(BookStorageMigrator.validateBookNameAndAuthor("..secret", "作者"))
        assertNotNull(BookStorageMigrator.validateBookNameAndAuthor("书名", "author."))
    }

    @Test
    fun testMigrateManagedLocalTxtBookAndRollback() {
        val rootDir = tempFolder.root.absolutePath
        val ns = "default"
        val oldFolderKey = "旧书名_旧作者"
        val newFolderKey = "新书名_新作者"
        val fileName = "book.txt"
        val oldBookUrl = Paths.get("storage", "data", ns, oldFolderKey, fileName).toString()
        val oldMd5 = MD5Utils.md5Encode(oldBookUrl).toString()

        val oldDir = Paths.get(rootDir, "storage", "data", ns, oldFolderKey).toFile()
        oldDir.mkdirs()
        File(oldDir, fileName).writeText("第一章 测试\n正文内容。")
        val chapters = listOf(
            BookChapter(index = 0, title = "第一章 测试", url = "ch0", bookUrl = oldBookUrl)
        )
        File(oldDir, "$oldMd5.json").writeText(jsonEncode(chapters, true))
        val oldCacheDir = File(oldDir, oldMd5)
        oldCacheDir.mkdirs()
        File(oldCacheDir, "0.txt").writeText("缓存正文")

        val book = Book(
            bookUrl = oldBookUrl,
            origin = BookType.local,
            originName = oldBookUrl,
            name = "旧书名",
            author = "旧作者"
        )

        val result = BookStorageMigrator.migrateBookFolder(
            rootDir = rootDir,
            userNameSpace = ns,
            book = book,
            oldName = "旧书名",
            oldAuthor = "旧作者",
            newName = "新书名",
            newAuthor = "新作者"
        )

        val expectedNewUrl = Paths.get("storage", "data", ns, newFolderKey, fileName).toString()
        val expectedNewMd5 = MD5Utils.md5Encode(expectedNewUrl).toString()

        assertTrue(result.folderRenamed)
        assertTrue(result.movedDirectory)
        assertFalse(oldDir.exists())
        assertTrue(result.newDir.exists())
        assertTrue(File(result.newDir, fileName).exists())
        assertEquals(expectedNewUrl, result.newBookUrl)
        assertEquals(expectedNewUrl, result.newOriginName)
        assertTrue(File(result.newDir, "$expectedNewMd5.json").exists())
        assertFalse(File(result.newDir, "$oldMd5.json").exists())
        assertTrue(File(result.newDir, "$expectedNewMd5/0.txt").exists())

        val rewrittenChapters = asJsonArray(File(result.newDir, "$expectedNewMd5.json").readText())!!
        assertEquals(expectedNewUrl, rewrittenChapters.getJsonObject(0).getString("bookUrl"))

        // Verify rollback restores everything cleanly
        BookStorageMigrator.rollbackBookFolder(result)
        assertTrue(oldDir.exists())
        assertFalse(result.newDir.exists())
        assertTrue(File(oldDir, "$oldMd5.json").exists())
        assertTrue(File(oldDir, "$oldMd5/0.txt").exists())
        val restoredChapters = asJsonArray(File(oldDir, "$oldMd5.json").readText())!!
        assertEquals(oldBookUrl, restoredChapters.getJsonObject(0).getString("bookUrl"))
    }

    @Test
    fun testMigrateLocalStoreBookPreservesOriginName() {
        val rootDir = tempFolder.root.absolutePath
        val ns = "default"
        val oldFolderKey = "旧名_作者A"
        val newFolderKey = "新名_作者B"
        val oldBookUrl = Paths.get("storage", "data", ns, oldFolderKey, "demo.epub").toString()
        val localStoreOrigin = Paths.get("storage", "localStore", ns, "demo.epub").toString()

        val oldDir = Paths.get(rootDir, "storage", "data", ns, oldFolderKey).toFile()
        File(oldDir, "demo.epub/index/OEBPS").mkdirs()
        File(oldDir, "demo.epub/index/OEBPS/ch1.xhtml").writeText("<p>hello</p>")

        val book = Book(
            bookUrl = oldBookUrl,
            origin = BookType.local,
            originName = localStoreOrigin,
            name = "旧名",
            author = "作者A"
        )

        val result = BookStorageMigrator.migrateBookFolder(
            rootDir = rootDir,
            userNameSpace = ns,
            book = book,
            oldName = "旧名",
            oldAuthor = "作者A",
            newName = "新名",
            newAuthor = "作者B"
        )

        val expectedNewUrl = Paths.get("storage", "data", ns, newFolderKey, "demo.epub").toString()
        assertEquals(expectedNewUrl, result.newBookUrl)
        assertEquals(localStoreOrigin, result.newOriginName)
        assertTrue(File(result.newDir, "demo.epub/index/OEBPS/ch1.xhtml").exists())
    }

    @Test
    fun testMigrateOnlineBookPreservesBookUrlAndMovesCacheDir() {
        val rootDir = tempFolder.root.absolutePath
        val ns = "default"
        val remoteUrl = "https://example.com/book/123"
        val md5 = MD5Utils.md5Encode(remoteUrl).toString()

        val oldDir = Paths.get(rootDir, "storage", "data", ns, "网文旧名_作者").toFile()
        oldDir.mkdirs()
        File(oldDir, "$md5.json").writeText("[]")

        val book = Book(
            bookUrl = remoteUrl,
            origin = "https://example.com",
            originName = "示例书源",
            name = "网文旧名",
            author = "作者"
        )

        val result = BookStorageMigrator.migrateBookFolder(
            rootDir = rootDir,
            userNameSpace = ns,
            book = book,
            oldName = "网文旧名",
            oldAuthor = "作者",
            newName = "网文新名",
            newAuthor = "作者"
        )

        assertEquals(remoteUrl, result.newBookUrl)
        assertEquals("示例书源", result.newOriginName)
        assertTrue(File(result.newDir, "$md5.json").exists())
        assertFalse(oldDir.exists())
    }

    @Test
    fun testMigrateConflictThrowsWithoutModifyingOldDir() {
        val rootDir = tempFolder.root.absolutePath
        val ns = "default"
        val oldDir = Paths.get(rootDir, "storage", "data", ns, "书A_作者").toFile()
        val conflictDir = Paths.get(rootDir, "storage", "data", ns, "书B_作者").toFile()
        oldDir.mkdirs()
        conflictDir.mkdirs()
        File(oldDir, "a.txt").writeText("A")
        File(conflictDir, "b.txt").writeText("B")

        val book = Book(
            bookUrl = Paths.get("storage", "data", ns, "书A_作者", "a.txt").toString(),
            origin = BookType.local,
            originName = Paths.get("storage", "data", ns, "书A_作者", "a.txt").toString(),
            name = "书A",
            author = "作者"
        )

        try {
            BookStorageMigrator.migrateBookFolder(
                rootDir = rootDir,
                userNameSpace = ns,
                book = book,
                oldName = "书A",
                oldAuthor = "作者",
                newName = "书B",
                newAuthor = "作者"
            )
            fail("Expected IllegalStateException on non-empty target folder conflict")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("已存在"))
        }
        assertTrue(File(oldDir, "a.txt").exists())
        assertTrue(File(conflictDir, "b.txt").exists())
    }

    @Test
    fun testMigrateBookmarks() {
        val list = JsonArray()
            .add(JsonObject.mapFrom(Bookmark(bookName = "旧书", bookAuthor = "旧作者", chapterIndex = 2, chapterName = "第二章", bookText = "摘录1")))
            .add(JsonObject.mapFrom(Bookmark(bookName = "其他书", bookAuthor = "其他作者", chapterIndex = 0, chapterName = "序章", bookText = "摘录2")))
            .add(JsonObject.mapFrom(Bookmark(bookName = "旧书", bookAuthor = "旧作者", chapterIndex = 5, chapterName = "第五章", bookText = "摘录3")))

        val (updated, count) = BookStorageMigrator.migrateBookmarks(list, "旧书", "旧作者", "新书", "新作者")
        assertEquals(2, count)
        assertEquals(3, updated.size())

        val b0 = updated.getJsonObject(0).mapTo(Bookmark::class.java)
        val b1 = updated.getJsonObject(1).mapTo(Bookmark::class.java)
        val b2 = updated.getJsonObject(2).mapTo(Bookmark::class.java)

        assertEquals("新书", b0.bookName)
        assertEquals("新作者", b0.bookAuthor)
        assertEquals(2, b0.chapterIndex)

        assertEquals("其他书", b1.bookName)
        assertEquals("其他作者", b1.bookAuthor)

        assertEquals("新书", b2.bookName)
        assertEquals("新作者", b2.bookAuthor)
        assertEquals(5, b2.chapterIndex)
    }
}

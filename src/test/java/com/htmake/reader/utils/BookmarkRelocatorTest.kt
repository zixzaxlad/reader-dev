package com.htmake.reader.utils

import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Bookmark
import org.junit.Assert.*
import org.junit.Test

class BookmarkRelocatorTest {

    private fun makeChapters(items: List<Pair<String, String>>): Pair<List<BookChapter>, (BookChapter) -> String?> {
        val chapters = items.mapIndexed { idx, (title, _) ->
            BookChapter(index = idx, title = title, url = "ch_$idx")
        }
        val contentMap = HashMap<Int, String>()
        items.forEachIndexed { idx, (_, body) -> contentMap[idx] = body }
        val provider: (BookChapter) -> String? = { ch -> contentMap[ch.index] }
        return Pair(chapters, provider)
    }

    @Test
    fun testRelocateAfterChaptersInsertedBeforeBookmark() {
        val (newChapters, provider) = makeChapters(
            listOf(
                "序章 世界观" to "很久很久以前，天地初开。",
                "楔子 前传" to "一切故事的起点都在北境。",
                "第一章 启程" to "少年背起行囊离开了村庄。",
                "第二章 初遇" to "林风推开破旧的木门，看到桌上摆着一盏昏黄的油灯。\n门外风雪呼啸，吹得窗纸啪啪作响。",
                "第三章 告别" to "次日清晨，雨过天晴。"
            )
        )
        // Old bookmark was at index 1 ("第二章 初遇"), now shifted to index 3 after 2 chapters inserted before it
        val bm = Bookmark(
            bookName = "测试小说",
            bookAuthor = "作者A",
            chapterIndex = 1,
            chapterName = "第二章 初遇",
            bookText = "林风推开破旧的木门，看到桌上摆着一盏昏黄的油灯。\n门外风雪呼啸，吹得窗纸啪啪作响。"
        )

        val summary = BookmarkRelocator.relocateBookmarks(listOf(bm), newChapters, provider)
        assertEquals(1, summary.remappedCount)
        assertEquals(0, summary.unmatchedCount)
        assertEquals(3, summary.updatedBookmarks[0].chapterIndex)
        assertEquals("第二章 初遇", summary.updatedBookmarks[0].chapterName)
    }

    @Test
    fun testRelocateAfterChaptersDeletedAndRenumbered() {
        val (newChapters, provider) = makeChapters(
            listOf(
                "第1章 开始" to "故事开始了。",
                "第2章 新的编号" to "前面删了两章，这里保留核心段落。\n黑夜中传来清脆的钟声，回荡在山谷之间。\n所有人都停下了脚步。",
                "第3章 尾声" to "故事结束。"
            )
        )
        // Old bookmark was at index 5 with old chapter number "第6章 旧标题"
        val bm = Bookmark(
            bookName = "测试小说",
            bookAuthor = "作者A",
            chapterIndex = 5,
            chapterName = "第6章 旧标题",
            bookText = "黑夜中传来清脆的钟声，回荡在山谷之间。\n所有人都停下了脚步。"
        )

        val summary = BookmarkRelocator.relocateBookmarks(listOf(bm), newChapters, provider)
        assertEquals(1, summary.remappedCount)
        assertEquals(1, summary.updatedBookmarks[0].chapterIndex)
        assertEquals("第2章 新的编号", summary.updatedBookmarks[0].chapterName)
    }

    @Test
    fun testRelocateWhenTextAddedBeforeAndDeletedAfterBookmark() {
        val (newChapters, provider) = makeChapters(
            listOf(
                "第1章 引子" to "新增的前置章节。",
                "第2章 暗潮" to "新增的一段很长的前置描写，用来铺垫气氛。\n" +
                    "林风推开破旧的木门，看到桌上摆着一盏昏黄的油灯。\n" +
                    "这里原本的后文被大幅删改，替换成了全新的剧情走向。"
            )
        )
        // Old bookmark recorded 3 paragraphs; paragraphs 2 & 3 after the bookmarked line were deleted/rewritten!
        val bm = Bookmark(
            bookName = "测试小说",
            bookAuthor = "作者A",
            chapterIndex = 0,
            chapterName = "第1章 暗潮",
            bookText = "林风推开破旧的木门，看到桌上摆着一盏昏黄的油灯。\n" +
                "原本的第二段已经被作者删掉了。\n" +
                "原本的第三段也不复存在。"
        )

        val summary = BookmarkRelocator.relocateBookmarks(listOf(bm), newChapters, provider)
        assertEquals(1, summary.remappedCount)
        assertEquals(1, summary.updatedBookmarks[0].chapterIndex)
        assertEquals("第2章 暗潮", summary.updatedBookmarks[0].chapterName)
    }

    @Test
    fun testRelocateWhenBookmarkedFirstParagraphWasRenumberedTitleOrDeleted() {
        val (newChapters, provider) = makeChapters(
            listOf(
                "第1章 序" to "前言内容。",
                "第2章 序二" to "更多前言。",
                "第3章 风雨夜" to "雨点打在青石板上，溅起一朵朵水花。\n街角的茶馆里还亮着一盏灯，掌柜正在拨弄算盘。"
            )
        )
        // Bookmark started on the old <h3> title "第1章 风雨夜", which got renumbered to "第3章 风雨夜"
        val bm = Bookmark(
            bookName = "测试小说",
            bookAuthor = "作者A",
            chapterIndex = 0,
            chapterName = "第1章 风雨夜",
            bookText = "第1章 风雨夜\n雨点打在青石板上，溅起一朵朵水花。\n街角的茶馆里还亮着一盏灯，掌柜正在拨弄算盘。"
        )

        val summary = BookmarkRelocator.relocateBookmarks(listOf(bm), newChapters, provider)
        assertEquals(1, summary.remappedCount)
        assertEquals(2, summary.updatedBookmarks[0].chapterIndex)
        assertEquals("第3章 风雨夜", summary.updatedBookmarks[0].chapterName)
    }

    @Test
    fun testRelocateWithMinorEditsInsideBookmarkedParagraph() {
        val (newChapters, provider) = makeChapters(
            listOf(
                "第一章" to "无关章节内容。",
                "第二章" to "无关章节内容二。",
                "第三章" to "林风缓缓推开那扇破旧的木门，看见桌上静静摆着一盏昏黄的油灯，火苗微微摇曳。"
            )
        )
        // Slight wording edits inside the single bookmarked paragraph
        val bm = Bookmark(
            bookName = "测试小说",
            bookAuthor = "作者A",
            chapterIndex = 0,
            chapterName = "第一章",
            bookText = "林风推开那扇破旧的木门，看到桌上摆着一盏昏黄的油灯，火苗摇曳。"
        )

        val summary = BookmarkRelocator.relocateBookmarks(listOf(bm), newChapters, provider)
        assertEquals(1, summary.remappedCount)
        assertEquals(2, summary.updatedBookmarks[0].chapterIndex)
    }

    @Test
    fun testRelocateReadingProgressFallbackToSubtitle() {
        val (newChapters, provider) = makeChapters(
            listOf(
                "第1章 番外" to "新增番外。",
                "第2章 决战前夜" to "完全重写后的正文内容。"
            )
        )
        val result = BookmarkRelocator.relocatePosition(
            oldIndex = 0,
            oldTitle = "第1章 决战前夜",
            anchorText = "已经被彻底删除的旧正文内容。",
            newChapters = newChapters,
            textProvider = provider
        )
        assertTrue(result.matched)
        assertEquals(1, result.chapterIndex)
        assertEquals("title", result.matchType)
    }
}

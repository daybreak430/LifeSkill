package com.lifeskill.app

import com.lifeskill.app.data.asksForComparison
import com.lifeskill.app.data.asksForLessonImage
import com.lifeskill.app.data.declinesLessonImage
import com.lifeskill.app.data.publicImageQuery
import com.lifeskill.app.data.distinctSubjects
import org.junit.Assert.*
import org.junit.Test

class LessonImagesTest {
    @Test fun acceptsPublicSubjectsAndRejectsIdentifiers() {
        assertEquals("银杏 叶片", publicImageQuery(" 银杏  叶片 "))
        assertEquals("white bottle", publicImageQuery("white bottle"))
        listOf("https://example.org", "a@b.com", "账号 123", "138 1234 5678", "sk-test",
            "138-1234-5678", "a".repeat(70), "地址 北京").forEach { assertNull(publicImageQuery(it)) }
    }

    @Test fun respectsTextOnlyAndRecognizesVisualComparisons() {
        listOf("只要文字", "不要给我配图", "请用纯文字讲解", "不用照片").forEach { assertTrue(declinesLessonImage(it)) }
        assertFalse(declinesLessonImage("这张照片的构图如何"))
        val question = "请用照片对比向日葵和雏菊的花盘。"
        assertTrue(asksForLessonImage(question))
        assertTrue(asksForComparison(question))
        assertFalse(distinctSubjects("向日葵 花盘 特写", "向日葵 花盘"))
        assertTrue(distinctSubjects("向日葵 花盘", "雏菊 花盘"))
        assertFalse(asksForComparison("想看一张照片"))
    }
}

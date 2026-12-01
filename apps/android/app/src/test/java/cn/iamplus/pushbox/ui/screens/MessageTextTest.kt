package cn.iamplus.pushbox.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageTextTest {

    @Test
    fun badgeOnlyForTypesTheBodyCannotExplain() {
        assertNull(typeBadge("text"))
        assertNull(typeBadge("image"))
        assertNull(typeBadge("link"))
        assertEquals("Markdown", typeBadge("markdown"))
        assertEquals("文件", typeBadge("file"))
    }

    @Test
    fun urlTailPunctuationIsNotPartOfTheAddress() {
        assertEquals("https://example.com/z", trimUrlTail("https://example.com/z。"))
        assertEquals("https://example.com/z", trimUrlTail("https://example.com/z，"))
        assertEquals("https://example.com/z", trimUrlTail("https://example.com/z）"))
        assertEquals("https://example.com/z", trimUrlTail("https://example.com/z"))
    }

    @Test
    fun balancedParenInsideUrlIsKept() {
        assertEquals("https://en.wikipedia.org/wiki/A_(b)",
            trimUrlTail("https://en.wikipedia.org/wiki/A_(b)"))
    }
}

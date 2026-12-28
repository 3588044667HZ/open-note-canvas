package com.opennote.canvas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownMathPreviewTest {

    @Test
    fun detectsInlineDollarMath() {
        assertTrue(hasMarkdownMath("Euler: \$e^{i\\pi} + 1 = 0\$."))
        assertTrue(hasMarkdownMath("\$a_1 * b_2\$"))
    }

    @Test
    fun detectsDisplayDollarMathAcrossLines() {
        assertTrue(hasMarkdownMath("Before\n\n\$\$\n\\sum_{i=1}^n i = \\frac{n(n+1)}{2}\n\$\$\n\nAfter"))
        assertTrue(hasMarkdownMath("\$\$x^2\$\$"))
    }

    @Test
    fun detectsParenAndBracketDelimiters() {
        assertTrue(hasMarkdownMath("Inline \\(a*b\\) here"))
        assertTrue(hasMarkdownMath("Display \\[\n\\int_0^1 x\\,dx\n\\]\n"))
    }

    @Test
    fun ignoresMathInsideFencedCodeBlocks() {
        assertFalse(hasMarkdownMath("```latex\n\$x^2\$\n\$\$y\$\$\n\\(z\\)\n```\n"))
        assertFalse(hasMarkdownMath("~~~\n\\[a\\]\n~~~\n"))
        assertTrue(hasMarkdownMath("```\n\$x\$\n```\n\n\$y\$"))
    }

    @Test
    fun ignoresMathInsideInlineCode() {
        assertFalse(hasMarkdownMath("Use `\$x\$` or ``\$\$y\$\$`` literally"))
        assertTrue(hasMarkdownMath("Use `code` and then \$x\$"))
    }

    @Test
    fun honorsEscapedDollarAndBackslash() {
        assertFalse(hasMarkdownMath("Price is \\\$5 and \\\$x\\\$"))
        assertFalse(hasMarkdownMath("\\\\(x\\\\)"))
        assertFalse(hasMarkdownMath("\\\\( a \\\\)"))
    }

    @Test
    fun rejectsCurrencyAndWhitespaceFalsePositives() {
        assertFalse(hasMarkdownMath("It costs \$5 and \$10 today."))
        assertFalse(hasMarkdownMath("Total: \$5.00"))
        assertFalse(hasMarkdownMath("Spaces \$ x\$ are not math"))
        assertFalse(hasMarkdownMath("Spaces \$x \$ are not math"))
        assertFalse(hasMarkdownMath("Empty \$\$ is not math"))
        assertFalse(hasMarkdownMath("Empty \\( \\) is not math"))
        assertFalse(hasMarkdownMath("Digit follow \$x\$2"))
        assertFalse(hasMarkdownMath("unclosed \$x and more"))
        assertFalse(hasMarkdownMath("plain text only"))
        assertFalse(hasMarkdownMath(""))
        assertTrue(hasMarkdownMath("Costs \$5 but \$a+b\$ is math"))
    }

    @Test
    fun escapedDisplayDelimitersDoNotCount() {
        assertFalse(hasMarkdownMath("literal \\\$\\\$ not math"))
        assertFalse(hasMarkdownMath("literal \\\\[not math\\\\]"))
    }

    @Test
    fun jsStringLiteralEscapesSpecialCharacters() {
        val src = "a\"b\\c\nd\re\tf\u0001g\u2028h\u2029i"
        assertEquals(
            "\"a\\\"b\\\\c\\nd\\re\\tf\\u0001g\\u2028h\\u2029i\"",
            jsStringLiteral(src),
        )
        assertEquals("\"</script>\"", jsStringLiteral("</script>"))
    }

    @Test
    fun themeJsonContainsHexColors() {
        val json = markdownPreviewThemeJson(
            bg = androidx.compose.ui.graphics.Color(0xFFFDF8EE),
            fg = androidx.compose.ui.graphics.Color(0xFF2A2218),
            muted = androidx.compose.ui.graphics.Color(0xFF7A6F60),
            primary = androidx.compose.ui.graphics.Color(0xFF8A5A2B),
            codeBg = androidx.compose.ui.graphics.Color(0xFFEFE8D4),
            divider = androidx.compose.ui.graphics.Color(0xFFD9D0BC),
        )
        assertEquals(
            "{\"bg\":\"#FDF8EE\",\"fg\":\"#2A2218\",\"muted\":\"#7A6F60\"," +
                "\"primary\":\"#8A5A2B\",\"codeBg\":\"#EFE8D4\",\"divider\":\"#D9D0BC\"}",
            json,
        )
    }

    @Test
    fun onlyExternalHttpLinksAreAllowed() {
        assertTrue(isHttpPreviewLink("https://example.com/a?b=1"))
        assertTrue(isHttpPreviewLink("http://example.com"))
        assertFalse(isHttpPreviewLink("javascript:alert(1)"))
        assertFalse(isHttpPreviewLink("file:///etc/passwd"))
        assertFalse(isHttpPreviewLink("data:text/html,<script>"))
        assertFalse(isHttpPreviewLink("https://appassets.androidplatform.net/md-preview/index.html"))
        assertFalse(isHttpPreviewLink("https://"))
        assertFalse(isHttpPreviewLink("https://example.com/" + "a".repeat(5000)))
    }

    @Test
    fun detectsScreenshotStyleLatexDelimitersAndBmatrix() {
        val markdown = """
            # 关节动力学

            关节角速度满足 \( \dot{\theta}_0 = \omega_0 \)，初始值 \(\theta_0 = 0\)。

            \[
            \theta_0 = \begin{bmatrix}
            1 & 2 \\
            3 & 4
            \end{bmatrix}
            \]

            ```latex
            \[ x^2 \]
            ```
        """.trimIndent()
        assertTrue(hasMarkdownMath(markdown))
        assertTrue(hasMarkdownMath("\\[\n\\theta_0 = \\begin{bmatrix} 1 \\\\ 2 \\end{bmatrix}\n\\]"))
        assertTrue(hasMarkdownMath("Value \\(\\theta_0\\)"))
        assertFalse(hasMarkdownMath("```latex\n\\[\n\\theta_0\n\\]\n```"))
    }

    @Test
    fun contentPayloadEscapesMarkdownAndEmbedsTheme() {
        val markdown = "Quote \"x\" and \\theta_0\n\tline\u0001\u2028</script>"
        val payload = markdownPreviewContentPayload(
            version = 7,
            markdown = markdown,
            themeJson = "{\"bg\":\"#FDF8EE\"}",
            truncated = true,
        )
        assertEquals(
            """{"version":7,"markdown":"Quote \"x\" and \\theta_0\n\tline\u0001\u2028</script>","theme":{"bg":"#FDF8EE"},"truncated":true}""",
            payload,
        )
        assertTrue(
            markdownPreviewContentPayload(1, "x", "not-json", false)
                .contains("\"theme\":{},\"truncated\":false"),
        )
        assertEquals("\"a\\\"b\\\\c\\nd\"", jsonStringLiteral("a\"b\\c\nd"))
    }

    @Test
    fun scrollPayloadIsCompactJson() {
        assertEquals("{\"serial\":3,\"index\":-1}", markdownPreviewScrollPayload(3, -1))
        assertEquals("{\"serial\":0,\"index\":2}", markdownPreviewScrollPayload(0, 2))
    }

    @Test
    fun bridgeStateBumpsContentVersionOnlyWhenSnapshotChanges() {
        val state = MarkdownPreviewBridgeState()
        val theme = "{\"bg\":\"#FFFFFF\"}"
        assertEquals(0, state.contentVersion())
        assertTrue(state.contentPayload().startsWith("{\"version\":0,\"markdown\":\"\","))

        state.updateContent("first", theme, false)
        assertEquals(1, state.contentVersion())
        state.updateContent("first", theme, false)
        assertEquals(1, state.contentVersion())
        state.updateContent("second", theme, false)
        assertEquals(2, state.contentVersion())
        state.updateContent("second", "{\"bg\":\"#000000\"}", false)
        assertEquals(3, state.contentVersion())
        state.updateContent("second", "{\"bg\":\"#000000\"}", true)
        assertEquals(4, state.contentVersion())

        val payload = state.contentPayload()
        assertTrue(payload.startsWith("{\"version\":4,\"markdown\":\"second\","))
        assertTrue(payload.endsWith("\"theme\":{\"bg\":\"#000000\"},\"truncated\":true}"))
    }

    @Test
    fun bridgeStateIncrementsScrollSerialForEveryRequest() {
        val state = MarkdownPreviewBridgeState()
        assertEquals("{\"serial\":0,\"index\":-1}", state.scrollPayload())
        state.updateScroll(2)
        assertEquals(1, state.scrollSerial())
        assertEquals("{\"serial\":1,\"index\":2}", state.scrollPayload())
        state.updateScroll(2)
        assertEquals(2, state.scrollSerial())
        assertEquals("{\"serial\":2,\"index\":2}", state.scrollPayload())
        state.updateScroll(5)
        assertEquals(3, state.scrollSerial())
        assertEquals("{\"serial\":3,\"index\":5}", state.scrollPayload())
    }

    @Test
    fun detectsMarkdownImagesOutsideCode() {
        assertTrue(hasMarkdownImages("![alt](http://192.168.1.10:5000/api/attachments/a1/download)"))
        assertTrue(hasMarkdownImages("Before\n\n![图](/api/attachments/a1/download?size=thumb)\n"))
        assertTrue(hasMarkdownImages("![plain](https://example.com/pic.png)"))
        assertTrue(hasMarkdownImages("![a [nested]](img.png)"))
        assertFalse(hasMarkdownImages("plain text only"))
        assertFalse(hasMarkdownImages("[link](http://example.com/a.png)"))
        assertFalse(hasMarkdownImages("![missing destination]()"))
        assertFalse(hasMarkdownImages("escaped \\![alt](img.png)"))
        assertFalse(hasMarkdownImages("`![alt](img.png)`"))
        assertFalse(hasMarkdownImages("```md\n![alt](img.png)\n```\n"))
        assertFalse(hasMarkdownImages("~~~\n![alt](img.png)\n~~~\n"))
        assertTrue(hasMarkdownImages("```\ncode\n```\n\n![alt](img.png)"))
        assertFalse(hasMarkdownImages(""))
    }

    @Test
    fun requiresWebPreviewForMathOrImagesOnly() {
        assertFalse(requiresWebMarkdownPreview("Plain paragraph with a [link](https://example.com)."))
        assertTrue(requiresWebMarkdownPreview("Math \$x^2\$"))
        assertTrue(requiresWebMarkdownPreview("![img](https://example.com/a.png)"))
        assertTrue(requiresWebMarkdownPreview("![img](/api/attachments/id/download?size=thumb)"))
        assertFalse(requiresWebMarkdownPreview("```\n![x](y.png) \$z\$\n```"))
    }

    @Test
    fun attachmentImageSrcMatcherMirrorsJsRewriter() {
        assertTrue(isMarkdownAttachmentImageSrc("http://192.168.1.10:5000/api/attachments/abc/download"))
        assertTrue(isMarkdownAttachmentImageSrc("https://example.com/api/attachments/abc/download?size=thumb"))
        assertTrue(isMarkdownAttachmentImageSrc("/api/attachments/550e8400-e29b-41d4-a716-446655440000/download"))
        assertTrue(isMarkdownAttachmentImageSrc("/API/Attachments/abc-1/download?size=thumb"))
        assertTrue(isMarkdownAttachmentImageSrc("  /api/attachments/a.b_c/download  "))
        assertFalse(isMarkdownAttachmentImageSrc(""))
        assertFalse(isMarkdownAttachmentImageSrc("/api/attachments/a/download/extra"))
        assertFalse(isMarkdownAttachmentImageSrc("/api/attachments/../download"))
        assertFalse(isMarkdownAttachmentImageSrc("/api/attachments/a..b/download"))
        assertFalse(isMarkdownAttachmentImageSrc("/api/attachments/a/download?foo=bar"))
        assertFalse(isMarkdownAttachmentImageSrc("/api/attachments/a/download#frag"))
        assertFalse(isMarkdownAttachmentImageSrc("//example.com/api/attachments/a/download"))
        assertFalse(isMarkdownAttachmentImageSrc("http://user@example.com/api/attachments/a/download"))
        assertFalse(isMarkdownAttachmentImageSrc("javascript:alert(1)"))
        assertFalse(isMarkdownAttachmentImageSrc("https://example.com/static/pic.png"))
        assertFalse(isMarkdownAttachmentImageSrc("/api/library/files/a/content"))
        assertFalse(isMarkdownAttachmentImageSrc("/api/attachments/" + "x".repeat(129) + "/download"))
    }
}

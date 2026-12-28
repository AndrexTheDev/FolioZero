package dev.foliozero.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SseParserTest {

    @Test
    fun parsesDeltaContentFrames() {
        val block = """
            data: {"choices":[{"delta":{"content":"Im "}}]}

            data: {"choices":[{"delta":{"content":"ſiefigen"}}]}

            data: [DONE]
        """.trimIndent()
        val fragments = SseParser.parseBlock(block)
        assertEquals(listOf("Im ", "ſiefigen", SseParser.DONE), fragments)
    }

    @Test
    fun ignoresKeepaliveAndNullContent() {
        val block = """
            : keep-alive
            data: {"choices":[{"delta":{"role":"assistant","content":null}}]}
        """.trimIndent()
        assertTrue(SseParser.parseBlock(block).isEmpty())
    }

    @Test
    fun unescapesJsonStringEscapes() {
        assertEquals("a\nb\"c\\dA", SseParser.unescapeJsonString("a\\nb\\\"c\\\\d\\u0041"))
    }

    @Test
    fun requestJsonContainsModelStreamAndImage() {
        val json = SseParser.buildChatRequestJson("kurrent-1b", byteArrayOf(1, 2, 3), 4096)
        assertTrue(json.contains("\"model\":\"kurrent-1b\""))
        assertTrue(json.contains("\"stream\":true"))
        assertTrue(json.contains("\"max_tokens\":4096"))
        assertTrue(json.contains("data:image/jpeg;base64,"))
        assertTrue(json.contains("\"type\":\"image_url\""))
    }

    @Test
    fun bridgeDisabledByDefault() {
        // Datenschutz-Regel: ohne explizite Aktivierung kein Netzwerkpfad.
        assertEquals(false, ServerBridgeSettings().enabled)
    }
}

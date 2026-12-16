package net.clickarr.core.common

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

class StudioHtmlTest {
    @Test
    fun `renders token-scoped API endpoints and tabs`() {
        val html = StudioHtml.render("tok7892a", "Living Room TV")

        html shouldContain "const BASE = \"/tok7892a\";"
        html shouldContain "/api/state"
        html shouldContain "/api/channels"
        html shouldContain "/api/channels/reorder"
        html shouldContain "/api/groups"
        html shouldContain "Clickarr Channel Studio - Living Room TV"
    }

    @Test
    fun `contains zero external URLs or CDN references`() {
        val html = StudioHtml.render("abcd2345", "Den TV")

        html shouldNotContain "http://"
        html shouldNotContain "https://"
        html shouldNotContain "cdn."
        html shouldNotContain "googleapis"
        html shouldNotContain "unpkg"
        html shouldNotContain "jsdelivr"
    }

    @Test
    fun `escapes device names and falls back when blank`() {
        val escaped = StudioHtml.render("k9m4p2q7", "TV <script>alert(\"x\")</script> & 'Den'")

        escaped shouldContain "TV &lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt; &amp; &#39;Den&#39;"
        escaped shouldNotContain "<script>alert"

        val fallback = StudioHtml.render("k9m4p2q7", "   ")
        fallback shouldContain "Clickarr Channel Studio - Clickarr TV"
        StudioHtml.escapeHtml("<a & \"b\" 'c'>") shouldBe "&lt;a &amp; &quot;b&quot; &#39;c&#39;&gt;"
    }
}

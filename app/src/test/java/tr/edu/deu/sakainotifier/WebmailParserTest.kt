package tr.edu.deu.sakainotifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import tr.edu.deu.sakainotifier.data.api.DeuWebmailClient

class WebmailParserTest {

    @Test
    fun normalizeEmail_appendsDefaultStudentDomainWhenMissing() {
        assertEquals("ad.soyad@ogr.deu.edu.tr", DeuWebmailClient.normalizeEmail(" ad.soyad "))
        assertEquals("hoca@deu.edu.tr", DeuWebmailClient.normalizeEmail("hoca@deu.edu.tr"))
    }

    @Test
    fun unescapeHtml_decodesEntitiesAndUnicodeEscapes() {
        val input = "S\\u0131nav &amp; &quot;Duyuru&quot; &#39;2026&#39;"
        assertEquals("Sınav & \"Duyuru\" '2026'", DeuWebmailClient.unescapeHtml(input))
    }

    @Test
    fun extractJsonObject_handlesNestedBracesAndStrings() {
        val payload = """this.add_message_row(123, {"subject":"Test {braces}","nested":{"a":1}}, false);"""
        val startIdx = payload.indexOf('{')
        val extracted = DeuWebmailClient.extractJsonObject(payload, startIdx)
        assertNotNull(extracted)
        assertEquals("""{"subject":"Test {braces}","nested":{"a":1}}""", extracted)
    }

    @Test
    fun extractJsonObject_returnsNullForInvalidStart() {
        assertNull(DeuWebmailClient.extractJsonObject("abc", 0))
    }

    @Test
    fun extractCookies_parsesSetCookieHeaders() {
        val headers = listOf(
            "roundcube_sessid=abc123; path=/; HttpOnly",
            "F5_STICKY=xyz789; Secure"
        )
        val cookies = DeuWebmailClient.extractCookies(headers)
        assertEquals("abc123", cookies["roundcube_sessid"])
        assertEquals("xyz789", cookies["F5_STICKY"])
    }

    @Test
    fun parseSender_extractsContactNameAndFallbacks() {
        val client = DeuWebmailClient()
        val html = """<span class="rcmContactAddress" title="bilgi@deu.edu.tr">Öğrenci İşleri</span>"""
        assertEquals("Öğrenci İşleri", client.parseSender(html))

        val titleOnly = """<span title="sekreterlik@deu.edu.tr"></span>"""
        assertEquals("sekreterlik@deu.edu.tr", client.parseSender(titleOnly))

        assertEquals("Bilinmeyen Gönderen", client.parseSender(""))
    }
}

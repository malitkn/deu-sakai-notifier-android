package tr.edu.deu.sakainotifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tr.edu.deu.sakainotifier.data.model.SakaiAttachment
import tr.edu.deu.sakainotifier.data.model.SakaiNotification
import tr.edu.deu.sakainotifier.data.parser.SakaiParser

class SakaiParserEnrichmentTest {

    private fun baseNotification(ref: String?): SakaiNotification {
        return SakaiNotification(
            sakaiId = "notif-1",
            contentHash = "hash-1",
            title = "Vize Sınavı Duyurusu",
            body = "Kısa özet",
            siteTitle = "MAT 101",
            url = "https://online.deu.edu.tr/portal",
            publishedAt = "01.12.2026 12:00",
            rawJson = "{}",
            accountUsername = "20240001@ogr.deu.edu.tr",
            isEmail = false,
            fromDisplayName = "Prof. Dr. Ahmet Yılmaz",
            event = "annc.new",
            tool = "sakai.announcements",
            ref = ref,
            attachments = listOf(
                SakaiAttachment(
                    name = "sinav_programi.pdf",
                    url = "https://online.deu.edu.tr/access/content/group/123/sinav_programi.pdf",
                    sizeBytes = 20480L
                )
            )
        )
    }

    @Test
    fun resolveDetailUrl_mapsAnnouncementMsgRefToDirectEndpoint() {
        val notif = baseNotification("/announcement/msg/abc-123/main/msg-999")
        val resolved = SakaiParser.resolveDetailUrl(notif)
        assertEquals("https://online.deu.edu.tr/direct/announcement/msg-999.json", resolved)
    }

    @Test
    fun resolveDetailUrl_mapsGenericRefToDirectJson() {
        val notif = baseNotification("/assignment/item-42")
        val resolved = SakaiParser.resolveDetailUrl(notif)
        assertEquals("https://online.deu.edu.tr/direct/assignment/item-42.json", resolved)
    }

    @Test
    fun resolveDetailUrl_returnsNullWhenRefMissing() {
        val notif = baseNotification(null)
        assertNull(SakaiParser.resolveDetailUrl(notif))
    }

    @Test
    fun stripHtml_cleansTagsAndEntities() {
        val raw = "<p>Merhaba &amp; &quot;Hoşgeldiniz&quot;</p><br/><div>Ders&nbsp;saati</div>"
        val clean = SakaiNotification.stripHtml(raw)
        assertEquals("Merhaba & \"Hoşgeldiniz\"\n\nDers saati", clean)
    }
}

package tr.edu.deu.sakainotifier.data.parser

import org.json.JSONArray
import org.json.JSONObject
import tr.edu.deu.sakainotifier.data.model.SakaiNotification

object SakaiParser {
    /**
     * Parses raw response from Sakai /api/users/me/notifications.
     * Supports:
     * - Empty array: `[]`
     * - Array of objects: `[{...}, {...}]`
     * - Wrapped objects: `{"notifications": [...]}` or `{"data": [...]}`
     */
    fun parseNotifications(rawResponse: String): List<SakaiNotification> {
        val trimmed = rawResponse.trim()
        if (trimmed.isEmpty() || trimmed == "[]" || trimmed == "null") {
            return emptyList()
        }

        val notifications = mutableListOf<SakaiNotification>()

        try {
            if (trimmed.startsWith("[")) {
                val jsonArray = JSONArray(trimmed)
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.optJSONObject(i)
                    if (obj != null) {
                        notifications.add(SakaiNotification.fromJsonObject(obj))
                    }
                }
            } else if (trimmed.startsWith("{")) {
                val jsonObject = JSONObject(trimmed)
                val candidateKeys = listOf("notifications", "data", "items", "results")
                var foundArray: JSONArray? = null

                for (key in candidateKeys) {
                    if (jsonObject.has(key) && jsonObject.optJSONArray(key) != null) {
                        foundArray = jsonObject.optJSONArray(key)
                        break
                    }
                }

                if (foundArray != null) {
                    for (i in 0 until foundArray.length()) {
                        val obj = foundArray.optJSONObject(i)
                        if (obj != null) {
                            notifications.add(SakaiNotification.fromJsonObject(obj))
                        }
                    }
                } else {
                    // Single notification object wrapped
                    notifications.add(SakaiNotification.fromJsonObject(jsonObject))
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return notifications
    }

    /**
     * Resolves a Sakai /direct/ JSON detail endpoint from a notification's `ref` field.
     * Example `ref`: `/announcement/msg/{siteId}/main/{msgId}` ->
     * `https://online.deu.edu.tr/direct/announcement/{msgId}.json`
     * or `/announcement/{id}` -> `https://online.deu.edu.tr/direct/announcement/{id}.json`.
     */
    fun resolveDetailUrl(notification: SakaiNotification, baseUrl: String = "https://online.deu.edu.tr"): String? {
        val ref = notification.ref?.trim().orEmpty()
        if (ref.isBlank()) return null

        val cleanRef = if (ref.startsWith("/")) ref else "/$ref"
        if (cleanRef.startsWith("/announcement/msg/")) {
            val msgId = cleanRef.substringAfterLast("/")
            if (msgId.isNotBlank()) {
                return "$baseUrl/direct/announcement/$msgId.json"
            }
        }
        return if (cleanRef.endsWith(".json")) {
            "$baseUrl/direct$cleanRef"
        } else {
            "$baseUrl/direct$cleanRef.json"
        }
    }

    /**
     * Enriches a SakaiNotification with full body, author, and attachments parsed from
     * a Sakai `/direct/` JSON detail payload.
     */
    fun enrichFromDetailJson(base: SakaiNotification, rawDetailJson: String): SakaiNotification {
        val trimmed = rawDetailJson.trim()
        if (!trimmed.startsWith("{")) return base

        return try {
            val json = JSONObject(trimmed)
            val bodyCandidate = listOf("body", "message", "announcementBody", "instructions", "description", "content")
                .firstNotNullOfOrNull { key -> json.optString(key).takeIf { it.isNotBlank() } }
            val cleanBody = bodyCandidate?.let { SakaiNotification.stripHtml(it) }?.takeIf { it.isNotBlank() }

            val fromDisplay = listOf("createdByDisplayName", "authorDisplayName", "fromDisplayName", "author")
                .firstNotNullOfOrNull { key -> json.optString(key).takeIf { it.isNotBlank() } }

            val attachments = SakaiNotification.parseAttachmentsArray(json.optJSONArray("attachments"))

            base.copy(
                body = cleanBody ?: base.body,
                fromDisplayName = fromDisplay ?: base.fromDisplayName,
                attachments = if (attachments.isNotEmpty()) attachments else base.attachments
            )
        } catch (_: Exception) {
            base
        }
    }
}

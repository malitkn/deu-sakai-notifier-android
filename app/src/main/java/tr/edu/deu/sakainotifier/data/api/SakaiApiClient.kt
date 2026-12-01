package tr.edu.deu.sakainotifier.data.api

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import tr.edu.deu.sakainotifier.data.model.SakaiAttachment
import tr.edu.deu.sakainotifier.data.model.SakaiNotification
import tr.edu.deu.sakainotifier.data.parser.SakaiParser
import java.io.IOException

class SakaiAuthException(message: String) : Exception(message)

class SakaiApiClient(
    private val authClient: SakaiAuthClient = SakaiAuthClient(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    companion object {
        const val NOTIFICATIONS_URL = "https://online.deu.edu.tr/api/users/me/notifications"
        const val PORTAL_URL = "https://online.deu.edu.tr/portal"
    }

    private var currentSession: SakaiSession? = null
    private var sessionUsername: String? = null

    fun invalidateSession() {
        currentSession = null
        sessionUsername = null
    }

    suspend fun fetchNotifications(
        username: String,
        password: String,
        cachedSession: SakaiSession? = null,
        onSessionUpdated: ((SakaiSession) -> Unit)? = null
    ): Result<List<SakaiNotification>> = withContext(Dispatchers.IO) {
        val normalizedUser = SakaiUsernameUtils.normalize(username)
        if (sessionUsername != normalizedUser) {
            currentSession = cachedSession
            sessionUsername = normalizedUser
        } else if (currentSession == null && cachedSession != null) {
            currentSession = cachedSession
        }

        // Ensure valid session exists
        if (currentSession == null) {
            when (val authRes = authClient.authenticate(normalizedUser, password)) {
                is AuthResult.Success -> {
                    currentSession = authRes.session
                    onSessionUpdated?.invoke(authRes.session)
                }
                is AuthResult.InvalidCredentials -> return@withContext Result.failure(SakaiAuthException(authRes.message))
                is AuthResult.Error -> return@withContext Result.failure(Exception(authRes.message, authRes.cause))
            }
        }

        val session = currentSession ?: return@withContext Result.failure(Exception("Oturum başlatılamadı."))

        try {
            val request = Request.Builder()
                .url(NOTIFICATIONS_URL)
                .get()
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", PORTAL_URL)
                .header("Cookie", session.toCookieHeader())
                .header("User-Agent", SakaiAuthClient.USER_AGENT)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val contentType = response.header("Content-Type").orEmpty()
                val rawBody = response.body?.string().orEmpty()

                // Check if session has expired or redirected to login
                val isExpired = response.code == 401 ||
                        response.code == 403 ||
                        response.code in 300..399 ||
                        response.request.url.encodedPath.contains("xlogin") ||
                        (contentType.contains("text/html") && (rawBody.contains("xlogin") || rawBody.contains("Giriş")))

                if (isExpired) {
                    // Re-authenticate once and retry
                    currentSession = null
                    when (val reAuth = authClient.authenticate(normalizedUser, password)) {
                        is AuthResult.Success -> {
                            currentSession = reAuth.session
                            onSessionUpdated?.invoke(reAuth.session)
                            val retryRequest = request.newBuilder()
                                .header("Cookie", reAuth.session.toCookieHeader())
                                .build()

                            httpClient.newCall(retryRequest).execute().use { retryResp ->
                                val retryRawBody = retryResp.body?.string().orEmpty()
                                if (retryResp.code == 401 || retryResp.code == 403) {
                                    currentSession = null
                                    return@withContext Result.failure(SakaiAuthException("Sakai oturumu yenilenemedi (HTTP ${retryResp.code})."))
                                }
                                if (!retryResp.isSuccessful) {
                                    return@withContext Result.failure(Exception("Bildirimler alınamadı (HTTP ${retryResp.code}). Detay: ${retryRawBody.take(120)}"))
                                }
                                return@withContext Result.success(SakaiParser.parseNotifications(retryRawBody))
                            }
                        }
                        is AuthResult.InvalidCredentials -> return@withContext Result.failure(SakaiAuthException(reAuth.message))
                        is AuthResult.Error -> return@withContext Result.failure(Exception(reAuth.message, reAuth.cause))
                    }
                }

                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Bildirimler alınamadı (HTTP ${response.code}). Detay: ${rawBody.take(120)}"))
                }

                return@withContext Result.success(SakaiParser.parseNotifications(rawBody))
            }
        } catch (e: IOException) {
            return@withContext Result.failure(Exception("Ağ bağlantı hatası: ${e.localizedMessage ?: e.message}", e))
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }
    }

    /**
     * Fetches enriched announcement/assignment details (full body & attachments)
     * from Sakai `/direct/` using the notification's `ref` field.
     */
    suspend fun fetchNotificationDetail(
        username: String,
        password: String,
        notification: SakaiNotification,
        cachedSession: SakaiSession? = null,
        onSessionUpdated: ((SakaiSession) -> Unit)? = null
    ): Result<SakaiNotification> = withContext(Dispatchers.IO) {
        val detailUrl = SakaiParser.resolveDetailUrl(notification)
            ?: return@withContext Result.success(notification)

        val normalizedUser = SakaiUsernameUtils.normalize(username)
        if (sessionUsername != normalizedUser) {
            currentSession = cachedSession
            sessionUsername = normalizedUser
        } else if (currentSession == null && cachedSession != null) {
            currentSession = cachedSession
        }

        if (currentSession == null) {
            when (val authRes = authClient.authenticate(normalizedUser, password)) {
                is AuthResult.Success -> {
                    currentSession = authRes.session
                    onSessionUpdated?.invoke(authRes.session)
                }
                is AuthResult.InvalidCredentials -> return@withContext Result.failure(SakaiAuthException(authRes.message))
                is AuthResult.Error -> return@withContext Result.failure(Exception(authRes.message, authRes.cause))
            }
        }

        val session = currentSession ?: return@withContext Result.success(notification)

        try {
            val request = Request.Builder()
                .url(detailUrl)
                .get()
                .header("Accept", "application/json, */*")
                .header("Referer", PORTAL_URL)
                .header("Cookie", session.toCookieHeader())
                .header("User-Agent", SakaiAuthClient.USER_AGENT)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (response.code == 401 || response.code == 403 || response.request.url.encodedPath.contains("xlogin")) {
                    currentSession = null
                    when (val reAuth = authClient.authenticate(normalizedUser, password)) {
                        is AuthResult.Success -> {
                            currentSession = reAuth.session
                            onSessionUpdated?.invoke(reAuth.session)
                            val retryReq = request.newBuilder()
                                .header("Cookie", reAuth.session.toCookieHeader())
                                .build()
                            httpClient.newCall(retryReq).execute().use { retryResp ->
                                if (!retryResp.isSuccessful) return@withContext Result.success(notification)
                                val retryBody = retryResp.body?.string().orEmpty()
                                return@withContext Result.success(SakaiParser.enrichFromDetailJson(notification, retryBody))
                            }
                        }
                        is AuthResult.InvalidCredentials -> return@withContext Result.failure(SakaiAuthException(reAuth.message))
                        is AuthResult.Error -> return@withContext Result.success(notification)
                    }
                }
                if (!response.isSuccessful) {
                    return@withContext Result.success(notification)
                }
                Result.success(SakaiParser.enrichFromDetailJson(notification, rawBody))
            }
        } catch (_: Exception) {
            Result.success(notification)
        }
    }

    /**
     * Enqueues a system DownloadManager request for a Sakai attachment with authenticated session cookies.
     */
    fun downloadAttachment(
        context: Context,
        attachment: SakaiAttachment,
        session: SakaiSession?
    ): Result<Long> {
        return try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: return Result.failure(IllegalStateException("DownloadManager kullanılamıyor"))

            val resolvedUrl = if (attachment.url.startsWith("http")) {
                attachment.url
            } else {
                val path = if (attachment.url.startsWith("/")) attachment.url else "/${attachment.url}"
                "${SakaiAuthClient.BASE_URL}$path"
            }

            val safeName = attachment.name
                .replace(Regex("[^a-zA-Z0-9._\\-ğüşöçıİĞÜŞÖÇ ]"), "_")
                .ifBlank { "sakai_ek" }

            val request = DownloadManager.Request(Uri.parse(resolvedUrl)).apply {
                setTitle(safeName)
                setDescription("DEU Sakai duyuru eki indiriliyor")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
                } else {
                    setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, safeName)
                }
                if (session != null) {
                    addRequestHeader("Cookie", session.toCookieHeader())
                }
                addRequestHeader("User-Agent", SakaiAuthClient.USER_AGENT)
            }

            Result.success(dm.enqueue(request))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

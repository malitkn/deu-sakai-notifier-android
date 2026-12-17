package tr.edu.deu.sakainotifier.data.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class SakaiSession(
    val sakai2SessionId: String,
    val sakaiAffinity: String? = null
) {
    fun toCookieHeader(): String {
        val parts = mutableListOf<String>()
        if (!sakaiAffinity.isNullOrBlank()) {
            parts.add("SAKAI_AFFINITY=$sakaiAffinity")
        }
        parts.add("SAKAI2SESSIONID=$sakai2SessionId")
        return parts.joinToString("; ")
    }
}

sealed class AuthResult {
    data class Success(val session: SakaiSession) : AuthResult()
    data class InvalidCredentials(val message: String = "Kullanıcı adı yada şifreniz hatalı.") : AuthResult()
    data class Error(val message: String, val cause: Throwable? = null) : AuthResult()
}

object SakaiUsernameUtils {
    /**
     * Extracts the short username (e.g. "2024123456") from either student number or full email.
     */
    fun shortUsername(input: String): String {
        return input.substringBefore("@").trim()
    }

    /**
     * Automatically appends @ogr.deu.edu.tr if the student enters only their student ID number.
     * Preserves existing domain if user explicitly typed @ogr.deu.edu.tr or @deu.edu.tr.
     */
    fun normalize(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return ""
        return if (!trimmed.contains("@")) {
            "$trimmed@ogr.deu.edu.tr"
        } else {
            trimmed
        }
    }
}

class SakaiAuthClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false) // Must not follow 302 redirect so authenticated session cookie is not discarded for guest session
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val loginUrl: String = LOGIN_URL,
    private val baseUrl: String = BASE_URL
) {
    companion object {
        const val LOGIN_URL = "https://online.deu.edu.tr/portal/xlogin"
        const val BASE_URL = "https://online.deu.edu.tr"
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36"

        fun extractCookies(cookieHeaders: List<String>): Map<String, String> {
            val map = mutableMapOf<String, String>()
            for (header in cookieHeaders) {
                val part = header.substringBefore(";").trim()
                val eqIdx = part.indexOf('=')
                if (eqIdx > 0) {
                    val name = part.substring(0, eqIdx).trim()
                    val value = part.substring(eqIdx + 1).trim()
                    if (name.isNotBlank()) {
                        map[name] = value
                    }
                }
            }
            return map
        }

        fun extractLoginCsrfToken(html: String): String? {
            val patterns = listOf(
                Pattern.compile(
                    "name\\s*=\\s*[\"']sakai_login_csrf[\"'][^>]*value\\s*=\\s*[\"']([^\"']+)[\"']",
                    Pattern.CASE_INSENSITIVE
                ),
                Pattern.compile(
                    "value\\s*=\\s*[\"']([^\"']+)[\"'][^>]*name\\s*=\\s*[\"']sakai_login_csrf[\"']",
                    Pattern.CASE_INSENSITIVE
                )
            )
            for (pattern in patterns) {
                val matcher = pattern.matcher(html)
                if (matcher.find()) {
                    val token = matcher.group(1)?.trim()
                    if (!token.isNullOrBlank()) return token
                }
            }
            return null
        }

        fun isExplicitInvalidCredentialsBody(bodyText: String): Boolean {
            return bodyText.contains("Kullanıcı adı yada şifreniz hatalı", ignoreCase = true) ||
                bodyText.contains("Kullanıcı adı ya da şifreniz hatalı", ignoreCase = true) ||
                bodyText.contains("Invalid login", ignoreCase = true)
        }
    }

    suspend fun authenticate(username: String, password: String): AuthResult = withContext(Dispatchers.IO) {
        val normalizedUser = SakaiUsernameUtils.normalize(username)

        try {
            for (attempt in 1..2) {
                val accumulatedCookies = mutableMapOf<String, String>()

                // Step 1: GET /portal/xlogin to obtain SAKAI_AFFINITY, pre-login SAKAI2SESSIONID, and sakai_login_csrf
                val getRequest = Request.Builder()
                    .url(loginUrl)
                    .get()
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("User-Agent", USER_AGENT)
                    .build()

                val csrfToken: String? = client.newCall(getRequest).execute().use { getResp ->
                    if (!getResp.isSuccessful) {
                        return@withContext AuthResult.Error("Sakai giriş sayfası alınamadı (HTTP ${getResp.code}).")
                    }
                    accumulatedCookies.putAll(extractCookies(getResp.headers("Set-Cookie")))
                    val getBody = getResp.body?.string().orEmpty()
                    extractLoginCsrfToken(getBody)
                }

                // Step 2: POST /portal/xlogin with CSRF token and accumulated pre-login cookies
                val formBuilder = FormBody.Builder()
                if (!csrfToken.isNullOrBlank()) {
                    formBuilder.add("sakai_login_csrf", csrfToken)
                }
                val formBody = formBuilder
                    .add("eid", normalizedUser)
                    .add("pw", password)
                    .add("submit", "Giriş")
                    .build()

                val postReqBuilder = Request.Builder()
                    .url(loginUrl)
                    .post(formBody)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Referer", loginUrl)
                    .header("Origin", baseUrl)
                    .header("User-Agent", USER_AGENT)

                if (accumulatedCookies.isNotEmpty()) {
                    val cookieHeader = accumulatedCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    postReqBuilder.header("Cookie", cookieHeader)
                }

                var shouldRetry = false
                client.newCall(postReqBuilder.build()).execute().use { response ->
                    val bodyText = response.body?.string().orEmpty()
                    val location = response.header("Location").orEmpty()

                    // Merge cookies oldest-first so rotated SAKAI2SESSIONID overrides pre-login ID
                    // while retaining SAKAI_AFFINITY from GET if POST does not re-emit it.
                    val allResponses = listOfNotNull(response.priorResponse, response)
                    for (resp in allResponses) {
                        accumulatedCookies.putAll(extractCookies(resp.headers("Set-Cookie")))
                    }

                    if (isExplicitInvalidCredentialsBody(bodyText)) {
                        return@withContext AuthResult.InvalidCredentials()
                    }

                    if (response.code !in 200..399) {
                        return@withContext AuthResult.Error("Sakai sunucu hatası (HTTP ${response.code}).")
                    }

                    if (response.code == 200 && (
                            bodyText.contains("xlogin", ignoreCase = true) ||
                            bodyText.contains("sakai_login_csrf", ignoreCase = true) ||
                            bodyText.contains("Şifrenizi mi unuttunuz", ignoreCase = true)
                        )
                    ) {
                        if (attempt == 1) {
                            shouldRetry = true
                            return@use
                        }
                        return@withContext AuthResult.Error(
                            "Sakai oturum doğrulaması tamamlanamadı (CSRF/oturum uyuşmazlığı)."
                        )
                    }

                    if (response.code in 300..399 && location.contains("xlogin", ignoreCase = true)) {
                        if (attempt == 1) {
                            shouldRetry = true
                            return@use
                        }
                        return@withContext AuthResult.Error("Sakai giriş yönlendirmesi başarısız oldu.")
                    }

                    val sakai2Session = accumulatedCookies["SAKAI2SESSIONID"]
                    val sakaiAffinity = accumulatedCookies["SAKAI_AFFINITY"]

                    if (sakai2Session.isNullOrBlank()) {
                        return@withContext AuthResult.Error(
                            "Giriş başarılı olmadı (SAKAI2SESSIONID çerezi alınamadı, durum: ${response.code})."
                        )
                    }

                    return@withContext AuthResult.Success(
                        SakaiSession(
                            sakai2SessionId = sakai2Session,
                            sakaiAffinity = sakaiAffinity
                        )
                    )
                }
                if (shouldRetry) continue
            }
            return@withContext AuthResult.Error("Sakai oturum doğrulaması tamamlanamadı.")
        } catch (e: IOException) {
            return@withContext AuthResult.Error("Ağ bağlantı hatası: ${e.localizedMessage ?: e.message}", e)
        } catch (e: Exception) {
            return@withContext AuthResult.Error("Beklenmeyen bir hata oluştu: ${e.localizedMessage ?: e.message}", e)
        }
    }
}

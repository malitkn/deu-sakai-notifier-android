package tr.edu.deu.sakainotifier.data.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import tr.edu.deu.sakainotifier.data.model.CourseGrade
import tr.edu.deu.sakainotifier.data.model.SakaiAccount
import tr.edu.deu.sakainotifier.data.parser.DebisParser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Handles automatic HTTP authentication via DEÜ Keycloak OIDC SSO and AJAX grade retrieval
 * for DEÜ OBS (`https://obs.deu.edu.tr`).
 */
class DebisClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val client: OkHttpClient = buildDefaultObsHttpClient()
) {

    companion object {
        const val DEFAULT_BASE_URL = "https://obs.deu.edu.tr"
        private const val SSO_LOGIN_PATH = "/sso_login.php"
        private const val GRADE_PAGE_PATH = "/modules/ogrenci/notgoruntuleme/index.php"
        private const val GRADE_AJAX_PATH = "/modules/ogrenci/notgoruntuleme/index.ajax.php"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val KC_FORM_ACTION_PRIMARY_REGEX = Pattern.compile(
            """<form[^>]*id\s*=\s*["']kc-form-login["'][^>]*action\s*=\s*["']([^"']+)["']""",
            Pattern.CASE_INSENSITIVE
        )
        private val KC_FORM_ACTION_FALLBACK_REGEX = Pattern.compile(
            """<form[^>]*action\s*=\s*["']([^"']*login-actions/authenticate[^"']*)["']""",
            Pattern.CASE_INSENSITIVE
        )

        fun isExplicitInvalidCredentialsBody(bodyText: String): Boolean {
            return bodyText.contains("Geçersiz kullanıcı adı veya şifre", ignoreCase = true) ||
                bodyText.contains("Invalid username or password", ignoreCase = true) ||
                bodyText.contains("Kullanıcı bilgileri hatalıdır", ignoreCase = true) ||
                bodyText.contains("Kullanıcı adı veya şifre hatalı", ignoreCase = true) ||
                bodyText.contains("Kullanıcı adı yada şifre hatalı", ignoreCase = true) ||
                bodyText.contains("şifreniz hatalı", ignoreCase = true) ||
                bodyText.contains("şifre hatalı", ignoreCase = true) ||
                bodyText.contains("parola hatalı", ignoreCase = true)
        }

        fun extractKeycloakFormAction(html: String): String? {
            for (pattern in listOf(KC_FORM_ACTION_PRIMARY_REGEX, KC_FORM_ACTION_FALLBACK_REGEX)) {
                val matcher = pattern.matcher(html)
                if (matcher.find()) {
                    val raw = matcher.group(1)?.replace("&amp;", "&")?.trim()
                    if (!raw.isNullOrBlank()) return raw
                }
            }
            return null
        }

        fun extractCookiesMap(cookieHeaders: List<String>, into: MutableMap<String, String>) {
            for (header in cookieHeaders) {
                val part = header.substringBefore(";").trim()
                val eqIdx = part.indexOf('=')
                if (eqIdx <= 0) continue
                val name = part.substring(0, eqIdx).trim()
                val value = part.substring(eqIdx + 1).trim()
                if (name.isBlank()) continue
                if (header.contains("Max-Age=0", ignoreCase = true) || value.isEmpty()) {
                    into.remove(name)
                } else {
                    into[name] = value
                }
            }
        }

        private const val GLOBALSIGN_GCC_R46_OV_TLS_CA_2025_PEM = """-----BEGIN CERTIFICATE-----
MIIFfDCCA2SgAwIBAgIRAIRDWJCDb2c5QYLLnJpdyZ8wDQYJKoZIhvcNAQELBQAw
RjELMAkGA1UEBhMCQkUxGTAXBgNVBAoTEEdsb2JhbFNpZ24gbnYtc2ExHDAaBgNV
BAMTE0dsb2JhbFNpZ24gUm9vdCBSNDYwHhcNMjUwOTE3MDI1NTU2WhcNMjkwNjIz
MDAwMDAwWjBUMQswCQYDVQQGEwJCRTEZMBcGA1UEChMQR2xvYmFsU2lnbiBudi1z
YTEqMCgGA1UEAxMhR2xvYmFsU2lnbiBHQ0MgUjQ2IE9WIFRMUyBDQSAyMDI1MIIB
IjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA1JyrGiv+210Lw4LTp9qxx9WC
o6w8HnxcTKr5XwR6WwtKidGXriLqGXtBINGTi4HUZ1Vl3FUIvscLwNcq2DRLwjWs
cYFNClVnuSw4CtwAcfa7Iltz+0FmFeh/KOWv5BfgCxAo9FaeXRG725b2eedo/7fb
0zBc6M/XcfQREVteZ6GovnLE96+T8RzRImvX38Y8vZoulp/XWv3p09C1pgp/53+1
itDl7xbrM4sglGNkeJ5LBN2dOR1sqWCMZ/V4a4cPQwopBtZis1vVh7/k4S6Ysgk0
CTi5vei0RSEIhxoFk48BHSXzTA4FJxqjfauYCZ4M5tmZ/R5VgXOZ4Ck/PifnXQID
AQABo4IBVTCCAVEwDgYDVR0PAQH/BAQDAgGGMBMGA1UdJQQMMAoGCCsGAQUFBwMB
MBIGA1UdEwEB/wQIMAYBAf8CAQAwHQYDVR0OBBYEFGl0Pq/DWwGVSe4UQVqT+rEw
mNqiMB8GA1UdIwQYMBaAFANcq3OBh6jMsKbVlOI2lkn/BZksMHsGCCsGAQUFBwEB
BG8wbTAuBggrBgEFBQcwAYYiaHR0cDovL29jc3AuZ2xvYmFsc2lnbi5jb20vcm9v
dHI0NjA7BggrBgEFBQcwAoYvaHR0cDovL3NlY3VyZS5nbG9iYWxzaWduLmNvbS9j
YWNlcnQvcm9vdHI0Ni5jcnQwNgYDVR0fBC8wLTAroCmgJ4YlaHR0cDovL2NybC5n
bG9iYWxzaWduLmNvbS9yb290cjQ2LmNybDAhBgNVHSAEGjAYMAgGBmeBDAECAjAM
BgorBgEEAaAyCgECMA0GCSqGSIb3DQEBCwUAA4ICAQBEUTiKxe5jEintARUvLBm9
qWZtGiOSV9E+3bntbFFBDBAroqwB6Cj53Zp/W08HwgxaPXdkVaRNYHB/eAatEtSm
1ldtoorfPc+mVlzbwCwfbpIs2uqW5rF78ne37qy2o+iVnJptq9AzPnlC03+zhhB9
JwmjUXVtPuqQZ96tFl0fAT77xGSLzCO8yfEDrxCqdWz2wneShSbCCsC15JB07OgO
StE+MsVBkwe5+PNzAlAr8NZ6f8mzeY/FzaBzlhYw5+c1yyzXJqp+gjRXWrLpD3Ho
hGOvIXIvCBnyVrYI/HPe6DR5w7oteui9Rt0xfUUudaTkt0iz7fc23eGboZ+bpvgT
gbd/kYK6JOrxawMyfBYxrR5zDHIJX0Mws99DNgACKBUfFadKAfwFw0+0airY5WAI
Xs8yhCb5XGwyzVpcB30BrQbWtqdI0PoE9usNvNbH3YFGfuS8oRmAJEgUUQnwOoGK
jMWtHacw0n8QESdRM274LJvLd9nwawYU4svJpf06FtKPqGH3nXefL741NO9KzDAG
PM11YScyJVfYdBDXFM86HU1fBGTKlkLcG/qMJxOqppY4wydRI3koSH6A78nO2QaJ
yqjTOQyCNHaSlmGjdiOvhJ8y1PiazHnuvWBx6z+7JJF2ukqqfjlSARwyfkfnRUIY
la7ZYEqcc56eoPAiElhvrg==
-----END CERTIFICATE-----"""

        private const val GLOBALSIGN_ROOT_R46_PEM = """-----BEGIN CERTIFICATE-----
MIIFRDCCBCygAwIBAgIQdai62Hj4rzBfct0cEUDfOjANBgkqhkiG9w0BAQwFADBM
MSAwHgYDVQQLExdHbG9iYWxTaWduIFJvb3QgQ0EgLSBSMzETMBEGA1UEChMKR2xv
YmFsU2lnbjETMBEGA1UEAxMKR2xvYmFsU2lnbjAeFw0xOTExMjAwMDAwMDBaFw0y
OTAzMTgwMDAwMDBaMEYxCzAJBgNVBAYTAkJFMRkwFwYDVQQKExBHbG9iYWxTaWdu
IG52LXNhMRwwGgYDVQQDExNHbG9iYWxTaWduIFJvb3QgUjQ2MIICIjANBgkqhkiG
9w0BAQEFAAOCAg8AMIICCgKCAgEArKx0MuizZeW67UMmHaaJDUW6KYiypB1j3dPB
LAlXiTmhVelnNHcMbuRVHVIl0hNrXuEdqbd9iTJfDZ6fLHpjYEAfprC2eI+ZVJYI
WK7kBrxiBQIWv6+oIwO2lA+8bmzCy9Wmuwzp9sEC+yHeZt0Xq3RC7/B0LyX06mtV
W5Dbnd9ehwpA+60Za/v3ymCI3trBj9au1X/UPIPu1xZMg0UzayfQhtAcLWvzq33x
han1KNKt7/OESxyH/BOjOnKiWhEr1idxJ+2BLW1mgZKHtBtYesw/CvpGT014XPgr
SOMEhMtd9rRqs2X8Qp5RJiMgyz0U+YHtZRYATxpkl2YIz4x74yvAnfkU8hvxVmoW
vyyFhc14OJrrQmoCNBiDF06UVvi2grXzlt09875/IHc+exkjayzUcnNDV33g+Ndp
Txc2BPnAkGA3Rd7mDNh0ja6com10XUK+BvXZZG4CEKyJsEw7B01AfiTFipiCeY6k
p4IgjSP6J3HJ38ZBdKBN9pEW3EaMXyljMVlxDNhvwrYyffvmXVOmfhX8u3V8Xez4
9hcc7MdrGcvze/ArB6XZbHlUdmydHKZuDul5DKgjaqPfGzAxn7FUe/5qy2aq3GXQ
op5Kmgcha4GP28RZ+t4iwASc46pbNpPoPb16oZ0LdrELx539z5ioBsL4KqOhg6C3
JXKlAuMCAwEAAaOCASYwggEiMA4GA1UdDwEB/wQEAwIBhjAPBgNVHRMBAf8EBTAD
AQH/MB0GA1UdDgQWBBQDXKtzgYeozLCm1ZTiNpZJ/wWZLDAfBgNVHSMEGDAWgBSP
8Et/qC5FJK5NUPpjmove4t0bvDA+BggrBgEFBQcBAQQyMDAwLgYIKwYBBQUHMAGG
Imh0dHA6Ly9vY3NwMi5nbG9iYWxzaWduLmNvbS9yb290cjMwNgYDVR0fBC8wLTAr
oCmgJ4YlaHR0cDovL2NybC5nbG9iYWxzaWduLmNvbS9yb290LXIzLmNybDBHBgNV
HSAEQDA+MDwGBFUdIAAwNDAyBggrBgEFBQcCARYmaHR0cHM6Ly93d3cuZ2xvYmFs
c2lnbi5jb20vcmVwb3NpdG9yeS8wDQYJKoZIhvcNAQEMBQADggEBAGBD9cJLVP2v
gPSlomstHU38guKTe4ELEFOnM9OnuzK2HlzmgVSPdf4Go7r8FZt4+d8lVs7JPt2z
THYK/cA1f/DYT56clWZO972GbvjOwmHop4LqAe902mRBxEo966EFsaBqwk8zzexW
nPZ29CXHc3doU0wXhIPzch5d18Mp4y1RRjybOODc89QJSBataMU9rIHNTF6rePxw
gL4/k/zrGiCRCRJ+iblTL/WIhm0ENfNJMTxlbMHxPYH4aiHarVBXpXPkiZ/85knD
XNcnTUTZKEtY6xJExiC+5IHDjdnWz/V2d8MkQx+o7TPbwgF/SVcYcp0GPJG6RkLD
rkNz7Wn9gck=
-----END CERTIFICATE-----"""

        fun buildDefaultObsHttpClient(): OkHttpClient {
            val builder = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)

            try {
                val defaultTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                    init(null as KeyStore?)
                }
                val defaultTm = defaultTmf.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()

                val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                    load(null, null)
                }
                defaultTm?.acceptedIssuers?.forEachIndexed { index, cert ->
                    keyStore.setCertificateEntry("system_$index", cert)
                }

                val certFactory = CertificateFactory.getInstance("X.509")
                listOf(
                    "globalsign_gcc_r46_ov_tls_ca_2025" to GLOBALSIGN_GCC_R46_OV_TLS_CA_2025_PEM,
                    "globalsign_root_r46" to GLOBALSIGN_ROOT_R46_PEM
                ).forEach { (alias, pem) ->
                    ByteArrayInputStream(pem.toByteArray(Charsets.UTF_8)).use { stream ->
                        keyStore.setCertificateEntry(alias, certFactory.generateCertificate(stream))
                    }
                }

                val customTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                    init(keyStore)
                }
                val trustManager = customTmf.trustManagers.filterIsInstance<X509TrustManager>().first()
                val sslContext = SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf(trustManager), null)
                }
                builder.sslSocketFactory(sslContext.socketFactory, trustManager)
            } catch (_: Exception) {
            }

            return builder.build()
        }
    }

    private fun decodeResponseBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("ISO-8859-9"))
        }
    }

    private fun extractLatestSessionCookie(response: Response): String? {
        val responsesOldestFirst = mutableListOf<Response>()
        var current: Response? = response
        while (current != null) {
            responsesOldestFirst.add(current)
            current = current.priorResponse
        }
        return responsesOldestFirst
            .asReversed()
            .flatMap { it.headers("Set-Cookie") }
            .lastOrNull { it.startsWith("PHPSESSID=", ignoreCase = true) }
            ?.substringBefore(";")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun resolveUrl(base: String, location: String): String {
        return when {
            location.startsWith("http://", ignoreCase = true) ||
                location.startsWith("https://", ignoreCase = true) -> location
            location.startsWith("/") -> "${base.trimEnd('/')}$location"
            else -> "${base.trimEnd('/')}/$location"
        }
    }

    private fun extractOrigin(urlString: String): String {
        val parsed = urlString.toHttpUrlOrNull() ?: return urlString
        val defaultPort = if (parsed.isHttps) 443 else 80
        val portSuffix = if (parsed.port != defaultPort) ":${parsed.port}" else ""
        return "${parsed.scheme}://${parsed.host}$portSuffix"
    }

    /**
     * Authenticates against DEÜ OBS via official 4-step Keycloak OIDC SSO flow:
     * 1. `GET /sso_login.php` -> captures `PHPSESSID` and Keycloak `Location`
     * 2. `GET sso.deu.edu.tr:8443/.../auth` -> captures Keycloak cookies and `kc-form-login` action URL
     * 3. `POST .../login-actions/authenticate` -> submits email & password, gets `302 -> sso_callback.php?code=...`
     * 4. `GET /sso_callback.php?...` with `PHPSESSID` -> finalizes authenticated OBS session
     */
    suspend fun login(usernameOrEmail: String, password: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanUser = usernameOrEmail.substringBefore("@").trim()
            val domainPart = usernameOrEmail.substringAfter("@", "").trim()
            val mailDomain = if (domainPart.equals("deu.edu.tr", ignoreCase = true)) {
                "@deu.edu.tr"
            } else {
                "@ogr.deu.edu.tr"
            }

            if (cleanUser.isEmpty() || cleanUser.all { it.isDigit() }) {
                return@withContext Result.failure(
                    IllegalArgumentException(
                        "OBS girişi için öğrenci numarası yerine öğrenci e-posta adresi (ad.soyad@ogr.deu.edu.tr) gereklidir."
                    )
                )
            }

            val ssoUsername = "$cleanUser$mailDomain"

            // Step 1: GET /sso_login.php to obtain OBS PHPSESSID and OIDC auth redirect URL
            val ssoInitReq = Request.Builder()
                .url("$baseUrl$SSO_LOGIN_PATH")
                .get()
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("User-Agent", USER_AGENT)
                .build()

            val obsCookie: String
            val ssoAuthUrl: String

            client.newCall(ssoInitReq).execute().use { initResp ->
                val rawCookie = extractLatestSessionCookie(initResp)
                val rawLocation = initResp.header("Location").orEmpty()
                if (!initResp.isRedirect || rawLocation.isBlank()) {
                    return@withContext Result.failure(
                        IOException("OBS SSO yönlendirmesi alınamadı (HTTP ${initResp.code}).")
                    )
                }
                if (rawCookie.isNullOrBlank()) {
                    return@withContext Result.failure(
                        IOException("OBS oturum çerezi (PHPSESSID) alınamadı.")
                    )
                }
                obsCookie = rawCookie
                ssoAuthUrl = resolveUrl(baseUrl, rawLocation)
            }

            val ssoOrigin = extractOrigin(ssoAuthUrl)

            // Step 2: GET Keycloak auth page to obtain SSO cookies and authenticate form action URL
            val ssoAuthReq = Request.Builder()
                .url(ssoAuthUrl)
                .get()
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Referer", "$baseUrl/")
                .header("User-Agent", USER_AGENT)
                .build()

            val ssoCookies = mutableMapOf<String, String>()
            val formActionUrl: String

            client.newCall(ssoAuthReq).execute().use { authResp ->
                if (!authResp.isSuccessful) {
                    return@withContext Result.failure(
                        IOException("DEÜ SSO giriş sayfası alınamadı (HTTP ${authResp.code}).")
                    )
                }
                extractCookiesMap(authResp.headers("Set-Cookie"), ssoCookies)
                val authHtml = decodeResponseBytes(authResp.body?.bytes() ?: ByteArray(0))
                val actionRaw = extractKeycloakFormAction(authHtml)
                    ?: return@withContext Result.failure(
                        IOException("DEÜ SSO giriş formu ayrıştırılamadı.")
                    )
                formActionUrl = resolveUrl(ssoOrigin, actionRaw)
            }

            // Step 3: POST credentials to Keycloak authenticate endpoint
            val formBody = FormBody.Builder()
                .add("username", ssoUsername)
                .add("password", password)
                .add("credentialId", "")
                .build()

            val postReqBuilder = Request.Builder()
                .url(formActionUrl)
                .post(formBody)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Referer", ssoAuthUrl)
                .header("Origin", ssoOrigin)
                .header("User-Agent", USER_AGENT)

            if (ssoCookies.isNotEmpty()) {
                val cookieHeader = ssoCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                postReqBuilder.header("Cookie", cookieHeader)
            }

            val callbackUrl: String

            client.newCall(postReqBuilder.build()).execute().use { postResp ->
                val callbackLocation = postResp.header("Location").orEmpty()
                if (!postResp.isSuccessful && !postResp.isRedirect) {
                    return@withContext Result.failure(
                        IOException("DEÜ SSO sunucusu geçici hata verdi (HTTP ${postResp.code}).")
                    )
                }
                if (!postResp.isRedirect || callbackLocation.isBlank()) {
                    val postBody = decodeResponseBytes(postResp.body?.bytes() ?: ByteArray(0))
                    if (isExplicitInvalidCredentialsBody(postBody)) {
                        return@withContext Result.failure(
                            IllegalArgumentException("DEÜ SSO girişi başarısız: E-posta adresi veya şifre hatalı.")
                        )
                    }
                    return@withContext Result.failure(
                        IOException("DEÜ SSO oturumu geçici olarak açılamadı (HTTP ${postResp.code}).")
                    )
                }

                val resolvedCallback = resolveUrl(baseUrl, callbackLocation)
                if (!resolvedCallback.contains("sso_callback.php", ignoreCase = true) &&
                    !resolvedCallback.contains("code=", ignoreCase = true)
                ) {
                    return@withContext Result.failure(
                        IOException("DEÜ SSO dönüş bağlantısı alınamadı.")
                    )
                }
                callbackUrl = resolvedCallback
            }

            // Step 4: GET /sso_callback.php with OBS PHPSESSID to finalize authenticated OBS session
            val callbackReq = Request.Builder()
                .url(callbackUrl)
                .get()
                .header("Cookie", obsCookie)
                .header("Referer", "$ssoOrigin/")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("User-Agent", USER_AGENT)
                .build()

            client.newCall(callbackReq).execute().use { cbResp ->
                if (!cbResp.isSuccessful && !cbResp.isRedirect) {
                    return@withContext Result.failure(
                        IOException("OBS SSO dönüşü tamamlanamadı (HTTP ${cbResp.code}).")
                    )
                }
                val cbLocation = cbResp.header("Location").orEmpty()
                if (cbResp.isRedirect && cbLocation.contains("login.php", ignoreCase = true)) {
                    return@withContext Result.failure(
                        IOException("OBS SSO oturumu doğrulanamadı (giriş sayfasına yönlendirildi).")
                    )
                }
                val finalObsCookie = extractLatestSessionCookie(cbResp) ?: obsCookie
                Result.success(finalObsCookie)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun loadGradeIndexPage(cookie: String): String? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("$baseUrl$GRADE_PAGE_PATH")
                .get()
                .header("Cookie", cookie)
                .header("Referer", "$baseUrl/index.php")
                .header("User-Agent", USER_AGENT)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val finalUrl = response.request.url.toString()
                if (finalUrl.contains("login.php", ignoreCase = true) ||
                    finalUrl.contains("sso_login.php", ignoreCase = true) ||
                    finalUrl.contains("sso.deu.edu.tr", ignoreCase = true)
                ) {
                    return@withContext null
                }

                val html = decodeResponseBytes(response.body?.bytes() ?: ByteArray(0))
                if (html.contains("local-login-form", ignoreCase = true) ||
                    html.contains("kc-form-login", ignoreCase = true) ||
                    html.contains("name='mail'", ignoreCase = true) ||
                    html.contains("name=\"mail\"", ignoreCase = true)
                ) {
                    return@withContext null
                }

                if (html.contains("name='donem'", ignoreCase = true) ||
                    html.contains("name=\"donem\"", ignoreCase = true) ||
                    html.contains("Not Görüntüleme", ignoreCase = true)
                ) {
                    html
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchAllCurrentTermGrades(
        account: SakaiAccount,
        cachedCookie: String? = null
    ): Result<Pair<String, List<CourseGrade>>> = withContext(Dispatchers.IO) {
        try {
            val loginIdentity = account.emailAddress?.takeIf { it.isNotBlank() } ?: account.username

            var activeCookie = cachedCookie?.trim()?.takeIf { it.isNotBlank() }
            var indexHtml = activeCookie?.let { loadGradeIndexPage(it) }

            if (indexHtml == null) {
                val loginResult = login(loginIdentity, account.password)
                if (loginResult.isFailure) {
                    return@withContext Result.failure(
                        loginResult.exceptionOrNull() ?: IOException("OBS girişi başarısız.")
                    )
                }
                activeCookie = loginResult.getOrThrow()
                indexHtml = loadGradeIndexPage(activeCookie)
                    ?: return@withContext Result.failure(
                        IOException("OBS Not Görüntüleme sayfası yüklenemedi.")
                    )
            }

            val cookieHeader = activeCookie!!
            val activeTermId = DebisParser.parseActiveTermId(indexHtml)
            val gradePageUrl = "$baseUrl$GRADE_PAGE_PATH"
            val ajaxUrl = "$baseUrl$GRADE_AJAX_PATH"

            val coursesForm = FormBody.Builder()
                .add("islem", "dersgetir")
                .add("donem", activeTermId)
                .build()

            val coursesRequest = Request.Builder()
                .url(ajaxUrl)
                .post(coursesForm)
                .header("Cookie", cookieHeader)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", gradePageUrl)
                .header("Origin", baseUrl)
                .header("User-Agent", USER_AGENT)
                .build()

            val coursesJson = client.newCall(coursesRequest).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException("OBS ders listesi alınamadı: HTTP ${response.code}")
                    )
                }
                decodeResponseBytes(response.body?.bytes() ?: ByteArray(0))
            }

            val courseOptions = DebisParser.parseCourseOptionsJson(coursesJson, activeTermId)
            val freshGrades = mutableListOf<CourseGrade>()

            for (option in courseOptions) {
                val gradeForm = FormBody.Builder()
                    .add("islem", "notgetir")
                    .add("donem", activeTermId)
                    .add("ders", option.rawValue)
                    .build()

                val gradeRequest = Request.Builder()
                    .url(ajaxUrl)
                    .post(gradeForm)
                    .header("Cookie", cookieHeader)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .header("Referer", gradePageUrl)
                    .header("Origin", baseUrl)
                    .header("User-Agent", USER_AGENT)
                    .build()

                try {
                    client.newCall(gradeRequest).execute().use { gradeResp ->
                        if (gradeResp.isSuccessful) {
                            val gradeHtml = decodeResponseBytes(gradeResp.body?.bytes() ?: ByteArray(0))
                            freshGrades.add(DebisParser.parseGradeTable(gradeHtml, option))
                        }
                    }
                } catch (_: Exception) {
                }
            }

            Result.success(cookieHeader to freshGrades)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
package tr.edu.deu.sakainotifier

import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tr.edu.deu.sakainotifier.data.api.AuthResult
import tr.edu.deu.sakainotifier.data.api.DebisClient
import tr.edu.deu.sakainotifier.data.api.DeuWebmailClient
import tr.edu.deu.sakainotifier.data.api.ObsCaptchaChallenge
import tr.edu.deu.sakainotifier.data.api.ObsCaptchaInputHandler
import tr.edu.deu.sakainotifier.data.api.ObsCaptchaRequiredException
import tr.edu.deu.sakainotifier.data.api.SakaiApiClient
import tr.edu.deu.sakainotifier.data.api.SakaiAuthClient
import tr.edu.deu.sakainotifier.data.api.SakaiAuthException
import tr.edu.deu.sakainotifier.data.api.SakaiSession
import tr.edu.deu.sakainotifier.data.api.WebmailAuthException
import tr.edu.deu.sakainotifier.data.api.WebmailAuthResult
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class AuthSessionHandlingTest {

    private fun mockClient(handler: (Request) -> Response): OkHttpClient {
        return OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()
    }

    private fun mockResponse(
        request: Request,
        code: Int,
        body: String = "",
        contentType: String = "text/html; charset=UTF-8",
        headers: List<Pair<String, String>> = emptyList()
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Status $code")
            .header("Content-Type", contentType)
            .body(body.toResponseBody(contentType.toMediaType()))
        for ((k, v) in headers) {
            builder.addHeader(k, v)
        }
        return builder.build()
    }

    private fun readForm(request: Request): Map<String, String> {
        val form = request.body as? FormBody ?: return emptyMap()
        return (0 until form.size).associate { i -> form.name(i) to form.value(i) }
    }

    @Test
    fun sakaiAuth_performsTwoStepCsrfHandshakeAndPreservesAffinity() = runBlocking {
        var capturedCookieHeader: String? = null
        var capturedForm: Map<String, String> = emptyMap()

        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/portal/xlogin" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<form><input type="hidden" name="sakai_login_csrf" value="csrf-abc-999" /></form>""",
                        headers = listOf(
                            "Set-Cookie" to "SAKAI_AFFINITY=node-1; Path=/; HttpOnly",
                            "Set-Cookie" to "SAKAI2SESSIONID=pre-login-123; Path=/; HttpOnly"
                        )
                    )
                }
                req.url.encodedPath == "/portal/xlogin" && req.method == "POST" -> {
                    capturedCookieHeader = req.header("Cookie")
                    capturedForm = readForm(req)
                    // NGINX Ingress does NOT re-emit SAKAI_AFFINITY on POST; only rotates SAKAI2SESSIONID
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf(
                            "Set-Cookie" to "SAKAI2SESSIONID=auth-session-456; Path=/; HttpOnly",
                            "Location" to "/portal"
                        )
                    )
                }
                else -> mockResponse(req, 404, "Not found")
            }
        }

        val authClient = SakaiAuthClient(client = client)
        val result = authClient.authenticate("2024123456", "secret")
        assertTrue("Expected AuthResult.Success, got $result", result is AuthResult.Success)
        val session = (result as AuthResult.Success).session
        assertEquals("auth-session-456", session.sakai2SessionId)
        assertEquals("node-1", session.sakaiAffinity)
        assertEquals("csrf-abc-999", capturedForm["sakai_login_csrf"])
        assertTrue(capturedCookieHeader.orEmpty().contains("SAKAI_AFFINITY=node-1"))
        assertTrue(capturedCookieHeader.orEmpty().contains("SAKAI2SESSIONID=pre-login-123"))
    }

    @Test
    fun sakaiAuth_explicitInvalidCredentialsReturnsInvalidCredentials() = runBlocking {
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/portal/xlogin" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<input type="hidden" name="sakai_login_csrf" value="csrf-1" />""",
                        headers = listOf(
                            "Set-Cookie" to "SAKAI_AFFINITY=node-1; Path=/",
                            "Set-Cookie" to "SAKAI2SESSIONID=pre-1; Path=/"
                        )
                    )
                }
                req.url.encodedPath == "/portal/xlogin" && req.method == "POST" -> {
                    mockResponse(
                        req,
                        200,
                        """<div class="alert alert-danger"><h2>Kullanıcı adı yada şifreniz hatalı!!!</h2></div>"""
                    )
                }
                else -> mockResponse(req, 404)
            }
        }

        val authClient = SakaiAuthClient(client = client)
        val result = authClient.authenticate("2024123456", "wrong")
        assertTrue(result is AuthResult.InvalidCredentials)
    }

    @Test
    fun sakaiAuth_genericLoginPageWithoutExplicitErrorRetriesAndReturnsErrorNotInvalidCredentials() = runBlocking {
        val postCalls = AtomicInteger(0)
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/portal/xlogin" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<input type="hidden" name="sakai_login_csrf" value="csrf-1" />""",
                        headers = listOf(
                            "Set-Cookie" to "SAKAI_AFFINITY=node-1; Path=/",
                            "Set-Cookie" to "SAKAI2SESSIONID=pre-1; Path=/"
                        )
                    )
                }
                req.url.encodedPath == "/portal/xlogin" && req.method == "POST" -> {
                    postCalls.incrementAndGet()
                    mockResponse(
                        req,
                        200,
                        """<form action="/portal/xlogin"><div class="alert">Lütfen DEBİS kullanıcı adınızı tam yazın.</div></form>"""
                    )
                }
                else -> mockResponse(req, 404)
            }
        }

        val authClient = SakaiAuthClient(client = client)
        val result = authClient.authenticate("2024123456", "valid")
        assertEquals(2, postCalls.get())
        assertTrue("Expected AuthResult.Error, got $result", result is AuthResult.Error)
    }

    @Test
    fun sakaiAuth_http503ReturnsErrorNotInvalidCredentials() = runBlocking {
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/portal/xlogin" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<input type="hidden" name="sakai_login_csrf" value="csrf-1" />""",
                        headers = listOf("Set-Cookie" to "SAKAI2SESSIONID=pre-1; Path=/")
                    )
                }
                req.url.encodedPath == "/portal/xlogin" && req.method == "POST" -> {
                    mockResponse(req, 503, "Service Unavailable")
                }
                else -> mockResponse(req, 404)
            }
        }

        val authClient = SakaiAuthClient(client = client)
        val result = authClient.authenticate("2024123456", "valid")
        assertTrue("Expected AuthResult.Error, got $result", result is AuthResult.Error)
    }

    @Test
    fun sakaiApi_staleSessionReAuthenticatesAndMergesUpdatedAffinityCookie() = runBlocking {
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/portal/xlogin" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<input type="hidden" name="sakai_login_csrf" value="csrf-2" />""",
                        headers = listOf(
                            "Set-Cookie" to "SAKAI_AFFINITY=node-2; Path=/",
                            "Set-Cookie" to "SAKAI2SESSIONID=pre-2; Path=/"
                        )
                    )
                }
                req.url.encodedPath == "/portal/xlogin" && req.method == "POST" -> {
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf(
                            "Set-Cookie" to "SAKAI2SESSIONID=fresh-sess-2; Path=/",
                            "Location" to "/portal"
                        )
                    )
                }
                req.url.encodedPath == "/api/users/me/notifications" -> {
                    val cookie = req.header("Cookie").orEmpty()
                    if (cookie.contains("fresh-sess-2")) {
                        mockResponse(
                            req,
                            200,
                            "[]",
                            "application/json",
                            headers = listOf("Set-Cookie" to "SAKAI_AFFINITY=node-2-updated; Path=/")
                        )
                    } else {
                        mockResponse(req, 403, """{"status":403,"error":"Forbidden"}""", "application/json")
                    }
                }
                else -> mockResponse(req, 404)
            }
        }

        val authClient = SakaiAuthClient(client = client)
        val apiClient = SakaiApiClient(authClient = authClient, httpClient = client)
        var updatedSession: SakaiSession? = null
        val res = apiClient.fetchNotifications(
            username = "2024123456",
            password = "valid",
            cachedSession = SakaiSession("stale-sess", "node-1"),
            onSessionUpdated = { updatedSession = it }
        )
        assertTrue(res.isSuccess)
        assertNotNull(updatedSession)
        assertEquals("fresh-sess-2", updatedSession?.sakai2SessionId)
        assertEquals("node-2-updated", updatedSession?.sakaiAffinity)
    }

    @Test
    fun sakaiApi_persistent403AfterValidReAuthFailsWithIOExceptionNotSakaiAuthException() = runBlocking {
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/portal/xlogin" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<input type="hidden" name="sakai_login_csrf" value="csrf-3" />""",
                        headers = listOf(
                            "Set-Cookie" to "SAKAI_AFFINITY=node-3; Path=/",
                            "Set-Cookie" to "SAKAI2SESSIONID=pre-3; Path=/"
                        )
                    )
                }
                req.url.encodedPath == "/portal/xlogin" && req.method == "POST" -> {
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf(
                            "Set-Cookie" to "SAKAI2SESSIONID=fresh-sess-3; Path=/",
                            "Location" to "/portal"
                        )
                    )
                }
                req.url.encodedPath == "/api/users/me/notifications" -> {
                    mockResponse(req, 403, """{"status":403,"error":"Forbidden"}""", "application/json")
                }
                else -> mockResponse(req, 404)
            }
        }

        val authClient = SakaiAuthClient(client = client)
        val apiClient = SakaiApiClient(authClient = authClient, httpClient = client)
        var persistedSession: SakaiSession? = null
        val res = apiClient.fetchNotifications(
            username = "2024123456",
            password = "valid",
            cachedSession = SakaiSession("stale-sess", "node-1"),
            onSessionUpdated = { persistedSession = it }
        )
        assertTrue(res.isFailure)
        val ex = res.exceptionOrNull()
        assertTrue("Expected IOException, got ${ex?.javaClass?.name}", ex is IOException)
        assertTrue(ex !is SakaiAuthException)
        assertNull("Broken session must not be persisted", persistedSession)
    }

    @Test
    fun webmail_invalidRequest401RetriesAndDoesNotTriggerInvalidCredentials() = runBlocking {
        val postAttempts = AtomicInteger(0)
        val client = mockClient { req ->
            val query = req.url.query.orEmpty()
            when {
                query.contains("_task=login") && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<input type="hidden" name="_token" value="tok-1">""",
                        headers = listOf("Set-Cookie" to "roundcube_sessid=rc-init-1; path=/")
                    )
                }
                query.contains("_task=login") && req.method == "POST" -> {
                    val attempt = postAttempts.incrementAndGet()
                    if (attempt == 1) {
                        mockResponse(req, 401, """display_message("Invalid request! No data was saved.","warning",0);""")
                    } else {
                        mockResponse(
                            req,
                            302,
                            "",
                            headers = listOf(
                                "Set-Cookie" to "roundcube_sessid=rc-auth-2; path=/",
                                "Set-Cookie" to "roundcube_sessauth=auth-ok-2; path=/",
                                "Location" to "/?_task=mail"
                            )
                        )
                    }
                }
                query.contains("_task=mail") -> {
                    mockResponse(req, 200, """{"request_token":"req-tok-2"}""")
                }
                else -> mockResponse(req, 200)
            }
        }

        val webmailClient = DeuWebmailClient(client = client)
        val res = webmailClient.authenticate("ad.soyad@ogr.deu.edu.tr", "valid")
        assertEquals(2, postAttempts.get())
        assertTrue("Expected Success on retry, got $res", res is WebmailAuthResult.Success)
    }

    @Test
    fun webmail_explicitLoginFailed401TriggersWebmailAuthException() = runBlocking {
        val client = mockClient { req ->
            val query = req.url.query.orEmpty()
            when {
                query.contains("_task=login") && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<input type="hidden" name="_token" value="tok-1">""",
                        headers = listOf("Set-Cookie" to "roundcube_sessid=rc-init-1; path=/")
                    )
                }
                query.contains("_task=login") && req.method == "POST" -> {
                    mockResponse(req, 401, """display_message("Login failed.","warning",0);<input id="rcmloginuser">""")
                }
                else -> mockResponse(req, 200)
            }
        }

        val webmailClient = DeuWebmailClient(client = client)
        val res = webmailClient.fetchUnreadEmails("ad.soyad@ogr.deu.edu.tr", "wrong", "2024123456")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is WebmailAuthException)
    }

    @Test
    fun webmail_http503ReturnsErrorNotInvalidCredentials() = runBlocking {
        val client = mockClient { req ->
            val query = req.url.query.orEmpty()
            when {
                query.contains("_task=login") && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<input type="hidden" name="_token" value="tok-1">""",
                        headers = listOf("Set-Cookie" to "roundcube_sessid=rc-init-1; path=/")
                    )
                }
                query.contains("_task=login") && req.method == "POST" -> {
                    mockResponse(req, 503, "Service Unavailable")
                }
                else -> mockResponse(req, 200)
            }
        }

        val webmailClient = DeuWebmailClient(client = client)
        val res = webmailClient.authenticate("ad.soyad@ogr.deu.edu.tr", "valid")
        assertTrue("Expected WebmailAuthResult.Error, got $res", res is WebmailAuthResult.Error)
    }

    @Test
    fun debis_http503FailsWithIOExceptionWhileExplicitErrorFailsWithIllegalArgumentException() = runBlocking {
        val mode = AtomicInteger(0)
        val client = mockClient { req ->
            if (req.url.encodedPath == "/login.php" && req.method == "POST") {
                if (mode.get() == 0) {
                    mockResponse(req, 503, "Bad Gateway")
                } else {
                    mockResponse(
                        req,
                        200,
                        """<div class='login-error' role='alert'><span style='color:red'>Kullanıcı bilgileri hatalıdır.</span></div>"""
                    )
                }
            } else {
                mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val transientRes = debisClient.login("ad.soyad@ogr.deu.edu.tr", "valid")
        assertTrue(transientRes.isFailure)
        assertTrue(transientRes.exceptionOrNull() is IOException)

        mode.set(1)
        val invalidRes = debisClient.login("ad.soyad@ogr.deu.edu.tr", "wrong")
        assertTrue(invalidRes.isFailure)
        assertTrue(invalidRes.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun debis_captchaErrorInsideLoginErrorDivFailsWithObsCaptchaRequiredExceptionNotIllegalArgument() = runBlocking {
        val client = mockClient { req ->
            if (req.url.encodedPath == "/login.php" && req.method == "POST") {
                mockResponse(
                    req,
                    200,
                    """<div class='login-error'>Güvenlik kodu hatalıdır.</div><img id='captcha-image' src='captcha.php'><input type='text' name='kapca'>"""
                )
            } else {
                mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val res = debisClient.login("ad.soyad@ogr.deu.edu.tr", "valid")
        assertTrue(res.isFailure)
        val ex = res.exceptionOrNull()
        assertTrue("Expected ObsCaptchaRequiredException, got ${ex?.javaClass?.name}", ex is ObsCaptchaRequiredException)
        assertTrue(ex !is IllegalArgumentException)
    }

    @Test
    fun debis_explicitInvalidCredentialsOnCaptchaFormStillFailsWithIllegalArgumentException() = runBlocking {
        val client = mockClient { req ->
            if (req.url.encodedPath == "/login.php" && req.method == "POST") {
                mockResponse(
                    req,
                    200,
                    """<div class='login-error'>Kullanıcı bilgileri hatalıdır.</div><img id='captcha-image' src='captcha.php'><input type='text' name='kapca'>"""
                )
            } else {
                mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val res = debisClient.login("ad.soyad@ogr.deu.edu.tr", "wrong")
        assertTrue(res.isFailure)
        val ex = res.exceptionOrNull()
        assertTrue("Expected IllegalArgumentException, got ${ex?.javaClass?.name}", ex is IllegalArgumentException)
    }

    @Test
    fun debis_genericLoginErrorWithoutCredentialOrCaptchaMarkerFailsWithPlainIOException() = runBlocking {
        val client = mockClient { req ->
            if (req.url.encodedPath == "/login.php" && req.method == "POST") {
                mockResponse(
                    req,
                    200,
                    """<div class='login-error'>Geçici sistem hatası.</div>"""
                )
            } else {
                mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val res = debisClient.login("ad.soyad@ogr.deu.edu.tr", "valid")
        assertTrue(res.isFailure)
        val ex = res.exceptionOrNull()
        assertTrue("Expected IOException, got ${ex?.javaClass?.name}", ex is IOException)
        assertTrue(ex !is ObsCaptchaRequiredException)
        assertTrue(ex !is IllegalArgumentException)
    }

    @Test
    fun debis_fetchGradesWhenSessionExpiredAndCaptchaRequiredPropagatesObsCaptchaRequiredException() = runBlocking {
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/modules/ogrenci/notgoruntuleme/index.php" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<form id='local-login-form' action='login.php'><input name='mail'><img src='captcha.php'><input name='kapca'></form>"""
                    )
                }
                req.url.encodedPath == "/login.php" && req.method == "POST" -> {
                    mockResponse(
                        req,
                        200,
                        """<div class='login-error'>Güvenlik kodu hatalıdır.</div><img src='captcha.php'><input name='kapca'>"""
                    )
                }
                else -> mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val account = tr.edu.deu.sakainotifier.data.model.SakaiAccount(
            username = "2024123456@ogr.deu.edu.tr",
            password = "valid",
            emailAddress = "ad.soyad@ogr.deu.edu.tr"
        )
        val res = debisClient.fetchAllCurrentTermGrades(account, cachedCookie = "PHPSESSID=expired")
        assertTrue(res.isFailure)
        val ex = res.exceptionOrNull()
        assertTrue("Expected ObsCaptchaRequiredException, got ${ex?.javaClass?.name}", ex is ObsCaptchaRequiredException)
    }

    @Test
    fun debis_fetchCaptchaChallengeReturnsPreLoginCookieAndImageBytes() = runBlocking {
        val expectedBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        var capturedCaptchaCookie: String? = null

        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/login.php" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<form id='local-login-form'><img id='captcha-image' src='captcha.php'></form>""",
                        headers = listOf("Set-Cookie" to "PHPSESSID=pre-123; path=/")
                    )
                }
                req.url.encodedPath == "/captcha.php" && req.method == "GET" -> {
                    capturedCaptchaCookie = req.header("Cookie")
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "image/png")
                        .body(expectedBytes.toResponseBody("image/png".toMediaType()))
                        .build()
                }
                else -> mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val res = debisClient.fetchCaptchaChallenge()
        assertTrue("Expected Success, got $res", res.isSuccess)
        val challenge = res.getOrThrow()
        assertEquals("PHPSESSID=pre-123", challenge.preLoginCookie)
        assertEquals("PHPSESSID=pre-123", capturedCaptchaCookie)
        assertTrue(challenge.imageBytes.contentEquals(expectedBytes))
    }

    @Test
    fun debis_loginWithCaptchaSubmitsKapcaAndCookieAndAcceptsRotatedOrReusedSession() = runBlocking {
        var capturedCookie: String? = null
        var capturedForm: Map<String, String> = emptyMap()
        val rotateCookie = AtomicInteger(1)

        val client = mockClient { req ->
            if (req.url.encodedPath == "/login.php" && req.method == "POST") {
                capturedCookie = req.header("Cookie")
                capturedForm = readForm(req)
                val headers = if (rotateCookie.get() == 1) {
                    listOf("Location" to "//index.php", "Set-Cookie" to "PHPSESSID=auth-999; path=/")
                } else {
                    listOf("Location" to "//index.php")
                }
                mockResponse(req, 302, "", headers = headers)
            } else {
                mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val rotatedRes = debisClient.loginWithCaptcha("ad.soyad@ogr.deu.edu.tr", "secret", "AB12C", "PHPSESSID=pre-123")
        assertTrue(rotatedRes.isSuccess)
        assertEquals("auth-999", rotatedRes.getOrThrow().substringAfter("PHPSESSID="))
        assertEquals("PHPSESSID=pre-123", capturedCookie)
        assertEquals("AB12C", capturedForm["kapca"])
        assertEquals("ad.soyad", capturedForm["mail"])
        assertEquals("@ogr.deu.edu.tr", capturedForm["mail_domain"])

        rotateCookie.set(0)
        val reusedRes = debisClient.loginWithCaptcha("ad.soyad@ogr.deu.edu.tr", "secret", "AB12C", "PHPSESSID=pre-123")
        assertTrue(reusedRes.isSuccess)
        assertEquals("PHPSESSID=pre-123", reusedRes.getOrThrow())
    }

    @Test
    fun debis_fetchGradesWithCaptchaHandlerCompletesLoginWhenUserCodeProvided() = runBlocking {
        val dummyPng = byteArrayOf(1, 2, 3, 4)
        var capturedKapca: String? = null
        var receivedChallenge: ObsCaptchaChallenge? = null

        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/modules/ogrenci/notgoruntuleme/index.php" && req.method == "GET" -> {
                    val cookie = req.header("Cookie").orEmpty()
                    if (cookie.contains("PHPSESSID=auth-ok")) {
                        mockResponse(req, 200, """<select name="donem"><option value="333" selected>2026-2027</option></select>""")
                    } else {
                        mockResponse(req, 200, """<form id='local-login-form'><input name='mail'></form>""")
                    }
                }
                req.url.encodedPath == "/login.php" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<img src='captcha.php'>""",
                        headers = listOf("Set-Cookie" to "PHPSESSID=pre-777; path=/")
                    )
                }
                req.url.encodedPath == "/captcha.php" && req.method == "GET" -> {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "image/png")
                        .body(dummyPng.toResponseBody("image/png".toMediaType()))
                        .build()
                }
                req.url.encodedPath == "/login.php" && req.method == "POST" -> {
                    capturedKapca = readForm(req)["kapca"]
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf("Location" to "//index.php", "Set-Cookie" to "PHPSESSID=auth-ok; path=/")
                    )
                }
                req.url.encodedPath == "/modules/ogrenci/notgoruntuleme/index.ajax.php" && req.method == "POST" -> {
                    mockResponse(req, 200, "[]", "application/json")
                }
                else -> mockResponse(req, 404)
            }
        }

        val handler = ObsCaptchaInputHandler { challenge ->
            receivedChallenge = challenge
            "AB12C"
        }

        val debisClient = DebisClient(client = client)
        val account = tr.edu.deu.sakainotifier.data.model.SakaiAccount(
            username = "2024123456@ogr.deu.edu.tr",
            password = "valid",
            emailAddress = "ad.soyad@ogr.deu.edu.tr"
        )
        val res = debisClient.fetchAllCurrentTermGrades(account, cachedCookie = "PHPSESSID=expired", captchaHandler = handler)
        assertTrue("Expected Success, got $res", res.isSuccess)
        assertNotNull(receivedChallenge)
        assertTrue(receivedChallenge!!.imageBytes.contentEquals(dummyPng))
        assertEquals("AB12C", capturedKapca)
        assertEquals("PHPSESSID=auth-ok", res.getOrThrow().first)
    }

    @Test
    fun debis_fetchGradesWithCaptchaHandlerReturningNullFailsWithObsCaptchaRequiredException() = runBlocking {
        val dummyPng = byteArrayOf(5, 6, 7, 8)
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/login.php" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<img src='captcha.php'>""",
                        headers = listOf("Set-Cookie" to "PHPSESSID=pre-888; path=/")
                    )
                }
                req.url.encodedPath == "/captcha.php" && req.method == "GET" -> {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "image/png")
                        .body(dummyPng.toResponseBody("image/png".toMediaType()))
                        .build()
                }
                else -> mockResponse(req, 404)
            }
        }

        val handler = ObsCaptchaInputHandler { null }
        val debisClient = DebisClient(client = client)
        val account = tr.edu.deu.sakainotifier.data.model.SakaiAccount(
            username = "2024123456@ogr.deu.edu.tr",
            password = "valid",
            emailAddress = "ad.soyad@ogr.deu.edu.tr"
        )
        val res = debisClient.fetchAllCurrentTermGrades(account, cachedCookie = null, captchaHandler = handler)
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is ObsCaptchaRequiredException)
    }
}

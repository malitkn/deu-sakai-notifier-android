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
    fun debis_ssoLoginCompletesFourStepOidcFlowAndReturnsObsSessionCookie() = runBlocking {
        var capturedPostCookie: String? = null
        var capturedPostForm: Map<String, String> = emptyMap()
        var capturedPostOrigin: String? = null
        var capturedCallbackCookie: String? = null
        val rotateCallbackCookie = AtomicInteger(1)

        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/sso_login.php" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf(
                            "Set-Cookie" to "PHPSESSID=obs-pre-111; path=/",
                            "Location" to "https://sso.deu.edu.tr:8443/realms/dokuzeylul/protocol/openid-connect/auth?client_id=obs-client&state=st-1"
                        )
                    )
                }
                req.url.host == "sso.deu.edu.tr" && req.url.encodedPath == "/realms/dokuzeylul/protocol/openid-connect/auth" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<form id="kc-form-login" action="https://sso.deu.edu.tr:8443/realms/dokuzeylul/login-actions/authenticate?session_code=sc-1&amp;execution=ex-1&amp;client_id=obs-client" method="post"></form>""",
                        headers = listOf(
                            "Set-Cookie" to "AUTH_SESSION_ID=auth-sess-1; Path=/realms/dokuzeylul/; HttpOnly",
                            "Set-Cookie" to "KC_RESTART=restart-tok; Path=/realms/dokuzeylul/; HttpOnly"
                        )
                    )
                }
                req.url.host == "sso.deu.edu.tr" && req.url.encodedPath == "/realms/dokuzeylul/login-actions/authenticate" && req.method == "POST" -> {
                    capturedPostCookie = req.header("Cookie")
                    capturedPostOrigin = req.header("Origin")
                    capturedPostForm = readForm(req)
                    assertEquals("sc-1", req.url.queryParameter("session_code"))
                    assertEquals("ex-1", req.url.queryParameter("execution"))
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf(
                            "Location" to "https://obs.deu.edu.tr/sso_callback.php?state=st-1&code=auth-code-1"
                        )
                    )
                }
                req.url.encodedPath == "/sso_callback.php" && req.method == "GET" -> {
                    capturedCallbackCookie = req.header("Cookie")
                    val headers = if (rotateCallbackCookie.get() == 1) {
                        listOf("Location" to "/index.php", "Set-Cookie" to "PHPSESSID=obs-auth-999; path=/")
                    } else {
                        listOf("Location" to "/index.php")
                    }
                    mockResponse(req, 302, "", headers = headers)
                }
                else -> mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val rotatedRes = debisClient.login("ad.soyad@ogr.deu.edu.tr", "secret")
        assertTrue("Expected Success, got $rotatedRes", rotatedRes.isSuccess)
        assertEquals("PHPSESSID=obs-auth-999", rotatedRes.getOrThrow())
        assertEquals("https://sso.deu.edu.tr:8443", capturedPostOrigin)
        assertTrue(capturedPostCookie.orEmpty().contains("AUTH_SESSION_ID=auth-sess-1"))
        assertTrue(capturedPostCookie.orEmpty().contains("KC_RESTART=restart-tok"))
        assertEquals("ad.soyad@ogr.deu.edu.tr", capturedPostForm["username"])
        assertEquals("secret", capturedPostForm["password"])
        assertEquals("", capturedPostForm["credentialId"])
        assertEquals("PHPSESSID=obs-pre-111", capturedCallbackCookie)

        rotateCallbackCookie.set(0)
        val reusedRes = debisClient.login("ad.soyad@ogr.deu.edu.tr", "secret")
        assertTrue("Expected Success on reused cookie, got $reusedRes", reusedRes.isSuccess)
        assertEquals("PHPSESSID=obs-pre-111", reusedRes.getOrThrow())
    }

    @Test
    fun debis_ssoExplicitInvalidCredentialsFailsWithIllegalArgumentException() = runBlocking {
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/sso_login.php" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf(
                            "Set-Cookie" to "PHPSESSID=obs-pre-222; path=/",
                            "Location" to "https://sso.deu.edu.tr:8443/realms/dokuzeylul/protocol/openid-connect/auth?client_id=obs-client"
                        )
                    )
                }
                req.url.host == "sso.deu.edu.tr" && req.url.encodedPath == "/realms/dokuzeylul/protocol/openid-connect/auth" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<form id="kc-form-login" action="https://sso.deu.edu.tr:8443/realms/dokuzeylul/login-actions/authenticate?session_code=sc-2" method="post"></form>"""
                    )
                }
                req.url.host == "sso.deu.edu.tr" && req.url.encodedPath == "/realms/dokuzeylul/login-actions/authenticate" && req.method == "POST" -> {
                    mockResponse(
                        req,
                        200,
                        """<div class="alert-error"><span>Geçersiz kullanıcı adı veya şifre.</span></div>"""
                    )
                }
                else -> mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val res = debisClient.login("ad.soyad@ogr.deu.edu.tr", "wrong")
        assertTrue(res.isFailure)
        val ex = res.exceptionOrNull()
        assertTrue("Expected IllegalArgumentException, got ${ex?.javaClass?.name}", ex is IllegalArgumentException)
    }

    @Test
    fun debis_ssoTransientErrorsFailWithIOExceptionNotIllegalArgumentException() = runBlocking {
        val mode = AtomicInteger(0)
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/sso_login.php" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf(
                            "Set-Cookie" to "PHPSESSID=obs-pre-333; path=/",
                            "Location" to "https://sso.deu.edu.tr:8443/realms/dokuzeylul/protocol/openid-connect/auth?client_id=obs-client"
                        )
                    )
                }
                req.url.host == "sso.deu.edu.tr" && req.url.encodedPath == "/realms/dokuzeylul/protocol/openid-connect/auth" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<form id="kc-form-login" action="https://sso.deu.edu.tr:8443/realms/dokuzeylul/login-actions/authenticate?session_code=sc-3" method="post"></form>"""
                    )
                }
                req.url.host == "sso.deu.edu.tr" && req.url.encodedPath == "/realms/dokuzeylul/login-actions/authenticate" && req.method == "POST" -> {
                    when (mode.get()) {
                        0 -> mockResponse(req, 503, "Service Unavailable")
                        1 -> mockResponse(req, 200, """<div class="alert">Oturum zaman aşımına uğradı, lütfen tekrar deneyin.</div>""")
                        else -> mockResponse(
                            req,
                            302,
                            "",
                            headers = listOf("Location" to "https://obs.deu.edu.tr/sso_callback.php?code=auth-code-3")
                        )
                    }
                }
                req.url.encodedPath == "/sso_callback.php" && req.method == "GET" -> {
                    mockResponse(req, 302, "", headers = listOf("Location" to "/login.php"))
                }
                else -> mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        for (m in 0..2) {
            mode.set(m)
            val res = debisClient.login("ad.soyad@ogr.deu.edu.tr", "secret")
            assertTrue("Expected failure for mode $m", res.isFailure)
            val ex = res.exceptionOrNull()
            assertTrue("Expected IOException for mode $m, got ${ex?.javaClass?.name}", ex is IOException)
            assertTrue("Must not be IllegalArgumentException for mode $m", ex !is IllegalArgumentException)
        }
    }

    @Test
    fun debis_fetchGradesWhenSessionExpiredReAuthenticatesViaSso() = runBlocking {
        val client = mockClient { req ->
            when {
                req.url.encodedPath == "/modules/ogrenci/notgoruntuleme/index.php" && req.method == "GET" -> {
                    val cookie = req.header("Cookie").orEmpty()
                    if (cookie.contains("PHPSESSID=obs-auth-444")) {
                        mockResponse(req, 200, """<select name="donem"><option value="333" selected>2026-2027</option></select>""")
                    } else {
                        mockResponse(req, 200, """<form id='local-login-form'><input name='mail'></form>""")
                    }
                }
                req.url.encodedPath == "/sso_login.php" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf(
                            "Set-Cookie" to "PHPSESSID=obs-pre-444; path=/",
                            "Location" to "https://sso.deu.edu.tr:8443/realms/dokuzeylul/protocol/openid-connect/auth?client_id=obs-client"
                        )
                    )
                }
                req.url.host == "sso.deu.edu.tr" && req.url.encodedPath == "/realms/dokuzeylul/protocol/openid-connect/auth" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        200,
                        """<form id="kc-form-login" action="https://sso.deu.edu.tr:8443/realms/dokuzeylul/login-actions/authenticate?session_code=sc-4" method="post"></form>"""
                    )
                }
                req.url.host == "sso.deu.edu.tr" && req.url.encodedPath == "/realms/dokuzeylul/login-actions/authenticate" && req.method == "POST" -> {
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf("Location" to "https://obs.deu.edu.tr/sso_callback.php?code=auth-code-4")
                    )
                }
                req.url.encodedPath == "/sso_callback.php" && req.method == "GET" -> {
                    mockResponse(
                        req,
                        302,
                        "",
                        headers = listOf("Location" to "/index.php", "Set-Cookie" to "PHPSESSID=obs-auth-444; path=/")
                    )
                }
                req.url.encodedPath == "/modules/ogrenci/notgoruntuleme/index.ajax.php" && req.method == "POST" -> {
                    mockResponse(req, 200, "[]", "application/json")
                }
                else -> mockResponse(req, 404)
            }
        }

        val debisClient = DebisClient(client = client)
        val account = tr.edu.deu.sakainotifier.data.model.SakaiAccount(
            username = "2024123456@ogr.deu.edu.tr",
            password = "secret",
            emailAddress = "ad.soyad@ogr.deu.edu.tr"
        )
        val res = debisClient.fetchAllCurrentTermGrades(account, cachedCookie = "PHPSESSID=expired")
        assertTrue("Expected Success, got $res", res.isSuccess)
        assertEquals("PHPSESSID=obs-auth-444", res.getOrThrow().first)
    }
}

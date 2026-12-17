package tr.edu.deu.sakainotifier

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger

class AuthSessionHandlingTest {

    private fun startServer(handler: (HttpExchange) -> Unit): Pair<HttpServer, String> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                handler(exchange)
            } finally {
                exchange.close()
            }
        }
        server.start()
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        return server to baseUrl
    }

    private fun sendText(exchange: HttpExchange, status: Int, body: String, contentType: String = "text/html; charset=UTF-8") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", contentType)
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun parseForm(exchange: HttpExchange): Map<String, String> {
        val raw = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
        return raw.split("&")
            .filter { it.contains("=") }
            .associate { pair ->
                val idx = pair.indexOf('=')
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
    }

    private fun noRedirectClient(): OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    @Test
    fun sakaiAuth_performsTwoStepCsrfHandshakeAndPreservesAffinity() = runBlocking {
        var capturedCookieHeader: String? = null
        var capturedForm: Map<String, String> = emptyMap()

        val (server, baseUrl) = startServer { ex ->
            when {
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "GET" -> {
                    ex.responseHeaders.add("Set-Cookie", "SAKAI_AFFINITY=node-1; Path=/; HttpOnly")
                    ex.responseHeaders.add("Set-Cookie", "SAKAI2SESSIONID=pre-login-123; Path=/; HttpOnly")
                    sendText(
                        ex,
                        200,
                        """<form><input type="hidden" name="sakai_login_csrf" value="csrf-abc-999" /></form>"""
                    )
                }
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "POST" -> {
                    capturedCookieHeader = ex.requestHeaders.getFirst("Cookie")
                    capturedForm = parseForm(ex)
                    // NGINX Ingress does NOT re-emit SAKAI_AFFINITY on POST; only rotates SAKAI2SESSIONID
                    ex.responseHeaders.add("Set-Cookie", "SAKAI2SESSIONID=auth-session-456; Path=/; HttpOnly")
                    ex.responseHeaders.add("Location", "/portal")
                    sendText(ex, 302, "")
                }
                else -> sendText(ex, 404, "Not found")
            }
        }

        try {
            val authClient = SakaiAuthClient(
                client = noRedirectClient(),
                loginUrl = "$baseUrl/portal/xlogin",
                baseUrl = baseUrl
            )
            val result = authClient.authenticate("2024123456", "secret")
            assertTrue("Expected AuthResult.Success, got $result", result is AuthResult.Success)
            val session = (result as AuthResult.Success).session
            assertEquals("auth-session-456", session.sakai2SessionId)
            assertEquals("node-1", session.sakaiAffinity)
            assertEquals("csrf-abc-999", capturedForm["sakai_login_csrf"])
            assertTrue(capturedCookieHeader.orEmpty().contains("SAKAI_AFFINITY=node-1"))
            assertTrue(capturedCookieHeader.orEmpty().contains("SAKAI2SESSIONID=pre-login-123"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun sakaiAuth_explicitInvalidCredentialsReturnsInvalidCredentials() = runBlocking {
        val (server, baseUrl) = startServer { ex ->
            when {
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "GET" -> {
                    ex.responseHeaders.add("Set-Cookie", "SAKAI_AFFINITY=node-1; Path=/")
                    ex.responseHeaders.add("Set-Cookie", "SAKAI2SESSIONID=pre-1; Path=/")
                    sendText(ex, 200, """<input type="hidden" name="sakai_login_csrf" value="csrf-1" />""")
                }
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "POST" -> {
                    sendText(ex, 200, """<div class="alert alert-danger"><h2>Kullanıcı adı yada şifreniz hatalı!!!</h2></div>""")
                }
                else -> sendText(ex, 404, "")
            }
        }

        try {
            val authClient = SakaiAuthClient(noRedirectClient(), "$baseUrl/portal/xlogin", baseUrl)
            val result = authClient.authenticate("2024123456", "wrong")
            assertTrue(result is AuthResult.InvalidCredentials)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun sakaiAuth_genericLoginPageWithoutExplicitErrorRetriesAndReturnsErrorNotInvalidCredentials() = runBlocking {
        val postCalls = AtomicInteger(0)
        val (server, baseUrl) = startServer { ex ->
            when {
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "GET" -> {
                    ex.responseHeaders.add("Set-Cookie", "SAKAI_AFFINITY=node-1; Path=/")
                    ex.responseHeaders.add("Set-Cookie", "SAKAI2SESSIONID=pre-1; Path=/")
                    sendText(ex, 200, """<input type="hidden" name="sakai_login_csrf" value="csrf-1" />""")
                }
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "POST" -> {
                    postCalls.incrementAndGet()
                    sendText(ex, 200, """<form action="/portal/xlogin"><div class="alert">Lütfen DEBİS kullanıcı adınızı tam yazın.</div></form>""")
                }
                else -> sendText(ex, 404, "")
            }
        }

        try {
            val authClient = SakaiAuthClient(noRedirectClient(), "$baseUrl/portal/xlogin", baseUrl)
            val result = authClient.authenticate("2024123456", "valid")
            assertEquals(2, postCalls.get())
            assertTrue("Expected AuthResult.Error, got $result", result is AuthResult.Error)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun sakaiAuth_http503ReturnsErrorNotInvalidCredentials() = runBlocking {
        val (server, baseUrl) = startServer { ex ->
            when {
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "GET" -> {
                    ex.responseHeaders.add("Set-Cookie", "SAKAI2SESSIONID=pre-1; Path=/")
                    sendText(ex, 200, """<input type="hidden" name="sakai_login_csrf" value="csrf-1" />""")
                }
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "POST" -> {
                    sendText(ex, 503, "Service Unavailable")
                }
                else -> sendText(ex, 404, "")
            }
        }

        try {
            val authClient = SakaiAuthClient(noRedirectClient(), "$baseUrl/portal/xlogin", baseUrl)
            val result = authClient.authenticate("2024123456", "valid")
            assertTrue("Expected AuthResult.Error, got $result", result is AuthResult.Error)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun sakaiApi_staleSessionReAuthenticatesAndMergesUpdatedAffinityCookie() = runBlocking {
        val (server, baseUrl) = startServer { ex ->
            when {
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "GET" -> {
                    ex.responseHeaders.add("Set-Cookie", "SAKAI_AFFINITY=node-2; Path=/")
                    ex.responseHeaders.add("Set-Cookie", "SAKAI2SESSIONID=pre-2; Path=/")
                    sendText(ex, 200, """<input type="hidden" name="sakai_login_csrf" value="csrf-2" />""")
                }
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "POST" -> {
                    ex.responseHeaders.add("Set-Cookie", "SAKAI2SESSIONID=fresh-sess-2; Path=/")
                    ex.responseHeaders.add("Location", "/portal")
                    sendText(ex, 302, "")
                }
                ex.requestURI.path == "/api/users/me/notifications" -> {
                    val cookie = ex.requestHeaders.getFirst("Cookie").orEmpty()
                    if (cookie.contains("fresh-sess-2")) {
                        ex.responseHeaders.add("Set-Cookie", "SAKAI_AFFINITY=node-2-updated; Path=/")
                        sendText(ex, 200, "[]", "application/json")
                    } else {
                        sendText(ex, 403, """{"status":403,"error":"Forbidden"}""", "application/json")
                    }
                }
                else -> sendText(ex, 404, "")
            }
        }

        try {
            val authClient = SakaiAuthClient(noRedirectClient(), "$baseUrl/portal/xlogin", baseUrl)
            val apiClient = SakaiApiClient(
                authClient = authClient,
                notificationsUrl = "$baseUrl/api/users/me/notifications"
            )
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
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun sakaiApi_persistent403AfterValidReAuthFailsWithIOExceptionNotSakaiAuthException() = runBlocking {
        val (server, baseUrl) = startServer { ex ->
            when {
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "GET" -> {
                    ex.responseHeaders.add("Set-Cookie", "SAKAI_AFFINITY=node-3; Path=/")
                    ex.responseHeaders.add("Set-Cookie", "SAKAI2SESSIONID=pre-3; Path=/")
                    sendText(ex, 200, """<input type="hidden" name="sakai_login_csrf" value="csrf-3" />""")
                }
                ex.requestURI.path == "/portal/xlogin" && ex.requestMethod == "POST" -> {
                    ex.responseHeaders.add("Set-Cookie", "SAKAI2SESSIONID=fresh-sess-3; Path=/")
                    ex.responseHeaders.add("Location", "/portal")
                    sendText(ex, 302, "")
                }
                ex.requestURI.path == "/api/users/me/notifications" -> {
                    sendText(ex, 403, """{"status":403,"error":"Forbidden"}""", "application/json")
                }
                else -> sendText(ex, 404, "")
            }
        }

        try {
            val authClient = SakaiAuthClient(noRedirectClient(), "$baseUrl/portal/xlogin", baseUrl)
            val apiClient = SakaiApiClient(
                authClient = authClient,
                notificationsUrl = "$baseUrl/api/users/me/notifications"
            )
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
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun webmail_invalidRequest401RetriesAndDoesNotTriggerInvalidCredentials() = runBlocking {
        val postAttempts = AtomicInteger(0)
        val (server, baseUrl) = startServer { ex ->
            val query = ex.requestURI.rawQuery.orEmpty()
            when {
                query.contains("_task=login") && ex.requestMethod == "GET" -> {
                    ex.responseHeaders.add("Set-Cookie", "roundcube_sessid=rc-init-1; path=/")
                    sendText(ex, 200, """<input type="hidden" name="_token" value="tok-1">""")
                }
                query.contains("_task=login") && ex.requestMethod == "POST" -> {
                    val attempt = postAttempts.incrementAndGet()
                    if (attempt == 1) {
                        sendText(ex, 401, """display_message("Invalid request! No data was saved.","warning",0);""")
                    } else {
                        ex.responseHeaders.add("Set-Cookie", "roundcube_sessid=rc-auth-2; path=/")
                        ex.responseHeaders.add("Set-Cookie", "roundcube_sessauth=auth-ok-2; path=/")
                        ex.responseHeaders.add("Location", "/?_task=mail")
                        sendText(ex, 302, "")
                    }
                }
                query.contains("_task=mail") -> {
                    sendText(ex, 200, """{"request_token":"req-tok-2"}""")
                }
                else -> sendText(ex, 200, "")
            }
        }

        try {
            val client = DeuWebmailClient(client = noRedirectClient(), baseUrl = baseUrl)
            val res = client.authenticate("ad.soyad@ogr.deu.edu.tr", "valid")
            assertEquals(2, postAttempts.get())
            assertTrue("Expected Success on retry, got $res", res is WebmailAuthResult.Success)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun webmail_explicitLoginFailed401TriggersWebmailAuthException() = runBlocking {
        val (server, baseUrl) = startServer { ex ->
            val query = ex.requestURI.rawQuery.orEmpty()
            when {
                query.contains("_task=login") && ex.requestMethod == "GET" -> {
                    ex.responseHeaders.add("Set-Cookie", "roundcube_sessid=rc-init-1; path=/")
                    sendText(ex, 200, """<input type="hidden" name="_token" value="tok-1">""")
                }
                query.contains("_task=login") && ex.requestMethod == "POST" -> {
                    sendText(ex, 401, """display_message("Login failed.","warning",0);<input id="rcmloginuser">""")
                }
                else -> sendText(ex, 200, "")
            }
        }

        try {
            val client = DeuWebmailClient(client = noRedirectClient(), baseUrl = baseUrl)
            val res = client.fetchUnreadEmails("ad.soyad@ogr.deu.edu.tr", "wrong", "2024123456")
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is WebmailAuthException)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun webmail_http503ReturnsErrorNotInvalidCredentials() = runBlocking {
        val (server, baseUrl) = startServer { ex ->
            val query = ex.requestURI.rawQuery.orEmpty()
            when {
                query.contains("_task=login") && ex.requestMethod == "GET" -> {
                    ex.responseHeaders.add("Set-Cookie", "roundcube_sessid=rc-init-1; path=/")
                    sendText(ex, 200, """<input type="hidden" name="_token" value="tok-1">""")
                }
                query.contains("_task=login") && ex.requestMethod == "POST" -> {
                    sendText(ex, 503, "Service Unavailable")
                }
                else -> sendText(ex, 200, "")
            }
        }

        try {
            val client = DeuWebmailClient(client = noRedirectClient(), baseUrl = baseUrl)
            val res = client.authenticate("ad.soyad@ogr.deu.edu.tr", "valid")
            assertTrue("Expected WebmailAuthResult.Error, got $res", res is WebmailAuthResult.Error)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun debis_http503FailsWithIOExceptionWhileExplicitErrorFailsWithIllegalArgumentException() = runBlocking {
        val mode = AtomicInteger(0)
        val (server, baseUrl) = startServer { ex ->
            if (ex.requestURI.path == "/login.php" && ex.requestMethod == "POST") {
                if (mode.get() == 0) {
                    sendText(ex, 503, "Bad Gateway")
                } else {
                    sendText(
                        ex,
                        200,
                        """<div class='login-error' role='alert'><span style='color:red'>Kullanıcı bilgileri hatalıdır.</span></div>"""
                    )
                }
            } else {
                sendText(ex, 404, "")
            }
        }

        try {
            val client = DebisClient(baseUrl = baseUrl, client = noRedirectClient())
            val transientRes = client.login("ad.soyad@ogr.deu.edu.tr", "valid")
            assertTrue(transientRes.isFailure)
            assertTrue(transientRes.exceptionOrNull() is IOException)

            mode.set(1)
            val invalidRes = client.login("ad.soyad@ogr.deu.edu.tr", "wrong")
            assertTrue(invalidRes.isFailure)
            assertTrue(invalidRes.exceptionOrNull() is IllegalArgumentException)
        } finally {
            server.stop(0)
        }
    }
}

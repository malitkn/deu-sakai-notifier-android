# DEU Sakai API Specification (Verified)

## 1. Authentication
- **Flow:** 2-step handshake (`GET` then `POST`)
- **Step 1 (Pre-Login):** `GET https://online.deu.edu.tr/portal/xlogin`
  - Captures initial `Set-Cookie` headers (`SAKAI_AFFINITY` sticky pod cookie + pre-login `SAKAI2SESSIONID`)
  - Parses hidden CSRF input `<input type="hidden" name="sakai_login_csrf" value="..." />`
- **Step 2 (Login):** `POST https://online.deu.edu.tr/portal/xlogin`
- **Headers:**
  - `Content-Type`: `application/x-www-form-urlencoded`
  - `Referer`: `https://online.deu.edu.tr/portal/xlogin`
  - `Origin`: `https://online.deu.edu.tr`
  - `Cookie`: `SAKAI_AFFINITY=...; SAKAI2SESSIONID=...` (from Step 1)
  - `User-Agent`: Modern Chromium UA
- **Payload:**
  - `sakai_login_csrf`: `<CSRF_TOKEN>` (from Step 1)
  - `eid`: `<STUDENT_ID>` (URL-encoded)
  - `pw`: `<STUDENT_PASSWORD>`
  - `submit`: `Giriş`
- **Success Criteria:** Redirect (`302 -> /portal`) and rotated `SAKAI2SESSIONID` merged with `SAKAI_AFFINITY` from Step 1 (NGINX Ingress does not re-emit `SAKAI_AFFINITY` on `POST` once sent).
- **Failure Indicator:** Explicit body error `Kullanıcı adı yada şifreniz hatalı` (`InvalidCredentials`). Generic HTTP 200 login form or 5xx without explicit credential error is treated as a transient CSRF/pod mismatch and retried rather than flagging credentials invalid.

## 2. Notification Polling
- **Method:** GET
- **URL:** `https://online.deu.edu.tr/api/users/me/notifications`
- **Headers:**
  - `Accept`: `application/json, text/plain, */*`
  - `Referer`: `https://online.deu.edu.tr/portal`
- **Response Format:** Array of notification objects.
- **Empty State:** `[]`

## 3. Storage & State
- Local persistence keeping an array of processed notification IDs.
- On initialization: fetch existing IDs without triggering alerts (Silent Bootstrap), then monitor for diffs.

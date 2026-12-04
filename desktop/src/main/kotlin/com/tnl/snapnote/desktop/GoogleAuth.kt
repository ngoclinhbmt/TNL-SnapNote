package com.tnl.snapnote.desktop

import com.tnl.snapnote.sync.SyncEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.awt.Desktop
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Properties

class NeedsSignInException(msg: String) : Exception(msg)

/**
 * Đăng nhập Google cho app Windows: mở trình duyệt, nhận mã qua 127.0.0.1 (loopback + PKCE),
 * đổi lấy access/refresh token. Quyền: openid, email, profile, drive.file.
 */
object GoogleAuth {
    data class UserInfo(val email: String, val name: String?, val picture: String?)

    private val props by lazy {
        Properties().apply { GoogleAuth::class.java.getResourceAsStream("/oauth.properties")?.use { load(it) } }
    }
    private val clientId get() = props.getProperty("client_id", "").trim()
    private val clientSecret get() = props.getProperty("client_secret", "").trim()

    private const val SCOPES = "openid email profile ${SyncEngine.SCOPE_DRIVE_FILE}"

    @Volatile private var accessToken: String? = null
    @Volatile private var expiresAt = 0L
    @Volatile private var cancelServer: ServerSocket? = null

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun b64url(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    private fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }

    fun cancelSignIn() {
        runCatching { cancelServer?.close() }
    }

    /** Mở trình duyệt để đăng nhập. Trả về (refreshToken, user). */
    suspend fun signIn(): Pair<String, UserInfo> = withContext(Dispatchers.IO) {
        if (clientSecret.isBlank()) throw Exception("bản build này thiếu client secret (Secret DESKTOP_CLIENT_SECRET trên GitHub)")
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        cancelServer = server
        try {
            val redirect = "http://127.0.0.1:${server.localPort}"
            val verifier = b64url(random(48))
            val challenge = b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
            val state = b64url(random(16))
            val url = "https://accounts.google.com/o/oauth2/v2/auth" +
                "?client_id=${enc(clientId)}&redirect_uri=${enc(redirect)}&response_type=code" +
                "&scope=${enc(SCOPES)}&code_challenge=$challenge&code_challenge_method=S256" +
                "&access_type=offline&prompt=${enc("consent select_account")}&state=$state"
            openBrowser(url)

            server.soTimeout = 5 * 60 * 1000
            var code: String? = null
            var error: String? = null
            while (code == null && error == null) {
                val sock = try { server.accept() } catch (e: SocketTimeoutException) { throw Exception("Hết thời gian chờ đăng nhập") }
                sock.use { s ->
                    val line = s.getInputStream().bufferedReader(Charsets.UTF_8).readLine() ?: ""
                    val path = line.split(" ").getOrNull(1) ?: ""
                    val query = path.substringAfter('?', "")
                    val params = query.split('&').filter { it.contains('=') }.associate {
                        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                    }
                    val ok = params["state"] == state && params["code"] != null
                    if (params["state"] == state) {
                        code = params["code"]; error = params["error"]
                    }
                    val html = if (ok)
                        "<h2 style='font-family:sans-serif;color:#0F5C63'>Đăng nhập xong. Quay lại TNL SnapNote.</h2>"
                    else if (params["state"] == state)
                        "<h2 style='font-family:sans-serif;color:#D92D20'>Đăng nhập chưa thành công: ${params["error"] ?: ""}</h2>"
                    else "<p>TNL SnapNote</p>"
                    val body = "<!doctype html><html><head><meta charset='utf-8'><title>TNL SnapNote</title></head><body>$html</body></html>".toByteArray(Charsets.UTF_8)
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body)
                    out.flush()
                }
            }
            if (error != null) throw Exception("Google báo lỗi: $error")

            val tok = postForm(
                "https://oauth2.googleapis.com/token",
                mapOf(
                    "code" to code!!, "client_id" to clientId, "client_secret" to clientSecret,
                    "redirect_uri" to redirect, "grant_type" to "authorization_code", "code_verifier" to verifier,
                ),
            )
            val refresh = tok.optString("refresh_token").ifBlank { throw Exception("Google không trả refresh token") }
            accessToken = tok.getString("access_token")
            expiresAt = System.currentTimeMillis() + tok.optLong("expires_in", 3600) * 1000
            val user = userInfo(accessToken!!)
            refresh to user
        } finally {
            runCatching { server.close() }
            cancelServer = null
        }
    }

    fun userInfo(token: String): UserInfo {
        val c = URL("https://openidconnect.googleapis.com/v1/userinfo").openConnection() as HttpURLConnection
        c.setRequestProperty("Authorization", "Bearer $token")
        val o = JSONObject(c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) })
        return UserInfo(o.getString("email"), o.optString("name").ifBlank { null }, o.optString("picture").ifBlank { null })
    }

    /** Access token còn hạn, tự làm mới bằng refresh token đã lưu. */
    fun token(): String {
        val t = accessToken
        if (t != null && System.currentTimeMillis() < expiresAt - 60_000) return t
        val refresh = DesktopPrefs.refreshToken ?: throw NeedsSignInException("Chưa đăng nhập")
        val o = try {
            postForm(
                "https://oauth2.googleapis.com/token",
                mapOf("refresh_token" to refresh, "client_id" to clientId, "client_secret" to clientSecret, "grant_type" to "refresh_token"),
            )
        } catch (e: HttpError) {
            if (e.code == 400 || e.code == 401) throw NeedsSignInException("Phiên đăng nhập hết hạn – đăng nhập lại")
            throw e
        }
        accessToken = o.getString("access_token")
        expiresAt = System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000
        return accessToken!!
    }

    fun forget() { accessToken = null; expiresAt = 0 }

    /** Thu hồi quyền khi đăng xuất (không bắt buộc thành công). */
    fun revoke(refresh: String?) {
        if (refresh == null) return
        runCatching { postForm("https://oauth2.googleapis.com/revoke", mapOf("token" to refresh)) }
    }

    class HttpError(val code: Int, msg: String) : Exception("HTTP $code: $msg")

    private fun postForm(url: String, form: Map<String, String>): JSONObject {
        val body = form.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }.toByteArray()
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 30_000; c.readTimeout = 30_000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(body) }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
        if (code !in 200..299) throw HttpError(code, text.take(300))
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    fun openBrowser(url: String) {
        val ok = runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url)); true
            } else false
        }.getOrDefault(false)
        if (!ok) Runtime.getRuntime().exec(arrayOf("rundll32", "url.dll,FileProtocolHandler", url))
    }
}

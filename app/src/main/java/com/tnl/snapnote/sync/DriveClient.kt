package com.tnl.snapnote.sync

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class DriveException(val code: Int, msg: String) : Exception("Drive $code: $msg")

/** Gọi Google Drive REST v3 trực tiếp (quyền drive.file: chỉ thấy file do app tạo). */
class DriveClient(private val token: String) {

    data class RemoteFile(val id: String, val name: String, val createdTime: String)

    companion object {
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun call(
        method: String,
        url: String,
        body: ByteArray? = null,
        contentType: String? = null,
        override: String? = null,
    ): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 30_000
            c.readTimeout = 60_000
            c.setRequestProperty("Authorization", "Bearer $token")
            if (override != null) c.setRequestProperty("X-HTTP-Method-Override", override)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", contentType ?: "application/octet-stream")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            if (code !in 200..299) throw DriveException(code, String(bytes).take(300))
            return bytes
        } finally {
            c.disconnect()
        }
    }

    fun list(q: String): List<RemoteFile> {
        val out = ArrayList<RemoteFile>()
        var page: String? = null
        do {
            var url = "$API/files?q=${enc(q)}&pageSize=1000&spaces=drive&fields=${enc("nextPageToken,files(id,name,createdTime)")}"
            if (page != null) url += "&pageToken=${enc(page)}"
            val o = JSONObject(String(call("GET", url)))
            val arr = o.optJSONArray("files")
            if (arr != null) for (i in 0 until arr.length()) {
                val f = arr.getJSONObject(i)
                out += RemoteFile(f.getString("id"), f.getString("name"), f.optString("createdTime", ""))
            }
            page = o.optString("nextPageToken", "").ifBlank { null }
        } while (page != null)
        return out
    }

    fun findChild(parent: String, name: String, folder: Boolean = false): RemoteFile? {
        var q = "name = '$name' and '$parent' in parents and trashed = false"
        if (folder) q += " and mimeType = '$FOLDER_MIME'"
        return list(q).firstOrNull()
    }

    fun ensureFolder(parent: String, name: String): String {
        findChild(parent, name, folder = true)?.let { return it.id }
        val meta = JSONObject().put("name", name).put("mimeType", FOLDER_MIME)
            .put("parents", org.json.JSONArray().put(parent))
        val r = JSONObject(String(call("POST", "$API/files?fields=id", meta.toString().toByteArray(), "application/json; charset=UTF-8")))
        return r.getString("id")
    }

    fun download(id: String): ByteArray = call("GET", "$API/files/$id?alt=media")

    fun downloadTo(id: String, dest: File) {
        val tmp = File(dest.parentFile, dest.name + ".part")
        tmp.writeBytes(download(id))
        tmp.renameTo(dest)
    }

    fun create(parent: String, name: String, mime: String, data: ByteArray): String {
        val boundary = "tnl" + System.nanoTime()
        val meta = JSONObject().put("name", name).put("parents", org.json.JSONArray().put(parent)).toString()
        val bos = ByteArrayOutputStream(data.size + 512)
        bos.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n".toByteArray())
        bos.write("--$boundary\r\nContent-Type: $mime\r\n\r\n".toByteArray())
        bos.write(data)
        bos.write("\r\n--$boundary--\r\n".toByteArray())
        val r = JSONObject(String(call(
            "POST", "$UPLOAD/files?uploadType=multipart&fields=id",
            bos.toByteArray(), "multipart/related; boundary=$boundary",
        )))
        return r.getString("id")
    }

    fun update(id: String, mime: String, data: ByteArray) {
        call("POST", "$UPLOAD/files/$id?uploadType=media&fields=id", data, mime, override = "PATCH")
    }

    fun trash(id: String) {
        call("POST", "$API/files/$id?fields=id", JSONObject().put("trashed", true).toString().toByteArray(),
            "application/json; charset=UTF-8", override = "PATCH")
    }
}

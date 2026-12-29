package com.aungheinmin.kashy.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

/** Lets the app see and change only the files it made itself: exports, and the readable copy of the backup. */
const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"

/** Drive answered with an error. 401 and 403 mean access was never given, has expired, or was taken back. */
class DriveException(val status: Int) : IOException("Google Drive answered HTTP $status")

/** Where backups go. */
interface DriveClient {
    /** The newest file called [name] in the app's hidden folder. */
    suspend fun read(name: String): ByteArray?

    /** Uploads [bytes] as a new hidden file, then deletes the older ones. A cut short upload leaves the old file in place. */
    suspend fun replace(name: String, bytes: ByteArray, mimeType: String)

    /** Deletes every hidden file called [name] but the newest, for when a [replace] was cut short before its deletes. */
    suspend fun deleteOlder(name: String)

    /** Makes the Google Sheet [name] in [folder] in My Drive hold [csv]. Unless [changed], only when it isn't there. */
    suspend fun writeSheet(folder: String, name: String, csv: String, changed: Boolean)
}

data class HttpRequest(val method: String, val url: String, val headers: Map<String, String>, val body: ByteArray?)

data class HttpReply(val status: Int, val body: ByteArray)

/**
 * The Drive v3 REST API, called with an access token for [DRIVE_APPDATA_SCOPE] (the hidden `appDataFolder`, by
 * name) and [DRIVE_FILE_SCOPE] (the app's own files in My Drive).
 */
class HttpDrive(
    private val accessToken: String,
    private val send: suspend (HttpRequest) -> HttpReply = ::urlConnectionSend,
) : DriveClient {
    override suspend fun read(name: String): ByteArray? {
        val id = findAll(name).firstOrNull() ?: return null
        return call("GET", "$API/files/$id?alt=media").body
    }

    override suspend fun replace(name: String, bytes: ByteArray, mimeType: String) {
        val older = findAll(name)
        upload(JSONObject().put("name", name).put("parents", JSONArray(listOf("appDataFolder"))), bytes, mimeType)
        older.forEach { delete(it) }
    }

    override suspend fun deleteOlder(name: String) {
        findAll(name).drop(1).forEach { delete(it) }
    }

    override suspend fun writeSheet(folder: String, name: String, csv: String, changed: Boolean) {
        val parent = findAll(folder, "mimeType = '$FOLDER'", "drive").firstOrNull()
            ?: idOf(call("POST", "$API/files?fields=id", JSONObject().put("name", folder).put("mimeType", FOLDER).toString().toByteArray(), JSON))
        val sheet = findAll(name, "mimeType = '$SHEET' and '$parent' in parents", "drive").firstOrNull()
        val bytes = csv.toByteArray()
        when {
            sheet == null -> upload(JSONObject().put("name", name).put("mimeType", SHEET).put("parents", JSONArray(listOf(parent))), bytes, CSV)
            changed -> call("PATCH", "$UPLOAD/files/$sheet?uploadType=media", bytes, CSV)
        }
    }

    private suspend fun delete(id: String) {
        try {
            call("DELETE", "$API/files/$id")
        } catch (e: DriveException) {
            if (e.status != 404) throw e
        }
    }

    private suspend fun upload(metadata: JSONObject, bytes: ByteArray, mimeType: String): HttpReply {
        val boundary = "kashy-" + UUID.randomUUID()
        val body = buildString {
            append("--$boundary\r\nContent-Type: $JSON\r\n\r\n")
            append(metadata.toString())
            append("\r\n--$boundary\r\nContent-Type: $mimeType\r\n\r\n")
        }.toByteArray() + bytes + "\r\n--$boundary--\r\n".toByteArray()
        return call("POST", "$UPLOAD/files?uploadType=multipart&fields=id", body, "multipart/related; boundary=$boundary")
    }

    private fun idOf(reply: HttpReply): String = try {
        JSONObject(String(reply.body)).getString("id")
    } catch (e: JSONException) {
        throw IOException("Unexpected reply from Google Drive", e)
    }

    /** Every file called [name], newest first. In the hidden folder unless [space] says otherwise. */
    private suspend fun findAll(name: String, also: String? = null, space: String = "appDataFolder"): List<String> {
        val q = URLEncoder.encode("name = '${name.replace("'", "\\'")}' and trashed = false" + also?.let { " and $it" }.orEmpty(), "UTF-8")
        val reply = call("GET", "$API/files?spaces=$space&q=$q&fields=files(id)&orderBy=modifiedTime%20desc&pageSize=100")
        return try {
            val files = JSONObject(String(reply.body)).getJSONArray("files")
            (0 until files.length()).map { files.getJSONObject(it).getString("id") }
        } catch (e: JSONException) {
            throw IOException("Unexpected reply from Google Drive", e)
        }
    }

    private suspend fun call(method: String, url: String, body: ByteArray? = null, contentType: String? = null): HttpReply {
        val headers = buildMap {
            put("Authorization", "Bearer $accessToken")
            if (contentType != null) put("Content-Type", contentType)
        }
        val reply = send(HttpRequest(method, url, headers, body))
        if (reply.status !in 200..299) throw DriveException(reply.status)
        return reply
    }

    private companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        const val JSON = "application/json; charset=UTF-8"
        const val CSV = "text/csv; charset=UTF-8"
        const val FOLDER = "application/vnd.google-apps.folder"
        const val SHEET = "application/vnd.google-apps.spreadsheet"
    }
}

private suspend fun urlConnectionSend(request: HttpRequest): HttpReply = withContext(Dispatchers.IO) {
    val connection = URL(request.url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        // HttpURLConnection refuses PATCH; Google APIs take it as a POST with this header instead.
        if (request.method == "PATCH") {
            connection.requestMethod = "POST"
            connection.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        } else {
            connection.requestMethod = request.method
        }
        request.headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
        if (request.body != null) {
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(request.body.size)
            connection.outputStream.use { it.write(request.body) }
        }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        HttpReply(status, stream?.use { it.readBytes() } ?: ByteArray(0))
    } finally {
        connection.disconnect()
    }
}

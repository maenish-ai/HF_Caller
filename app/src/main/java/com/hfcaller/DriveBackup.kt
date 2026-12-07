package com.hfcaller

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal class DriveBackup(private val accessToken: String) {
    fun upload(mode: Int, bytes: ByteArray) {
        val metadata = JSONObject().put("name", fileName(mode))
            .put("parents", org.json.JSONArray().put("appDataFolder"))
            .toString().toByteArray(Charsets.UTF_8)
        val upload = request("/upload/drive/v3/files?uploadType=resumable&fields=id", "POST") {
            it.doOutput = true
            it.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            it.setRequestProperty("X-Upload-Content-Type", "application/octet-stream")
            it.setRequestProperty("X-Upload-Content-Length", bytes.size.toString())
            it.setFixedLengthStreamingMode(metadata.size)
            it.outputStream.use { output -> output.write(metadata) }
            check(it.responseCode == 200)
            URL(requireNotNull(it.getHeaderField("Location"))).also { location ->
                require(location.protocol == "https" && location.host == "www.googleapis.com")
                require(location.userInfo == null && (location.port == -1 || location.port == 443))
            }
        }
        request(upload.file, "PUT") {
            it.doOutput = true
            it.setRequestProperty("Content-Type", "application/octet-stream")
            it.setFixedLengthStreamingMode(bytes.size)
            it.outputStream.use { output -> output.write(bytes) }
            check(it.responseCode in 200..201)
        }
    }

    fun restore(mode: Int, consume: (java.io.InputStream) -> Unit) {
        val id = list(fileName(mode)).firstOrNull() ?: error("No backup")
        request("/drive/v3/files/${encode(id)}?alt=media", "GET") { connection ->
            connection.inputStream.use(consume)
        }
    }

    private fun list(name: String): List<String> {
        val query = encode("name = '$name' and trashed = false")
        return request("/drive/v3/files?spaces=appDataFolder&q=$query&orderBy=createdTime%20desc&fields=files(id)&pageSize=100", "GET") {
            val files = JSONObject(it.inputStream.bufferedReader().use { reader -> reader.readText() }).getJSONArray("files")
            List(files.length()) { index -> files.getJSONObject(index).getString("id") }
        }
    }

    private fun <T> request(path: String, method: String, operation: (HttpURLConnection) -> T): T {
        val connection = URL("https://www.googleapis.com$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 25_000
            connection.setRequestProperty("Authorization", "Bearer $accessToken")
            return operation(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun fileName(mode: Int) = "HF_Caller-$mode.hfc"
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

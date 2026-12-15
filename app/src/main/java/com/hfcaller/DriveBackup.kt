package com.hfcaller

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal class DriveBackup(private val accessToken: String) {
    fun upload(mode: Int, bytes: ByteArray) =
        java.io.ByteArrayInputStream(bytes).use{upload(mode,bytes.size.toLong(),it)}

    fun upload(mode:Int,length:Long,source:java.io.InputStream) {
        require(mode in 1..3 && length in 48L..ChatBackupEnvelope.MAX_ENCRYPTED_BYTES.toLong())
        val metadata = JSONObject().put("name", fileName(mode))
            .put("parents", org.json.JSONArray().put("appDataFolder"))
            .toString().toByteArray(Charsets.UTF_8)
        val upload = request("/upload/drive/v3/files?uploadType=resumable&fields=id", "POST") {
            it.doOutput = true
            it.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            it.setRequestProperty("X-Upload-Content-Type", "application/octet-stream")
            it.setRequestProperty("X-Upload-Content-Length", length.toString())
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
            it.setFixedLengthStreamingMode(length)
            it.outputStream.use { output ->
                val buffer=ByteArray(8192)
                var remaining=length
                while(remaining>0) {
                    val count=source.read(buffer,0,minOf(buffer.size.toLong(),remaining).toInt())
                    require(count>0)
                    output.write(buffer,0,count)
                    remaining-=count
                }
                require(source.read()==-1)
            }
            check(it.responseCode in 200..201)
        }
    }

    fun restore(mode: Int, consume: (java.io.InputStream) -> Unit) {
        require(mode in 1..3)
        val id = list(fileName(mode)).firstOrNull() ?: error("No backup")
        request("/drive/v3/files/${encode(id)}?alt=media", "GET") { connection ->
            check(connection.responseCode == 200)
            val length = connection.contentLengthLong
            require(length == -1L || length in 48L..ChatBackupEnvelope.MAX_ENCRYPTED_BYTES.toLong())
            connection.inputStream.use(consume)
        }
    }

    private fun list(name: String): List<String> {
        val query = encode("name = '$name' and trashed = false")
        return request("/drive/v3/files?spaces=appDataFolder&q=$query&orderBy=createdTime%20desc&fields=files(id)&pageSize=100", "GET") {
            check(it.responseCode == 200)
            val response = it.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(count > 0 && count <= 128 * 1024 - output.size())
                    output.write(buffer, 0, count)
                }
                output.toString("UTF-8")
            }
            val files = JSONObject(response).getJSONArray("files")
            require(files.length() <= 100)
            List(files.length()) { index ->
                files.getJSONObject(index).getString("id").also { id ->
                    require(id.matches(Regex("[A-Za-z0-9_-]{1,512}")))
                }
            }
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

package com.hfcaller

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal class DriveBackup(private val accessToken: String) {
    init {
        // RFC 6750 bearer credentials must not contain whitespace or header controls.
        require(accessToken.length in 1..8192 &&
            accessToken.matches(Regex("[A-Za-z0-9._~+/-]+=*"))) { "Invalid OAuth access token" }
    }

    fun upload(mode: Int, bytes: ByteArray) =
        java.io.ByteArrayInputStream(bytes).use{upload(mode,bytes.size.toLong(),it)}

    fun upload(mode:Int,length:Long,source:java.io.InputStream)=
        upload(DriveBackupTarget.chat(mode),length,source)

    fun upload(target:DriveBackupTarget,length:Long,source:java.io.InputStream) {
        target.checkLength(length)
        val metadata = JSONObject().put("name", target.fileName)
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
            DriveLocationPolicy.uploadPath(requireNotNull(it.getHeaderField("Location")))
        }
        request(upload, "PUT") {
            it.doOutput = true
            it.setRequestProperty("Content-Type", "application/octet-stream")
            it.setFixedLengthStreamingMode(length)
            it.outputStream.use { output ->
                BackupExport.copyExact(source,output,length)
            }
            check(it.responseCode in 200..201)
        }
    }

    fun restore(mode:Int,consume:(java.io.InputStream)->Unit)=
        restore(DriveBackupTarget.chat(mode),consume)

    fun restore(target:DriveBackupTarget,consume:(java.io.InputStream)->Unit) {
        val id = list(target.fileName).firstOrNull() ?: error("No backup")
        request("/drive/v3/files/${encode(id)}?alt=media", "GET") { connection ->
            check(connection.responseCode == 200)
            val length = connection.contentLengthLong
            if(length!=-1L)target.checkLength(length)
            DriveDownloadInput(connection.inputStream,target.maximum,length).use{input->
                consume(input)
                check(input.verifiedEnd){"Backup parser did not verify complete download"}
            }
        }
    }

    private fun list(name: String): List<String> {
        val query = encode("name = '$name' and trashed = false")
        return request("/drive/v3/files?spaces=appDataFolder&q=$query&orderBy=createdTime%20desc&fields=files(id,name)&pageSize=100", "GET") {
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
                val file=files.getJSONObject(index)
                require(file.getString("name")==name)
                file.getString("id").also { id -> require(DriveLocationPolicy.validId(id)) }
            }.also{require(it.distinct().size==it.size)}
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
            connection.setRequestProperty("Accept-Encoding","identity")
            return operation(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

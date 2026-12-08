package com.hfcaller

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

internal data class SmsChallenge(
    val id: String,
    val phoneNumber: String,
    val expiresAtMillis: Long,
    val resendAfterMillis: Long
)

internal data class PhoneSession(
    val phoneNumber: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMillis: Long
)

internal class PhoneServiceException(message: String, val httpStatus: Int? = null) : IOException(message)

/** HTTPS-only adapter for account verification and selected-number directory lookup. */
internal class PhoneServiceClient(baseUrl: String) {
    private val root: String

    init {
        val uri = URI(baseUrl.trim().trimEnd('/'))
        require(uri.scheme?.equals("https", ignoreCase = true) == true)
        require(!uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null)
        root = uri.toASCIIString()
    }

    suspend fun startSmsVerification(phoneNumber: String): SmsChallenge {
        requireE164(phoneNumber)
        val response = post(
            "/v1/phone/verification/start",
            JSONObject().put("phoneNumber", phoneNumber)
        )
        val id = response.getString("challengeId")
        require(id.length in 8..256 && id.matches(Regex("[A-Za-z0-9._~-]+")))
        val now = System.currentTimeMillis()
        val expires = response.getLong("expiresInSeconds")
        val resend = response.getLong("resendAfterSeconds")
        require(expires in 60..900 && resend in 30..300 && resend <= expires)
        return SmsChallenge(id, phoneNumber, now + expires * 1000, now + resend * 1000)
    }

    suspend fun verifySms(challenge: SmsChallenge, code: String, displayName: String): PhoneSession {
        require(challenge.id.length in 8..256 && challenge.id.matches(Regex("[A-Za-z0-9._~-]+")))
        requireE164(challenge.phoneNumber)
        require(SmsChallengePolicy.canVerify(challenge))
        require(code.matches(Regex("[0-9]{4,8}")))
        require(displayName.isNotBlank() && displayName.trim().length <= 100)
        val response = post(
            "/v1/phone/verification/confirm",
            JSONObject()
                .put("challengeId", challenge.id)
                .put("code", code)
                .put("displayName", displayName.trim())
        )
        val session = readSession(response)
        require(session.phoneNumber == challenge.phoneNumber)
        return session
    }

    suspend fun refreshSession(refreshToken: String): PhoneSession {
        require(refreshToken.length in 20..4096)
        return readSession(
            post("/v1/session/refresh", JSONObject().put("refreshToken", refreshToken))
        )
    }

    suspend fun lookupPeers(accessToken: String, phoneNumbers: Collection<String>): List<Peer> {
        require(accessToken.length in 20..4096)
        val requested = DirectoryLookupPolicy.validate(phoneNumbers)
        val response = post(
            "/v1/directory/lookup",
            JSONObject().put("phoneNumbers", JSONArray(requested)),
            accessToken
        )
        val matches = response.optJSONArray("matches")
            ?: throw PhoneServiceException("استجابة خدمة الحسابات غير صالحة.")
        require(matches.length() <= requested.size)
        val seen = mutableSetOf<String>()
        return buildList {
            for (index in 0 until matches.length()) {
                val item = matches.getJSONObject(index)
                val number = item.getString("phoneNumber")
                require(number in requested && seen.add(number))
                requireE164(number)
                val name = item.optString("displayName", number)
                    .filterNot { Character.isISOControl(it) }
                    .trim()
                    .take(100)
                    .ifBlank { number }
                val host = Peer.validatedHost(item.getString("host"))
                val pin = item.getString("publicKeySha256").lowercase()
                require(pin.matches(Regex("[0-9a-f]{64}")))
                add(Peer(name, number, host, pin))
            }
        }
    }

    private fun readSession(response: JSONObject): PhoneSession {
        val number = response.getString("phoneNumber")
        requireE164(number)
        val access = response.getString("accessToken")
        val refresh = response.getString("refreshToken")
        require(access.length in 20..4096 && refresh.length in 20..4096 && access != refresh)
        val lifetime = response.getLong("expiresInSeconds")
        require(lifetime in 60..86_400)
        return PhoneSession(number, access, refresh, System.currentTimeMillis() + lifetime * 1000)
            .also { require(PhoneSessionPolicy.isValid(it)) }
    }

    private suspend fun post(path: String, body: JSONObject, bearer: String? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val connection = URL(root + path).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 12_000
                connection.readTimeout = 20_000
                connection.useCaches = false
                connection.doOutput = true
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.setRequestProperty("User-Agent", "HF_Caller")
                if (bearer != null) connection.setRequestProperty("Authorization", "Bearer " + bearer)
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                try {
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                } finally {
                    bytes.fill(0)
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    throw PhoneServiceException("خدمة الحسابات رفضت الطلب (HTTP " + status + ").", status)
                }
                val response = connection.inputStream.use(::readLimited)
                if (response.isEmpty()) throw PhoneServiceException("استجابة خدمة الحسابات فارغة.")
                JSONObject(String(response, Charsets.UTF_8))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: PhoneServiceException) {
                throw failure
            } catch (_: Exception) {
                throw PhoneServiceException("تعذّر الاتصال الآمن بخدمة الحسابات.")
            } finally {
                connection.disconnect()
            }
        }

    private fun readLimited(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_RESPONSE_BYTES) {
                throw PhoneServiceException("استجابة خدمة الحسابات أكبر من الحد المسموح.")
            }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun requireE164(number: String) {
        require(number.matches(Regex("^\\+[1-9][0-9]{7,14}$")))
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 64 * 1024

        fun configured(): PhoneServiceClient? {
            val url = BuildConfig.PHONE_SERVICE_BASE_URL.trim()
            if (url.isBlank()) return null
            return runCatching { PhoneServiceClient(url) }.getOrNull()
        }
    }
}

internal object SessionRefreshPolicy {
    fun shouldRevokeSession(httpStatus: Int?): Boolean = httpStatus == 401 || httpStatus == 403
}

internal object PhoneSessionPolicy {
    fun isValid(session: PhoneSession): Boolean =
        session.phoneNumber.matches(Regex("^\\+[1-9][0-9]{7,14}$")) &&
            session.accessToken.length in 20..4096 &&
            session.refreshToken.length in 20..4096 &&
            session.accessToken != session.refreshToken &&
            session.expiresAtMillis > 0
}

internal object SmsChallengePolicy {
    fun canVerify(challenge: SmsChallenge, nowMillis: Long = System.currentTimeMillis()): Boolean =
        nowMillis < challenge.expiresAtMillis

    fun canResend(challenge: SmsChallenge, nowMillis: Long = System.currentTimeMillis()): Boolean =
        nowMillis >= challenge.resendAfterMillis
}

internal object DirectoryLookupPolicy {
    const val MAX_NUMBERS_PER_REQUEST = 10
    private const val MAX_INPUT_ENTRIES = 100

    fun validate(phoneNumbers: Collection<String>): List<String> {
        require(phoneNumbers.isNotEmpty() && phoneNumbers.size <= MAX_INPUT_ENTRIES)
        val values = phoneNumbers.asSequence().map { it.trim() }.distinct().toList()
        require(values.size <= MAX_NUMBERS_PER_REQUEST)
        require(values.all { it.matches(Regex("^\\+[1-9][0-9]{7,14}$")) })
        return values
    }
}

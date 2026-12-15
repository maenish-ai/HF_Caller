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
import java.util.Base64

internal data class SmsChallenge(
    val id: String,
    val phoneNumber: String,
    val expiresAtMillis: Long,
    val resendAfterMillis: Long
) {
    override fun toString() = "SmsChallenge([redacted])"
}

internal data class PhoneSession(
    val phoneNumber: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMillis: Long
) {
    override fun toString() = "PhoneSession([redacted])"
}

internal sealed interface VerificationResult {
    data class Active(val session: PhoneSession) : VerificationResult
    data class Pending(val phoneNumber: String) : VerificationResult
}

internal data class DevicePublicationReceipt(
    val deviceId: String,
    val host: String,
    val expiresAtMillis: Long
)

internal data class DevicePublicationRequest(
    val deviceId: String,
    val displayName: String,
    val host: String,
    val port: Int,
    val publicKeySha256: String
)

internal class PhoneServiceException(message: String, val httpStatus: Int? = null) : IOException(message)

/** HTTPS-only adapter for account verification, selected-number lookup and device publication. */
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

    suspend fun verifySms(challenge: SmsChallenge, code: String, displayName: String,
                          invitation: String? = null): VerificationResult {
        require(challenge.id.length in 8..256 && challenge.id.matches(Regex("[A-Za-z0-9._~-]+")))
        requireE164(challenge.phoneNumber)
        require(SmsChallengePolicy.canVerify(challenge))
        require(code.matches(Regex("[0-9]{6}")))
        require(InvitationPolicy.isValid(invitation))
        require(displayName.isNotBlank() && displayName.trim().length <= 100)
        val request = JSONObject()
            .put("challengeId", challenge.id)
            .put("code", code)
            .put("displayName", displayName.trim())
        if (invitation != null) request.put("invitation", invitation)
        val response = post("/v1/phone/verification/confirm", request)
        if (response.optString("state") == "pending") {
            require(response.getString("phoneNumber") == challenge.phoneNumber)
            require(!response.has("accessToken") && !response.has("refreshToken"))
            return VerificationResult.Pending(challenge.phoneNumber)
        }
        val session = readSession(response)
        require(session.phoneNumber == challenge.phoneNumber)
        return VerificationResult.Active(session)
    }

    suspend fun refreshSession(refreshToken: String, phoneNumber: String): PhoneSession {
        require(refreshToken.length in 20..4096)
        requireE164(phoneNumber)
        return readSession(
            post("/v1/session/refresh", JSONObject().put("refreshToken", refreshToken)
                .put("phoneNumber", phoneNumber))
        ).also { require(it.phoneNumber == phoneNumber) }
    }

    suspend fun logout(accessToken:String) {
        require(accessToken.length in 20..4096)
        post("/v1/session/logout",JSONObject(),accessToken,expectNoContent=true)
    }

    private fun readProfile(response: JSONObject, allowLegacyName: Boolean = false): AccountProfile {
        val name = response.get("displayName")
        val visible = response.get("discoverable")
        val revision = response.get("revision")
        require(name is String && visible is Boolean && (revision is Int || revision is Long))
        val avatar=if(response.has("avatar"))response.get("avatar")else "initials"
        require(avatar is String)
        return AccountProfile(name, visible, (revision as Number).toLong(),avatar).also {
            if (allowLegacyName) AccountProfilePolicy.validateEnvelope(it) else AccountProfilePolicy.validate(it)
        }
    }

    suspend fun ownProfile(accessToken: String): AccountProfile =
        readProfile(post("/v1/profile/me", JSONObject(), accessToken), allowLegacyName = true)

    suspend fun updateProfile(accessToken: String, profile: AccountProfile,avatarChanged:Boolean=false): AccountProfile {
        AccountProfilePolicy.validate(profile)
        val body=JSONObject().put("displayName",profile.displayName)
            .put("discoverable",profile.discoverable).put("expectedRevision",profile.revision)
        if(avatarChanged)body.put("avatar",profile.avatar)
        val updated=readProfile(post("/v1/profile/update",body,accessToken))
        require(updated.displayName == profile.displayName && updated.discoverable == profile.discoverable && updated.avatar==profile.avatar &&
            updated.revision in profile.revision..(profile.revision + 1))
        return updated
    }

    suspend fun revokeOtherSessions(accessToken: String) {
        post("/v1/profile/revoke-other-sessions", JSONObject(), accessToken, expectNoContent = true)
    }

    suspend fun ownSessions(accessToken: String, after: String = ""): AccountSessionPage {
        require(accessToken.length in 20..4096)
        require(after.isEmpty() || AccountSessionInventoryPolicy.validId(after))
        val response = post("/v1/profile/sessions/list", JSONObject().put("after", after)
            .put("limit", AccountSessionInventoryPolicy.PAGE_SIZE), accessToken)
        require(response.has("nextAfter"))
        val rows = response.getJSONArray("sessions")
        require(rows.length() <= AccountSessionInventoryPolicy.PAGE_SIZE)
        val sessions = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            val id = row.get("sessionId")
            val current = row.get("current")
            val access = row.get("accessExpiresInSeconds")
            val refresh = row.get("refreshExpiresInSeconds")
            require(id is String && current is Boolean && (access is Int || access is Long)
                && (refresh is Int || refresh is Long))
            AccountSession(id, current, (access as Number).toLong(), (refresh as Number).toLong())
        }
        val next = if (response.isNull("nextAfter")) null else response.get("nextAfter")
        require(next == null || next is String)
        return AccountSessionInventoryPolicy.validate(after, AccountSessionPage(sessions, next as String?))
    }

    suspend fun revokeSession(accessToken: String, session: AccountSession) {
        require(accessToken.length in 20..4096 && AccountSessionInventoryPolicy.canRevoke(session))
        post("/v1/profile/sessions/revoke", JSONObject().put("sessionId", session.id),
            accessToken, expectNoContent = true)
    }

    suspend fun ownDevices(accessToken:String):List<AccountDevice> {
        require(accessToken.length in 20..4096)
        val rows=post("/v1/devices/list",JSONObject(),accessToken).getJSONArray("devices")
        require(rows.length()<=5)
        return (0 until rows.length()).map { index ->
            val row=rows.getJSONObject(index)
            AccountDevice(row.getString("deviceId"),row.getBoolean("published"),row.getLong("expiresInSeconds"))
                .also { DeviceAccountPolicy.validate(it) }
        }.also { devices -> require(devices.map{it.pin}==devices.map{it.pin}.sorted().distinct()) }
    }

    suspend fun revokeDevice(accessToken:String,pin:String) {
        require(accessToken.length in 20..4096)
        DevicePublicationPolicy.requireDeviceId(pin)
        post("/v1/devices/remove",JSONObject().put("deviceId",pin),accessToken,expectNoContent=true)
    }

    suspend fun membershipRole(accessToken: String): AdminIdentity {
        val result = post("/v1/admin/me", JSONObject(), accessToken)
        return AdminPolicy.identity(result.getString("memberId"), result.getString("role"))
    }

    suspend fun issueMembershipInvitation(accessToken: String): String {
        val result = post("/v1/admin/invitations", JSONObject().put("ttlSeconds", 3600), accessToken)
        val invitation = result.getString("invitation")
        require(InvitationPolicy.isValid(invitation) && result.getLong("expiresInSeconds") == 3600L)
        return invitation
    }

    suspend fun adminMembers(accessToken: String, state: String, after: String): AdminMemberPage {
        require(state in AdminPolicy.states)
        require(after.isEmpty() || AdminPolicy.validId(after))
        val result = post("/v1/admin/members/list",
            JSONObject().put("state", state).put("after", after).put("limit", 20), accessToken)
        val rows = result.getJSONArray("members")
        require(rows.length() <= 20)
        val members = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            AdminPolicy.member(row.getString("memberId"), row.getString("displayName"),
                row.getString("state"), row.getString("role"), state)
        }
        val ids = members.map { it.id }
        require(ids == ids.sorted().distinct() && ids.all { it > after })
        val next = if (result.isNull("nextAfter")) null else result.getString("nextAfter")
        require(next == null || (members.isNotEmpty() && next == members.last().id))
        return AdminMemberPage(members, next)
    }

    suspend fun changeMembership(accessToken: String, memberId: String, action: String) {
        require(AdminPolicy.validId(memberId) && action in AdminPolicy.actions)
        post("/v1/admin/members/action", JSONObject().put("memberId", memberId).put("action", action),
            accessToken, expectNoContent = true)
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
                val host = DevicePublicationPolicy.validateHost(item.getString("host"))
                val pin = item.getString("publicKeySha256").lowercase()
                require(pin.matches(Regex("[0-9a-f]{64}")))
                add(Peer(name, number, host, pin))
            }
        }
    }

    /** Prove possession before explicit publication. No endpoint is published by registration. */
    suspend fun registerDevice(accessToken: String, identity: PeerIdentity) = withContext(Dispatchers.IO) {
        require(accessToken.length in 20..4096)
        val spki = identity.registrationPublicKey()
        val encoded = DeviceRegistrationPolicy.encode(spki)
        val started = android.os.SystemClock.elapsedRealtime()
        val response = post(
            "/v1/devices/registration/start",
            JSONObject().put("publicKeySpki", encoded), accessToken
        )
        val challenge = DeviceRegistrationPolicy.challenge(
            response.getString("deviceId"), identity.pin, response.getString("challenge"),
            response.getLong("expiresInSeconds")
        )
        require(android.os.SystemClock.elapsedRealtime() - started < response.getLong("expiresInSeconds") * 1000)
        val signature = identity.signRegistrationChallenge(challenge)
        val confirmed = post(
            "/v1/devices/registration/confirm",
            JSONObject().put("publicKeySpki", encoded).put("signature", DeviceRegistrationPolicy.encode(signature)),
            accessToken
        )
        require(confirmed.getString("deviceId") == identity.pin && confirmed.getBoolean("registered"))
    }

    suspend fun publishDevice(
        accessToken: String,
        deviceId: String,
        displayName: String,
        host: String
    ): DevicePublicationReceipt {
        require(accessToken.length in 20..4096)
        val request = DevicePublicationPolicy.buildRequest(deviceId, displayName, host)
        val body = JSONObject()
            .put("deviceId", request.deviceId)
            .put("displayName", request.displayName)
            .put("host", request.host)
            .put("port", request.port)
            .put("publicKeySha256", request.publicKeySha256)
        val response = post("/v1/devices/publish", body, accessToken)
        return DevicePublicationPolicy.readReceipt(
            response.getString("deviceId"),
            response.getBoolean("published"),
            response.getLong("expiresInSeconds"),
            deviceId,
            request.host
        )
    }

    suspend fun unpublishDevice(accessToken: String, deviceId: String) {
        require(accessToken.length in 20..4096)
        DevicePublicationPolicy.requireDeviceId(deviceId)
        delete("/v1/devices/" + deviceId, accessToken)
    }

    private suspend fun delete(path: String, bearer: String) = withContext(Dispatchers.IO) {
        val connection = URL(root + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "DELETE"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 20_000
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer " + bearer)
            val status = connection.responseCode
            if (status !in 200..299) {
                throw PhoneServiceException("خدمة الحسابات رفضت الطلب (HTTP " + status + ").", status)
            }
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

    private fun readSession(response: JSONObject): PhoneSession {
        val number = response.getString("phoneNumber")
        requireE164(number)
        val access = response.getString("accessToken")
        val refresh = response.getString("refreshToken")
        require(access.length in 20..4096 && refresh.length in 20..4096 && access != refresh)
        val lifetime = response.getLong("expiresInSeconds")
        require(lifetime in 1..86_400)
        return PhoneSession(number, access, refresh, System.currentTimeMillis() + lifetime * 1000)
            .also { require(PhoneSessionPolicy.isValid(it)) }
    }

    private suspend fun post(path: String, body: JSONObject, bearer: String? = null,
                             expectNoContent: Boolean = false): JSONObject =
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
                if (expectNoContent) {
                    if (status != 204) throw PhoneServiceException("استجابة غير متوقعة.", status)
                    return@withContext JSONObject()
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

internal object InvitationPolicy {
    fun isValid(invitation: String?): Boolean =
        invitation == null || invitation.matches(Regex("[A-Za-z0-9_-]{43}"))
}

internal object SessionRefreshPolicy {
    fun waitMillis(expiresAtMillis: Long, nowMillis: Long, windowMillis: Long): Long {
        val remaining = (expiresAtMillis - nowMillis).coerceAtLeast(0L)
        return when {
            remaining == 0L -> 0L
            remaining > windowMillis -> remaining - windowMillis
            else -> remaining.coerceAtMost((remaining / 2).coerceAtLeast(1_000L))
        }
    }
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

internal object DeviceRegistrationPolicy {
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun encode(bytes: ByteArray): String {
        require(bytes.size in 1..4096)
        return encoder.encodeToString(bytes)
    }

    fun challenge(deviceId: String, ownPin: String, value: String, expiresInSeconds: Long): ByteArray {
        DevicePublicationPolicy.requireDeviceId(ownPin)
        require(deviceId == ownPin && expiresInSeconds in 1..120)
        require(value.length in 1..256 && value.matches(Regex("[A-Za-z0-9_-]+")))
        val bytes = decoder.decode(value)
        require(encode(bytes) == value)
        val prefix = "HF_Caller device registration v1\u0000".toByteArray(Charsets.UTF_8)
        val digest = ownPin.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val expected = prefix + digest
        require(bytes.size == expected.size + 32)
        require(java.security.MessageDigest.isEqual(bytes.copyOfRange(0, expected.size), expected))
        return bytes
    }
}

internal object DevicePublicationPolicy {
    private val deviceIdPattern = Regex("[0-9a-f]{64}")

    fun requireDeviceId(deviceId: String) {
        require(deviceIdPattern.matches(deviceId))
    }

    fun validateHost(input: String): String {
        val host = input.trim().removeSurrounding("[", "]").trimEnd('.').lowercase()
        require(host.isNotBlank() && host.length <= 253 && '%' !in host)

        if (':' in host) {
            val groups = parseIpv6Groups(host) ?: throw IllegalArgumentException("Invalid IPv6 host.")
            require(groups.any { it != 0 })
            require(!(groups.take(7).all { it == 0 } && groups[7] == 1))
            require(groups[0] !in 0xfe80..0xfebf)
            require(groups[0] !in 0xff00..0xffff)
            require(!(groups.take(5).all { it == 0 } && groups[5] == 0xffff))
            require(groups.take(6).any { it != 0 })
            return host
        }

        if (host.matches(Regex("[0-9.]+"))) {
            val octets = host.split('.')
            require(octets.size == 4)
            val values = octets.map { part ->
                require(part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' })
                require(part == "0" || !part.startsWith('0'))
                part.toInt().also { require(it in 0..255) }
            }
            require(values[0] != 0 && values[0] != 127 && values[0] !in 224..255)
            require(!(values[0] == 169 && values[1] == 254))
            return host
        }

        require(host != "localhost" && !host.endsWith(".localhost"))
        val labels = host.split('.')
        require(labels.all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                (label.first() in 'a'..'z' || label.first() in '0'..'9') &&
                (label.last() in 'a'..'z' || label.last() in '0'..'9') &&
                label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
        })
        return host
    }

    private fun parseIpv6Groups(host: String): List<Int>? {
        if (!host.matches(Regex("[0-9a-f:]+")) || host.count { it == ':' } < 2) return null
        val compression = host.indexOf("::")
        if (compression >= 0 && compression != host.lastIndexOf("::")) return null
        val leftText = if (compression >= 0) host.substring(0, compression) else host
        val rightText = if (compression >= 0) host.substring(compression + 2) else ""
        val left = if (leftText.isEmpty()) emptyList() else leftText.split(':')
        val right = if (rightText.isEmpty()) emptyList() else rightText.split(':')
        if (left.any { it.isEmpty() } || right.any { it.isEmpty() }) return null
        val missing = if (compression >= 0) 8 - left.size - right.size else 0
        if (compression >= 0 && missing < 1) return null
        val segments = if (compression >= 0) left + List(missing) { "0" } + right else left
        if (segments.size != 8 || segments.any { it.length !in 1..4 }) return null
        return segments.map { it.toIntOrNull(16) ?: return null }
    }

    fun buildRequest(deviceId: String, displayName: String, host: String): DevicePublicationRequest {
        requireDeviceId(deviceId)
        val safeName = displayName.filterNot { it.code < 0x20 || it.code in 0x7f..0x9f }.trim().take(100)
        require(safeName.isNotBlank())
        val safeHost = validateHost(host)
        return DevicePublicationRequest(
            deviceId = deviceId,
            displayName = safeName,
            host = safeHost,
            port = CALLER_PORT,
            publicKeySha256 = deviceId
        )
    }

    fun readReceipt(
        responseDeviceId: String,
        published: Boolean,
        expiresInSeconds: Long,
        expectedDeviceId: String,
        host: String,
        nowMillis: Long = System.currentTimeMillis()
    ): DevicePublicationReceipt {
        requireDeviceId(expectedDeviceId)
        val safeHost = validateHost(host)
        require(responseDeviceId == expectedDeviceId)
        require(published)
        require(expiresInSeconds in 60..86_400)
        return DevicePublicationReceipt(
            expectedDeviceId,
            safeHost,
            nowMillis + expiresInSeconds * 1000
        )
    }
}

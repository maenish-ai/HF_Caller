package com.hfcaller

import java.util.Base64

/** Manual signed group invitation/update shared only through an explicit user action. */
internal object GroupInvitationCode {
    private const val PREFIX = "HFG1:"
    const val MAX_CODE = 11000
    fun encode(envelope: ByteArray): String {
        require(envelope.size in 1..GroupRosterCodec.MAX_ENVELOPE)
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(envelope)
    }
    fun decode(code: String): ByteArray {
        require(code.length in PREFIX.length+1..MAX_CODE && code.startsWith(PREFIX))
        val body = code.substring(PREFIX.length)
        require(body.matches(Regex("[A-Za-z0-9_-]+")))
        return Base64.getUrlDecoder().decode(body).also {
            require(encode(it) == code)
        }
    }
}

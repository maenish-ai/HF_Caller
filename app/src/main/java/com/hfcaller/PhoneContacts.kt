package com.hfcaller

import android.content.ContentResolver
import android.provider.ContactsContract.CommonDataKinds.Phone
import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil

internal data class PhoneContact(val name: String, val number: String)

internal object PhoneContacts {
    private val numbers = PhoneNumberUtil.getInstance()

    fun canonicalNumber(input: String, region: String = "ZZ"): String? {
        val parsed = try {
            numbers.parse(input.trim(), region)
        } catch (_: NumberParseException) {
            return null
        }
        if (!numbers.isValidNumber(parsed)) return null
        return numbers.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
    }

    fun read(resolver: ContentResolver, ownNumber: String): List<PhoneContact> {
        val region = numbers.getRegionCodeForNumber(numbers.parse(ownNumber, "ZZ")) ?: "ZZ"
        val projection = arrayOf(Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER)
        return resolver.query(
            Phone.CONTENT_URI,
            projection,
            null,
            null,
            Phone.DISPLAY_NAME_PRIMARY
        )?.use { cursor ->
            buildList {
                val seen = mutableSetOf(ownNumber)
                while (cursor.moveToNext()) {
                    val number = canonicalNumber(cursor.getString(1).orEmpty(), region)
                    if (number != null && seen.add(number)) {
                        add(PhoneContact(cursor.getString(0).orEmpty().ifBlank { number }, number))
                    }
                }
            }
        }.orEmpty()
    }
}

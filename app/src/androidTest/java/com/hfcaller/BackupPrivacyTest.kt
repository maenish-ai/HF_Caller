package com.hfcaller

import android.content.pm.ApplicationInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

@RunWith(AndroidJUnit4::class)
class BackupPrivacyTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val domains = setOf("root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref")

    @Test fun systemBackupAndCleartextAreDisabled() {
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        assertFalse(android.security.NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted)
    }

    @Test fun legacyBackupExcludesEveryStorageDomain() {
        assertEquals(mapOf("full-backup-content" to domains), exclusions(R.xml.full_backup_rules))
    }

    @Test fun modernBackupAndDeviceTransferExcludeEveryStorageDomain() {
        assertEquals(mapOf("cloud-backup" to domains, "device-transfer" to domains),
            exclusions(R.xml.data_extraction_rules))
    }

    private fun exclusions(resource: Int): Map<String, Set<String>> {
        val result = mutableMapOf<String, MutableSet<String>>()
        var parent = ""
        context.resources.getXml(resource).use { parser ->
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "full-backup-content", "cloud-backup", "device-transfer" -> {
                            parent = parser.name
                            result.getOrPut(parent) { mutableSetOf() }
                        }
                        "include" -> throw AssertionError("System backup must not include app data")
                        "exclude" -> {
                            assertTrue(parent.isNotEmpty())
                            assertEquals(".", parser.getAttributeValue(null, "path"))
                            val domain = requireNotNull(parser.getAttributeValue(null, "domain"))
                            assertTrue(result.getValue(parent).add(domain))
                        }
                    }
                } else if (event == XmlPullParser.END_TAG && parser.name == parent) {
                    parent = ""
                }
                event = parser.next()
            }
        }
        return result
    }
}

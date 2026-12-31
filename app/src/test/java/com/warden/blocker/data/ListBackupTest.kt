package com.warden.blocker.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ListBackupTest {
    private val app = BlockedItem(
        type = BlockType.APP, value = "example.video", label = "Video 🎬",
        interceptMode = InterceptMode.PAUSE, pauseSeconds = 20, customPrompt = "Why?\nBreathe.",
        openLimitPerDay = 3, dailyLimitMinutes = 15, cooldownMinutes = 10,
        activeFrom = 1798732800000L, activeUntil = 1798819200000L, alwaysBlocked = true,
    )
    private val site = BlockedItem(type = BlockType.WEBSITE, value = "example.org", label = "example.org", enabled = false)
    private val weekly = Schedule(name = "Night", daysMask = 31, startMinute = 1320, endMinute = 360,
        validFromDay = 20500, validUntilDay = 20600)
    private val once = Schedule(name = "Exam", enabled = false, daysMask = 0, startMinute = 0, endMinute = 0,
        onceStartAt = 1798732800000L, onceEndAt = 1798819200000L)
    private val list = ListBackup(listOf(app, site), listOf(weekly, once), true, false, true, true, setOf(site.value))

    @Test fun roundTripPreservesTimingModesAndPreferences() {
        assertEquals(list, ListBackup.decode(list.encode().inputStream()))
    }

    @Test fun migrationFromAnUnfixedListKeepsIndividualFlags() {
        val old = list.copy(fixed = false)
        val restored = ListBackup.decode(old.encode().inputStream())
        assertFalse(restored.fixed)
        assertTrue(restored.items.first().alwaysBlocked)
        assertFalse(restored.items.last().alwaysBlocked)
    }

    @Test fun preserveWebsitePauseMetadataEvenThoughEnforcementIsHard() {
        val saved = list.copy(items = listOf(site.copy(interceptMode = InterceptMode.PAUSE)))
        assertEquals(saved, ListBackup.decode(saved.encode().inputStream()))
    }

    @Test fun neverCopyLocalIdentifiersOrHistory() {
        val saved = list.copy(items = listOf(app.copy(id = 123, createdAt = 456), site),
            schedules = listOf(weekly.copy(id = 567), once))
        assertEquals(list, ListBackup.decode(saved.encode().inputStream()))
    }

    private fun reject(edit: (JSONObject) -> Unit) {
        val root = JSONObject(list.encode().decodeToString())
        edit(root)
        assertThrows(Exception::class.java) { ListBackup.decode(root.toString().byteInputStream()) }
    }

    @Test fun rejectUnexpectedVersionsAndNonPortableFields() {
        reject { it.put("format", "unknown") }
        reject { it.put("masterEnabled", true) }
        reject { it.put("fixed", "false") }
        reject { it.remove("alwaysOn") }
        reject { it.getJSONArray("items").getJSONObject(0).put("id", 1) }
    }

    @Test fun rejectInvalidTargetsOrLimitsAndDuplicateEntries() {
        reject { it.getJSONArray("items").getJSONObject(0).put("minutes", -1) }
        reject { it.getJSONArray("items").getJSONObject(0).put("value", "") }
        reject { it.getJSONArray("items").getJSONObject(1).put("value", "https://example.org") }
        reject { it.getJSONArray("items").getJSONObject(0).put("until", 0) }
        reject { it.getJSONArray("items").apply { put(get(0)) } }
    }

    @Test fun rejectInvalidSchedules() {
        reject { it.getJSONArray("schedules").getJSONObject(0).put("days", 128) }
        reject { it.getJSONArray("schedules").getJSONObject(0).put("start", 1440) }
        reject { it.getJSONArray("schedules").getJSONObject(1).put("onceEnd", JSONObject.NULL) }
    }

    @Test fun refuseOversizeAndTruncatedFiles() {
        assertThrows(IllegalArgumentException::class.java) { ListBackup.decode(ByteArray(2097153).inputStream()) }
        assertThrows(Exception::class.java) { ListBackup.decode(list.encode().copyOf(100).inputStream()) }
    }
}

package com.warden.blocker.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Portable configuration only. No database IDs, credentials, permissions or running sessions. */
data class ListBackup(
    val items: List<BlockedItem>,
    val schedules: List<Schedule>,
    val fixed: Boolean,
    val alwaysOn: Boolean,
    val blockDoh: Boolean,
    val blockNotifications: Boolean,
    val relatedOff: Set<String>,
) {
    fun encode(): ByteArray {
        val root = JSONObject()
            .put("format", FORMAT)
            .put("fixed", fixed)
            .put("alwaysOn", alwaysOn)
            .put("blockDoh", blockDoh)
            .put("blockNotifications", blockNotifications)
            .put("relatedOff", JSONArray(relatedOff.sorted()))
            .put("items", JSONArray(items.map { i ->
                JSONObject().put("type", i.type.name).put("value", i.value).put("label", i.label)
                    .put("enabled", i.enabled).put("mode", i.interceptMode.name)
                    .put("pauseSeconds", i.pauseSeconds).put("prompt", i.customPrompt ?: JSONObject.NULL)
                    .put("opens", i.openLimitPerDay).put("minutes", i.dailyLimitMinutes)
                    .put("cooldown", i.cooldownMinutes).put("from", i.activeFrom ?: JSONObject.NULL)
                    .put("until", i.activeUntil ?: JSONObject.NULL).put("always", i.alwaysBlocked)
            }))
            .put("schedules", JSONArray(schedules.map { s ->
                JSONObject().put("name", s.name).put("enabled", s.enabled).put("days", s.daysMask)
                    .put("start", s.startMinute).put("end", s.endMinute)
                    .put("onceStart", s.onceStartAt ?: JSONObject.NULL).put("onceEnd", s.onceEndAt ?: JSONObject.NULL)
                    .put("fromDay", s.validFromDay ?: JSONObject.NULL).put("untilDay", s.validUntilDay ?: JSONObject.NULL)
            }))
        // Never report a successful export of a file this version cannot restore.
        return root.toString().encodeToByteArray().also { decode(it.inputStream()) }
    }

    companion object {
        private const val FORMAT = "warden-list-v1"
        private const val MAX_BYTES = 2 * 1024 * 1024

        fun decode(input: InputStream): ListBackup {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(n > 0 && bytes.size() + n <= MAX_BYTES)
                bytes.write(buffer, 0, n)
            }
            val json = bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
            val root = try {
                JSONObject(json)
            } catch (_: StackOverflowError) {
                throw IllegalArgumentException("Excessive nesting")
            }
            require(root.get("format") == FORMAT && root.length() == 8)
            val items = root.array("items") { item(it as JSONObject) }
            require(items.distinctBy { it.type to it.value }.size == items.size)
            val schedules = root.array("schedules") { schedule(it as JSONObject) }
            val related = root.array("relatedOff") { domain(it as String) }.toSet()
            require(items.filter { it.type == BlockType.WEBSITE }.map { it.value }.containsAll(related))
            return ListBackup(items, schedules, root.bool("fixed"), root.bool("alwaysOn"),
                root.bool("blockDoh"), root.bool("blockNotifications"), related)
        }

        private fun domain(value: String) = value.also {
            require(it.length <= 253 && DomainInput.normalize(it) == it && it.none(Char::isISOControl))
        }

        private fun item(o: JSONObject): BlockedItem = with(o) {
            require(length() == 13)
            val type = BlockType.valueOf(string("type"))
            val value = string("value")
            val mode = InterceptMode.valueOf(string("mode"))
            if (type == BlockType.APP) {
                require(value.length <= 255 && value.matches(Regex("[A-Za-z]\\w*(\\.[A-Za-z]\\w*)+")))
            } else {
                domain(value)
            }
            val from = optional("from")
            val until = optional("until")
            require(from == null || until == null || from < until)
            BlockedItem(type = type, value = value, label = string("label"), enabled = bool("enabled"),
                interceptMode = mode, pauseSeconds = number("pauseSeconds", 120),
                customPrompt = if (get("prompt") === JSONObject.NULL) null else string("prompt"),
                openLimitPerDay = number("opens", 30), dailyLimitMinutes = number("minutes", 240),
                cooldownMinutes = number("cooldown", 240), activeFrom = from, activeUntil = until,
                alwaysBlocked = bool("always"))
        }

        private fun schedule(o: JSONObject): Schedule = with(o) {
            require(length() == 9)
            val days = number("days", 127)
            val start = optional("onceStart")
            val end = optional("onceEnd")
            val from = optional("fromDay", 2932896)
            val until = optional("untilDay", 2932896)
            if (days == 0) require(start != null && end != null && start < end && from == null && until == null)
            else require(start == null && end == null && (from == null || until == null || from <= until))
            Schedule(name = string("name"), enabled = bool("enabled"), daysMask = days,
                startMinute = number("start", 1439), endMinute = number("end", 1439),
                onceStartAt = start, onceEndAt = end, validFromDay = from, validUntilDay = until)
        }

        private fun JSONObject.string(key: String) = (get(key) as String).also { require(it.isNotBlank() && it.length <= 4096) }
        private fun JSONObject.bool(key: String) = get(key) as Boolean
        private fun JSONObject.number(key: String, max: Int) = (get(key) as Int).also { require(it in 0..max) }
        private fun JSONObject.optional(key: String, max: Long = 253402300799999): Long? {
            val v = get(key)
            if (v === JSONObject.NULL) return null
            require(v is Int || v is Long)
            return (v as Number).toLong().also { require(it in 0..max) }
        }

        private fun <T> JSONObject.array(key: String, parse: (Any) -> T): List<T> {
            val a = getJSONArray(key)
            require(a.length() <= 10000)
            return List(a.length()) { parse(a.get(it)) }
        }
    }
}

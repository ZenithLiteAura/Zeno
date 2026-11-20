package com.ZenithLiteAura.app.nezo.platform.announce

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 公告数据（与仓库 `docs/announcement.json` 契约一致，字段缺省容错）。
 *
 * - [enabled] 是否展示（缺省 true：已发布但没写 enabled 的公告默认展示）
 * - [updatedAt] 更新时间（ISO 时间或 epoch 毫秒；多源取最新时用它）
 * - [level] 级别：`info` / `important` / `warning`（UI 决定样式）
 * - [startAt]/[endAt] 生效区间（ISO 时间，空 = 不限）
 * - [minVersion]/[maxVersion] 版本区间（空 = 不限）
 * - [once] 只展示一次（用 `nezo_announce` 的 `seen:<id>` 记录）
 */
data class Announcement(
    val enabled: Boolean = true,
    val id: String = "",
    val updatedAt: String = "",
    val level: String = "info",
    val titleZh: String = "",
    val titleEn: String = "",
    val bodyZh: String = "",
    val bodyEn: String = "",
    val url: String = "",
    val startAt: String = "",
    val endAt: String = "",
    val minVersion: String = "",
    val maxVersion: String = "",
    val once: Boolean = false,
) {

    fun title(zh: Boolean = true): String =
        if (zh) titleZh.ifBlank { titleEn } else titleEn.ifBlank { titleZh }

    fun body(zh: Boolean = true): String =
        if (zh) bodyZh.ifBlank { bodyEn } else bodyEn.ifBlank { bodyZh }

    fun updatedAtMs(): Long? = parseFlexibleTime(updatedAt)

    companion object {

        /** 解析公告 JSON；不是对象 / 解析失败返回 null（不抛） */
        fun fromJson(text: String): Announcement? = runCatching {
            if (text.isBlank()) return null
            val root = JsonParser.parseString(text)
            if (!root.isJsonObject) return null
            val obj = root.asJsonObject
            Announcement(
                enabled = boolOf(obj, "enabled", true),
                id = strOf(obj, "id"),
                updatedAt = strOf(obj, "updatedAt"),
                level = strOf(obj, "level").ifBlank { "info" },
                titleZh = strOf(obj, "titleZh"),
                titleEn = strOf(obj, "titleEn"),
                bodyZh = strOf(obj, "bodyZh"),
                bodyEn = strOf(obj, "bodyEn"),
                url = strOf(obj, "url"),
                startAt = strOf(obj, "startAt"),
                endAt = strOf(obj, "endAt"),
                minVersion = strOf(obj, "minVersion"),
                maxVersion = strOf(obj, "maxVersion"),
                once = boolOf(obj, "once", false),
            )
        }.getOrNull()

        private fun strOf(obj: JsonObject, name: String): String = runCatching {
            val element = obj.get(name) ?: return ""
            if (element.isJsonNull || !element.isJsonPrimitive) return ""
            element.asString
        }.getOrDefault("")

        private fun boolOf(obj: JsonObject, name: String, fallback: Boolean): Boolean = runCatching {
            val element = obj.get(name) ?: return fallback
            if (element.isJsonNull || !element.isJsonPrimitive) return fallback
            element.asBoolean
        }.getOrDefault(fallback)
    }
}

/**
 * 宽松时间解析：支持
 * - epoch 毫秒（纯数字）；
 * - `2026-11-20T10:00:00Z` / 带偏移 `+08:00`；
 * - `2026-11-20T10:00:00`（按系统时区）。
 * 解析失败返回 null。
 */
fun parseFlexibleTime(value: String): Long? {
    val text = value.trim()
    if (text.isEmpty()) return null
    text.toLongOrNull()?.let { return it }
    runCatching { return Instant.parse(text).toEpochMilli() }
    runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
    runCatching { return LocalDateTime.parse(text).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
    return null
}
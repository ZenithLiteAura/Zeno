package com.clipnest.core

import com.google.gson.JsonObject

/** Gson JsonObject 小扩展：字段缺失/类型不符时一律回落默认值，不抛异常。 */

internal fun JsonObject.str(name: String): String =
    if (has(name) && !get(name).isJsonNull) runCatching { get(name).asString }.getOrDefault("") else ""

internal fun JsonObject.strOrNull(name: String): String? =
    if (has(name) && !get(name).isJsonNull) runCatching { get(name).asString }.getOrNull() else null

internal fun JsonObject.bool(name: String, def: Boolean): Boolean =
    if (has(name) && !get(name).isJsonNull) runCatching { get(name).asBoolean }.getOrDefault(def) else def

internal fun JsonObject.int(name: String, def: Int): Int =
    if (has(name) && !get(name).isJsonNull) runCatching { get(name).asInt }.getOrDefault(def) else def

/** 同 [int]，供设置项（toastWidthDp / toastOffsetXDp 等）读取；名字保持 `opt*` 以区分「可选」语义 */
internal fun JsonObject.optInt(name: String, def: Int): Int = int(name, def)

internal fun JsonObject.optLong(name: String, def: Long): Long =
    if (has(name) && !get(name).isJsonNull) runCatching { get(name).asLong }.getOrDefault(def) else def

internal fun JsonObject.longOrNull(name: String): Long? =
    if (has(name) && !get(name).isJsonNull) runCatching { get(name).asLong }.getOrNull() else null

/**
 * 读 `Map<String, String>`：缺字段 / 非对象 / 值为 null 或非字符串一律跳过。
 * 不抛异常，坏数据只会被丢弃（调用方拿到的是「尽量合法」的子集）。
 */
internal fun JsonObject.strMap(name: String): Map<String, String> {
    if (!has(name)) return emptyMap()
    val element = get(name)
    if (!element.isJsonObject) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for ((key, value) in element.asJsonObject.entrySet()) {
        if (key.isEmpty()) continue
        if (!value.isJsonPrimitive) continue
        val text = runCatching { value.asString }.getOrNull() ?: continue
        out[key] = text
    }
    return out
}
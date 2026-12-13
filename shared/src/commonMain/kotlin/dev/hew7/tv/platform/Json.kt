package dev.hew7.tv.platform

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/*
 * The few calls of Android's org.json that Hew7 TV uses for its own small saved records (providers,
 * logins), with the same names, on kotlinx.serialization so they run on every system. Records saved
 * by earlier versions read back unchanged.
 */

class JSONObject private constructor(private val map: LinkedHashMap<String, Any?>) {
    constructor() : this(LinkedHashMap())

    /** Parses [text]; throws on anything that isn't a JSON object. */
    constructor(text: String) : this(fromElement(Json.parseToJsonElement(text) as? JsonObject ?: throw IllegalArgumentException("not an object")))

    fun put(key: String, value: Any?): JSONObject = apply { map[key] = value }

    fun getString(key: String): String = (map[key] ?: throw NoSuchElementException(key)).toString()
    fun optString(key: String): String = map[key]?.toString() ?: ""
    fun optBoolean(key: String, default: Boolean): Boolean = when (val v = map[key]) {
        is Boolean -> v
        is String -> v.toBooleanStrictOrNull() ?: default
        else -> default
    }
    fun optInt(key: String, default: Int): Int = when (val v = map[key]) {
        is Number -> v.toInt()
        is String -> v.toIntOrNull() ?: default
        else -> default
    }
    fun optJSONArray(key: String): JSONArray? = map[key] as? JSONArray
    fun getJSONObject(key: String): JSONObject = map[key] as? JSONObject ?: throw NoSuchElementException(key)

    internal fun toElement(): JsonElement = JsonObject(map.mapValues { toElement(it.value) })
    override fun toString(): String = toElement().toString()

    private companion object {
        fun fromElement(o: JsonObject) = LinkedHashMap<String, Any?>().apply { o.forEach { (k, v) -> put(k, fromElement(v)) } }
    }
}

class JSONArray private constructor(private val list: ArrayList<Any?>) {
    constructor() : this(ArrayList())

    /** Parses [text]; throws on anything that isn't a JSON array. */
    constructor(text: String) : this(ArrayList((Json.parseToJsonElement(text) as? JsonArray ?: throw IllegalArgumentException("not an array")).map(::fromElement)))

    fun put(value: Any?): JSONArray = apply { list += value }
    fun length(): Int = list.size
    fun getString(i: Int): String = (list[i] ?: throw NoSuchElementException("$i")).toString()
    fun getJSONObject(i: Int): JSONObject = list[i] as? JSONObject ?: throw NoSuchElementException("$i")

    internal fun toElement(): JsonElement = JsonArray(list.map(::toElement))
    override fun toString(): String = toElement().toString()
}

private fun toElement(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JSONObject -> v.toElement()
    is JSONArray -> v.toElement()
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    else -> JsonPrimitive(v.toString())
}

private fun fromElement(e: JsonElement): Any? = when (e) {
    is JsonNull -> null
    is JsonObject -> JSONObject(e.toString())
    is JsonArray -> JSONArray(e.toString())
    is JsonPrimitive -> if (e.isString) e.content else e.booleanOrNull ?: e.intOrNull ?: e.contentOrNull
}

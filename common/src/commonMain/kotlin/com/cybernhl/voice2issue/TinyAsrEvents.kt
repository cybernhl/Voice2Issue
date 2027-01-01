package com.cybernhl.voice2issue

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * TinyASR session 事件 JSON 的累積器（Android / Desktop 共用）。
 * commit 是定稿，partial 是未定稿（open + tail），replace 換全部。
 */
class TinyAsrEventAccumulator {
    private var committed = StringBuilder()
    private var partial = ""

    fun reset() {
        committed = StringBuilder()
        partial = ""
    }

    val text: String get() = committed.toString() + partial

    fun apply(eventsJson: String) {
        if (eventsJson.isBlank()) return
        val events = try {
            Json.parseToJsonElement(eventsJson).jsonArray
        } catch (e: Exception) {
            return // 事件格式異常不讓聽寫 crash，保留已累積文字
        }
        for (element in events) {
            val event = element as? JsonObject ?: continue
            when (event["type"]?.jsonPrimitive?.contentOrNull) {
                "commit" -> {
                    committed.append(wordsText(event["words"] as? JsonArray))
                    partial = ""
                }
                "partial" -> {
                    val open = wordsText(event["open"] as? JsonArray)
                    val tail = wordsText(event["tail"] as? JsonArray)
                    partial = if (open.isNotEmpty() && tail.isNotEmpty() && needsSpace(open.last(), tail)) {
                        "$open $tail"
                    } else {
                        open + tail
                    }
                }
                "replace" -> {
                    committed = StringBuilder(wordsText(event["words"] as? JsonArray))
                    partial = ""
                }
                // "eou"：句子結束機率，UI 不需要處理
            }
        }
    }

    private fun wordsText(words: JsonArray?): String {
        if (words == null) return ""
        val sb = StringBuilder()
        for (element in words) {
            val word = element as? JsonObject ?: continue
            val text = word["text"]?.jsonPrimitive?.contentOrNull ?: ""
            val join = word["join"]?.jsonPrimitive?.booleanOrNull ?: false
            if (sb.isNotEmpty() && !join && needsSpace(sb.last(), text)) sb.append(' ')
            sb.append(text)
        }
        return sb.toString()
    }

    // 中文字之間不加空格；英文詞之間加
    private fun needsSpace(prev: Char, next: String): Boolean {
        if (next.isEmpty()) return false
        val first = next.first()
        return prev.code < 128 && first.code < 128 && prev.isLetterOrDigit() && first.isLetterOrDigit()
    }
}

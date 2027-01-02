package com.cybernhl.voice2issue

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/** TinyASR 模型清單（models.json）解析，Android / Desktop 共用。 */
object TinyAsrModels {
    const val MODELS_JSON_URL =
        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models.json"
    const val LANG = "zh-Hant"

    /**
     * 依 INTEGRATION.md 版本規則：每個 code 取 version <= libVersion 的最高版。
     * models.json 目前沒有 hash 欄位，完整性靠下載後記錄 SHA256（見各平台引擎）。
     */
    fun resolveModelUrl(modelsJson: String, code: String, libVersion: Int): String {
        val entries = Json.parseToJsonElement(modelsJson).jsonArray
        var bestVersion = -1
        var bestUrl: String? = null
        for (element in entries) {
            val entry = element as? JsonObject ?: continue
            val version = entry["version"]?.jsonPrimitive?.intOrNull ?: Int.MAX_VALUE
            if (version > libVersion || version <= bestVersion) continue
            val languages = entry["languages"] as? JsonArray ?: continue
            val matches = languages.any {
                it.jsonPrimitive.contentOrNull.equals(code, ignoreCase = true)
            }
            if (matches) {
                bestVersion = version
                bestUrl = entry["model"]?.jsonPrimitive?.contentOrNull
            }
        }
        return bestUrl ?: throw IllegalStateException("models.json 找不到 $code（lib v$libVersion）")
    }
}

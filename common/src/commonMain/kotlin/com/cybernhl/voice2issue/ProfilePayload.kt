package com.cybernhl.voice2issue

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * QR 匯入 profile v1：把 repo / 指派 ID /（可選）GitHub token 從一台裝置帶到另一台。
 *
 * 格式：`voice2issue://profile/v1?d=<base64url(JSON)>`
 * JSON 欄位：v=1, repo, assignee, token（可選，null 表示不帶）, exp（epoch 秒）, nonce。
 *
 * 安全原則：
 * - token 只在使用者主動產生 QR 時放入；QR 內容等同 token 本人，掃到的人就能用。
 * - 產生端不落盤、不進 log；UI 必須警告勿截圖分享。
 * - exp 預設 10 分鐘；驗證容忍 ±5 分鐘時鐘偏差（裝置時間不準時不誤殺，
 *   代價是有效窗最多多 5 分鐘，文件與 UI 明示）。
 * - nonce 供未來防重放（目前原型只記錄、不驗證重放）。
 */
@Serializable
data class ProfilePayload(
    val v: Int = 1,
    val repo: String,
    val assignee: String? = null,
    val token: String? = null,
    val exp: Long,
    val nonce: String
)

object ProfileCodec {
    const val PREFIX = "voice2issue://profile/v1?d="
    const val DEFAULT_TTL_SECONDS = 600L
    const val CLOCK_SKEW_SECONDS = 300L

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(
        repo: String,
        assignee: String?,
        token: String?,
        nowEpochSeconds: Long,
        ttlSeconds: Long = DEFAULT_TTL_SECONDS,
        nonce: String = generateUuid()
    ): String {
        val payload = ProfilePayload(
            repo = repo.trim(),
            assignee = assignee?.trim()?.ifBlank { null },
            token = token?.trim()?.ifBlank { null },
            exp = nowEpochSeconds + ttlSeconds,
            nonce = nonce
        )
        return PREFIX + base64UrlEncode(json.encodeToString(ProfilePayload.serializer(), payload).encodeToByteArray())
    }

    /** 解析並驗證；失敗回 Result.failure，訊息可直接顯示（不含 token）。 */
    fun decode(text: String, nowEpochSeconds: Long): Result<ProfilePayload> = runCatching {
        val trimmed = text.trim()
        require(trimmed.startsWith(PREFIX)) { "不是 Voice2Issue profile QR（前綴不符）" }
        val bytes = base64UrlDecode(trimmed.removePrefix(PREFIX))
        val payload = json.decodeFromString(ProfilePayload.serializer(), bytes.decodeToString())
        require(payload.v == 1) { "profile 版本不支援：v${payload.v}" }
        require(payload.repo.isNotBlank()) { "profile 缺少 repo" }
        require(nowEpochSeconds <= payload.exp + CLOCK_SKEW_SECONDS) {
            "profile QR 已過期，請在原裝置重新產生"
        }
        require(payload.exp <= nowEpochSeconds + DEFAULT_TTL_SECONDS + CLOCK_SKEW_SECONDS) {
            "profile QR 有效期異常（exp 太遠），拒絕匯入"
        }
        payload
    }

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private fun base64UrlEncode(data: ByteArray): String {
        val sb = StringBuilder()
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else 0
            sb.append(ALPHABET[b0 shr 2])
            sb.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 shr 4)])
            if (i + 1 < data.size) sb.append(ALPHABET[((b1 and 0x0F) shl 2) or (b2 shr 6)])
            if (i + 2 < data.size) sb.append(ALPHABET[b2 and 0x3F])
            i += 3
        }
        return sb.toString()
    }

    private fun base64UrlDecode(text: String): ByteArray {
        val clean = text.trim().trimEnd('=')
        val out = mutableListOf<Byte>()
        var buffer = 0
        var bits = 0
        for (c in clean) {
            val value = ALPHABET.indexOf(c)
            require(value >= 0) { "profile 編碼損壞" }
            buffer = (buffer shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer shr bits) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }
}

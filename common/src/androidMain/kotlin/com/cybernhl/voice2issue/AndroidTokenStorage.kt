package com.cybernhl.voice2issue

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Token 以 Android Keystore 的 AES-256-GCM 金鑰加密後存 SharedPreferences；
 * 明文 token 不落盤、不進 APK。repo / 上次 issue 非機密，明文存。
 */
class AndroidTokenStorage(context: Context) : TokenStorage {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("voice2issue", Context.MODE_PRIVATE)

    override fun getToken(): String {
        val cipherText = prefs.getString(KEY_TOKEN_CIPHER, null) ?: return ""
        val iv = prefs.getString(KEY_TOKEN_IV, null) ?: return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, secretKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            // 金鑰失效（換機還原等）：清掉，讓使用者重新填，不要卡死
            prefs.edit().remove(KEY_TOKEN_CIPHER).remove(KEY_TOKEN_IV).apply()
            ""
        }
    }

    override fun saveToken(token: String) {
        val value = token.trim()
        if (value.isEmpty()) {
            prefs.edit().remove(KEY_TOKEN_CIPHER).remove(KEY_TOKEN_IV).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        prefs.edit()
            .putString(KEY_TOKEN_CIPHER, Base64.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
            .putString(KEY_TOKEN_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    override fun getRepo(): String = prefs.getString(KEY_REPO, DEFAULT_REPO) ?: DEFAULT_REPO
    override fun saveRepo(repo: String) {
        prefs.edit().putString(KEY_REPO, repo.trim()).apply()
    }

    override fun getLastIssueNumber(): Int? =
        prefs.getInt(KEY_LAST_ISSUE, -1).takeIf { it > 0 }

    override fun getLastIssueUrl(): String? = prefs.getString(KEY_LAST_ISSUE_URL, null)

    override fun saveLastIssue(number: Int?, url: String?) {
        prefs.edit().apply {
            if (number != null) putInt(KEY_LAST_ISSUE, number) else remove(KEY_LAST_ISSUE)
            if (url != null) putString(KEY_LAST_ISSUE_URL, url) else remove(KEY_LAST_ISSUE_URL)
        }.apply()
    }

    override fun getCachedMuseIds(): List<String> =
        prefs.getString(KEY_MUSE_IDS, null)
            ?.split(',')?.filter { it.isNotBlank() } ?: emptyList()

    override fun saveCachedMuseIds(ids: List<String>) {
        prefs.edit().putString(KEY_MUSE_IDS, ids.joinToString(",")).apply()
    }

    override fun getSelectedAssignee(): String? = prefs.getString(KEY_ASSIGNEE, null)

    override fun saveSelectedAssignee(id: String) {
        prefs.edit().putString(KEY_ASSIGNEE, id).apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "voice2issue_token_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_TOKEN_CIPHER = "token_cipher"
        const val KEY_TOKEN_IV = "token_iv"
        const val KEY_REPO = "repo"
        const val KEY_LAST_ISSUE = "last_issue_number"
        const val KEY_LAST_ISSUE_URL = "last_issue_url"
        const val KEY_MUSE_IDS = "cached_muse_ids"
        const val KEY_ASSIGNEE = "selected_assignee"
    }
}

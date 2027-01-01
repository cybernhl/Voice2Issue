package com.cybernhl.voice2issue

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.security.SecureRandom
import java.util.Base64
import java.util.Properties
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Desktop 檔案版儲存（~/.voice2issue/）。
 * token 用 AES-GCM 加密，金鑰放同目錄 key 檔並盡量設 0600。
 * 取捨：這不是 OS keychain（Windows DPAPI / macOS Keychain 尚未接），
 * 只能防 token 明文被隨手看到/備份外流，擋不住能讀使用者目錄的程式。
 */
class FileTokenStorage(
    private val dir: File = File(System.getProperty("user.home"), ".voice2issue")
) : TokenStorage {
    private val propsFile = File(dir, "settings.properties")
    private val props = Properties()

    init {
        dir.mkdirs()
        if (propsFile.exists()) {
            try { propsFile.inputStream().use { props.load(it) } } catch (e: Exception) { }
        }
    }

    private fun persist() {
        try {
            val tmp = File(dir, "settings.properties.tmp")
            tmp.outputStream().use { props.store(it, "Voice2Issue") }
            tmp.renameTo(propsFile)
        } catch (e: Exception) { }
    }

    private fun key(): SecretKeySpec {
        val keyFile = File(dir, "key")
        if (!keyFile.exists()) {
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            keyFile.writeBytes(bytes)
            try {
                Files.setPosixFilePermissions(
                    keyFile.toPath(),
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
                )
            } catch (e: Exception) { /* Windows 無 POSIX 權限，靠使用者目錄 ACL */ }
        }
        return SecretKeySpec(keyFile.readBytes(), "AES")
    }

    override fun getToken(): String {
        val encoded = props.getProperty("token") ?: return ""
        return try {
            val raw = Base64.getDecoder().decode(encoded)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }

    override fun saveToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            props.remove("token")
        } else {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val encrypted = iv + cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            props.setProperty("token", Base64.getEncoder().encodeToString(encrypted))
        }
        persist()
    }

    override fun getRepo(): String = props.getProperty("repo", DEFAULT_REPO)
    override fun saveRepo(repo: String) { props.setProperty("repo", repo.trim()); persist() }
    override fun getLastIssueNumber(): Int? = props.getProperty("lastIssueNumber")?.toIntOrNull()
    override fun getLastIssueUrl(): String? = props.getProperty("lastIssueUrl")
    override fun saveLastIssue(number: Int?, url: String?) {
        if (number == null) props.remove("lastIssueNumber") else props.setProperty("lastIssueNumber", number.toString())
        if (url == null) props.remove("lastIssueUrl") else props.setProperty("lastIssueUrl", url)
        persist()
    }
    override fun getCachedMuseIds(): List<String> =
        props.getProperty("cachedMuseIds")?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
    override fun saveCachedMuseIds(ids: List<String>) {
        props.setProperty("cachedMuseIds", ids.joinToString(",")); persist()
    }
    override fun getSelectedAssignee(): String? = props.getProperty("selectedAssignee")
    override fun saveSelectedAssignee(id: String) {
        props.setProperty("selectedAssignee", id); persist()
    }
}

private val desktopQueueJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Desktop 離線佇列落盤到 ~/.voice2issue/offline-queue.json。 */
fun createFileOfflineQueue(
    dir: File = File(System.getProperty("user.home"), ".voice2issue")
): OfflineQueueManager {
    dir.mkdirs()
    val file = File(dir, "offline-queue.json")
    val initial = try {
        if (file.exists()) {
            desktopQueueJson.decodeFromString(ListSerializer(QueuedTask.serializer()), file.readText())
        } else emptyList()
    } catch (e: Exception) {
        emptyList()
    }
    return OfflineQueueManager(initial) { tasks ->
        try {
            val tmp = File(dir, "offline-queue.json.tmp")
            tmp.writeText(desktopQueueJson.encodeToString(ListSerializer(QueuedTask.serializer()), tasks))
            tmp.renameTo(file)
        } catch (e: Exception) { }
    }
}

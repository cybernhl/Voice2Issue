package com.cybernhl.voice2issue

import android.content.Context
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

private val queueJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** 離線佇列落盤到 filesDir/offline-queue.json，App 被殺也不丟任務。 */
fun createPersistentOfflineQueue(context: Context): OfflineQueueManager {
    val file = File(context.filesDir, "offline-queue.json")
    val initial = try {
        if (file.exists()) {
            queueJson.decodeFromString(ListSerializer(QueuedTask.serializer()), file.readText())
        } else emptyList()
    } catch (e: Exception) {
        emptyList() // 檔案損壞就丟棄佇列，不要讓 App 起不來
    }
    return OfflineQueueManager(initial) { tasks ->
        try {
            val tmp = File(context.filesDir, "offline-queue.json.tmp")
            tmp.writeText(queueJson.encodeToString(ListSerializer(QueuedTask.serializer()), tasks))
            tmp.renameTo(file)
        } catch (e: Exception) {
            // 寫入失敗不中斷送出流程；記憶體佇列仍在
        }
    }
}

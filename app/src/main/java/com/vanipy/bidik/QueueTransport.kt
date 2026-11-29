package com.vanipy.bidik

import java.io.File

/**
 * Transport interface between the app and a queue source. The local
 * implementation below (files dir in, files dir out) is the only one:
 * the messaging transport was removed in 0.1.12 (pre-removal code is
 * tagged `pre-pairing-removal`).
 */
interface QueueTransport {
    /** Latest queue from the peer; empty list when none is pending. */
    suspend fun fetchQueue(): List<QueueProtocol.PageJob>

    /** Id of the queue the last fetch returned, for result attribution. */
    fun currentQueueId(): String?

    /** Send one page's result JSON + its PNG files back to the peer. */
    suspend fun sendResult(resultJson: String, attachments: List<File>)

    /** Send a run summary (per-page ok/failed). */
    suspend fun sendSummary(text: String)
}

/**
 * Local transport for development and CI pixel checks: reads a queue JSON
 * from the app's files dir, writes results to files dir. No network, no
 * account. The capture-check instrumented test uses this so the full
 * pipeline is exercised without any chatmail account.
 */
class LocalQueueTransport(private val filesDir: File) : QueueTransport {
    override suspend fun fetchQueue(): List<QueueProtocol.PageJob> {
        val f = File(filesDir, "capture-queue.json")
        if (!f.exists()) return emptyList()
        return QueueProtocol.parseQueue(f.readText())
    }

    override fun currentQueueId(): String? {
        val f = File(filesDir, "capture-queue.json")
        if (!f.exists()) return null
        return try {
            org.json.JSONObject(f.readText()).optString("queue_id").ifEmpty { null }
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun sendResult(resultJson: String, attachments: List<File>) {
        File(filesDir, "last-result.json").writeText(resultJson)
    }

    override suspend fun sendSummary(text: String) {
        File(filesDir, "last-summary.txt").writeText(text)
    }
}

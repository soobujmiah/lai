package dev.lai.runtime.audit

import android.content.Context
import dev.lai.runtime.agent.ChainAnchor
import dev.lai.runtime.agent.ToolAuditLedger
import dev.lai.runtime.agent.ToolCall
import dev.lai.runtime.agent.ToolRisk
import dev.lai.runtime.core.LaiJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * App-private, no-backup, content-free, tamper-evident tool audit storage.
 *
 * The active segment is verified in full on every read. When it grows past the rotation threshold
 * it is archived and a new segment starts from a [ChainAnchor] (the archived tail's sequence and
 * hash), so the chain stays continuous and the ledger never fills up and permanently blocks tool
 * approvals. Rotation happens only before a new decision and never while an approval waits for
 * its completion record.
 */
class ToolAuditRepository internal constructor(
    private val auditFile: File,
    private val ledger: ToolAuditLedger,
    private val rotateAtRecords: Int = ROTATE_AT_RECORDS,
) {
    constructor(context: Context) : this(
        File(context.noBackupFilesDir, "security/tool-audit-v1.jsonl"),
        ToolAuditLedger(),
    )

    private val mutex = Mutex()
    private val auditJson = Json(LaiJson) { ignoreUnknownKeys = false }

    suspend fun snapshot(): ToolAuditSnapshot = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { readVerified() }.getOrElse { error ->
                ToolAuditSnapshot(
                    records = emptyList(),
                    integrityValid = false,
                    detail = error.message ?: "Persistent tool audit could not be verified",
                )
            }
        }
    }

    suspend fun recordDecision(
        call: ToolCall,
        risk: ToolRisk,
        approved: Boolean,
    ): Result<ToolAuditSnapshot> = append(
        call = call,
        risk = risk,
        outcome = if (approved) ToolAuditOutcome.USER_APPROVED else ToolAuditOutcome.USER_DENIED,
    )

    suspend fun recordCompletion(
        call: ToolCall,
        risk: ToolRisk,
        success: Boolean,
    ): Result<ToolAuditSnapshot> = append(
        call = call,
        risk = risk,
        outcome = if (success) ToolAuditOutcome.EXECUTION_SUCCEEDED else ToolAuditOutcome.EXECUTION_FAILED,
    )

    private suspend fun append(
        call: ToolCall,
        risk: ToolRisk,
        outcome: ToolAuditOutcome,
    ): Result<ToolAuditSnapshot> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                var current = readVerified().records
                var anchor = readAnchor()
                val isDecision = outcome == ToolAuditOutcome.USER_APPROVED || outcome == ToolAuditOutcome.USER_DENIED
                val full = current.size >= rotateAtRecords || auditFile.length() >= ROTATE_AT_BYTES
                if (isDecision && full && !ledger.hasPendingApproval(current)) {
                    anchor = rotate(current, anchor)
                    current = emptyList()
                }
                val next = ledger.append(
                    records = current,
                    call = call,
                    risk = risk,
                    outcome = outcome,
                    eventId = UUID.randomUUID().toString(),
                    timestampEpochMs = System.currentTimeMillis(),
                    anchor = anchor,
                )
                val updated = ledger.verify(current + next, anchor).also {
                    check(it.integrityValid) { it.detail }
                }
                val encoded = auditJson.encodeToString(ToolAuditRecordV1.serializer(), next) + "\n"
                val bytes = encoded.toByteArray(Charsets.UTF_8)
                require(bytes.size <= MAX_RECORD_BYTES) { "Audit event exceeds its size limit" }
                require(auditFile.length() + bytes.size <= MAX_AUDIT_BYTES) {
                    "Persistent tool audit reached its safety limit"
                }
                auditFile.parentFile?.mkdirs()
                FileOutputStream(auditFile, true).use { output ->
                    output.write(bytes)
                    output.fd.sync()
                }
                updated
            }
        }
    }

    /** Archives the active segment and commits the anchor for the next one. */
    private fun rotate(records: List<ToolAuditRecordV1>, anchor: ChainAnchor): ChainAnchor {
        val next = ledger.anchorAfter(records, anchor)
        val archive = archiveFile(next.sequence)
        val anchorTemp = File(anchorFile.path + ".tmp")
        FileOutputStream(anchorTemp).use { output ->
            output.write(auditJson.encodeToString(StoredAnchor.serializer(), StoredAnchor(next.sequence, next.hash)).toByteArray())
            output.fd.sync()
        }
        check(auditFile.renameTo(archive)) { "Could not archive the tool audit segment" }
        check(anchorTemp.renameTo(anchorFile)) { "Could not commit the tool audit anchor" }
        pruneArchives()
        return next
    }

    private fun pruneArchives() {
        val directory = auditFile.parentFile ?: return
        directory.listFiles { file -> ARCHIVE_NAME.matches(file.name) }
            ?.sortedBy { ARCHIVE_NAME.find(it.name)?.groupValues?.get(1)?.toLongOrNull() ?: 0L }
            ?.dropLast(MAX_ARCHIVES)
            ?.forEach { it.delete() }
    }

    private fun archiveFile(tailSequence: Long) = File(auditFile.parentFile, "tool-audit-v1.archive-$tailSequence.jsonl")

    private val anchorFile: File get() = File(auditFile.parentFile, "tool-audit-v1.anchor.json")

    /**
     * Reads the committed anchor. When the matching archive is still present, its tail record must
     * be self-consistent and equal to the anchor, so a swapped or edited anchor is detected.
     */
    private fun readAnchor(): ChainAnchor {
        if (!anchorFile.exists()) return ChainAnchor.GENESIS
        require(anchorFile.length() <= MAX_RECORD_BYTES) { "Tool audit anchor exceeds its size limit" }
        val stored = auditJson.decodeFromString(StoredAnchor.serializer(), anchorFile.readText())
        val anchor = ChainAnchor(stored.sequence, stored.hash)
        val archive = archiveFile(anchor.sequence)
        if (archive.isFile) {
            val tail = archive.bufferedReader(Charsets.UTF_8).useLines { lines -> lines.lastOrNull() }
                ?: error("Archived tool audit segment is empty")
            val record = auditJson.decodeFromString(ToolAuditRecordV1.serializer(), tail)
            check(ledger.isSelfConsistent(record) && record.sequence == anchor.sequence && record.recordHash == anchor.hash) {
                "Tool audit anchor does not match its archived segment"
            }
        }
        return anchor
    }

    private fun readVerified(): ToolAuditSnapshot {
        val anchor = readAnchor()
        if (!auditFile.exists()) return ledger.verify(emptyList(), anchor)
        require(auditFile.isFile) { "Tool audit path is not a regular file" }
        require(auditFile.length() <= MAX_AUDIT_BYTES) { "Persistent tool audit exceeds its safety limit" }
        val records = auditFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.mapIndexed { index, line ->
                require(line.isNotBlank()) { "Blank audit line at ${index + 1}" }
                require(line.length <= MAX_RECORD_CHARS) { "Audit line ${index + 1} exceeds its size limit" }
                auditJson.decodeFromString(ToolAuditRecordV1.serializer(), line)
            }.toList().also {
                require(it.size <= MAX_RECORDS) { "Persistent tool audit has too many events" }
            }
        }
        return ledger.verify(records, anchor).also { check(it.integrityValid) { it.detail } }
    }

    @Serializable
    private data class StoredAnchor(val sequence: Long, val hash: String)

    companion object {
        private const val MAX_AUDIT_BYTES = 2L * 1024L * 1024L
        private const val MAX_RECORD_BYTES = 4 * 1024
        private const val MAX_RECORD_CHARS = 4 * 1024
        private const val MAX_RECORDS = 4_000
        private const val ROTATE_AT_RECORDS = 3_000
        private const val ROTATE_AT_BYTES = 3L * 512L * 1024L
        private const val MAX_ARCHIVES = 4
        private val ARCHIVE_NAME = Regex("^tool-audit-v1\\.archive-(\\d+)\\.jsonl$")
    }
}

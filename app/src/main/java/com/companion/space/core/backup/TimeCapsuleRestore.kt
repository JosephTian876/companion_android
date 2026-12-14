package com.companion.space.core.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class TimeCapsulePreview(
    val changes: TimeCapsuleSummary,
    val replacements: Int,
    val conflicts: Int,
    val skipped: Int,
    val unusedMedia: Int,
) {
    val added: Int get() = changes.totalRecords - replacements
}

/** A one-use, local preview. No passphrase or resolver URI is retained. */
class TimeCapsuleRestore internal constructor(
    val preview: TimeCapsulePreview,
    private val staged: File,
    private val commit: suspend () -> Unit,
) : Closeable {
    private val claimed = AtomicBoolean(false)

    suspend fun confirm(): Result<TimeCapsuleSummary> = withContext(Dispatchers.IO) {
        if (!claimed.compareAndSet(false, true)) {
            return@withContext Result.failure(TimeCapsuleFormatException("这次预览已结束，请重新选择备份"))
        }
        try {
            commit()
            Result.success(preview.changes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        } finally {
            staged.clearRestoreFiles()
        }
    }

    override fun close() {
        if (claimed.compareAndSet(false, true)) staged.clearRestoreFiles()
    }
}

internal fun File.clearRestoreFiles() {
    listFiles()?.forEach { it.delete() }
    delete()
}

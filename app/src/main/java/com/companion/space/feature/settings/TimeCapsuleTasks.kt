package com.companion.space.feature.settings

import android.net.Uri
import com.companion.space.core.backup.TimeCapsuleBackupManager
import com.companion.space.core.backup.TimeCapsuleFormatException
import com.companion.space.core.backup.TimeCapsulePassphraseException
import com.companion.space.core.backup.TimeCapsulePreview
import com.companion.space.core.backup.TimeCapsuleRestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext

internal enum class CapsuleAction { IDLE, CHOOSE_TARGET, EXPORT, CHECK, REVIEW, RESTORE }

internal data class CapsuleUiState(
    val action: CapsuleAction = CapsuleAction.IDLE,
    val message: String? = null,
    val preview: TimeCapsulePreview? = null,
) {
    val busy get() = action != CapsuleAction.IDLE
}

/** The system picker can outlive a screen. A passphrase never enters a saved state or URI. */
internal class TimeCapsuleTasks(
    private val scope: CoroutineScope,
    private val manager: TimeCapsuleBackupManager?,
    private val openTarget: (Uri) -> OutputStream?,
    private val openSource: (Uri) -> InputStream?,
    private val feedback: (Boolean) -> Unit,
    private val refreshWidgets: suspend () -> Boolean = { true },
) {
    private val current = MutableStateFlow(CapsuleUiState())
    val state = current.asStateFlow()
    private var exportSecret: CharArray? = null
    private val pending = AtomicReference<TimeCapsuleRestore?>()

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion {
            exportSecret?.fill(0.toChar())
            exportSecret = null
            releasePreview()
        }
    }

    fun chooseTarget(passphrase: String): Boolean {
        if (state.value.busy) return false
        exportSecret = passphrase.toCharArray()
        current.value = CapsuleUiState(CapsuleAction.CHOOSE_TARGET)
        return true
    }

    fun targetPicked(uri: Uri?, unavailable: Boolean = false) {
        val secret = exportSecret
        exportSecret = null
        if (secret == null) {
            if (!state.value.busy && state.value.message == null) {
                report("口令已失效，未写入文件。请重新选择导出")
            }
            return
        }
        val passphrase = secret.concatToString()
        secret.fill(0.toChar())
        if (uri == null) {
            current.value = CapsuleUiState(message = if (unavailable) {
                "无法打开保存位置选择器，未写入文件"
            } else "已取消导出，未写入文件")
            return
        }
        run(CapsuleAction.EXPORT) { service ->
            val output = openTarget(uri) ?: throw TimeCapsuleFormatException("无法打开目标文件，请重选位置")
            val summary = output.use { service.exportToStream(it, passphrase).getOrThrow() }
            CapsuleUiState(message = summary.toExportSuccessMessage())
        }
    }

    fun report(message: String) {
        if (!state.value.busy) current.value = CapsuleUiState(message = message)
    }

    fun checkArchive(uri: Uri, passphrase: String) {
        if (state.value.busy) return
        run(CapsuleAction.CHECK) { service ->
            val source = openSource(uri) ?: throw TimeCapsuleFormatException("无法打开该备份，请重新选择")
            source.use {
                pending.set(service.prepareRestore(it, passphrase).getOrThrow())
            }
            CapsuleUiState(CapsuleAction.REVIEW, preview = checkNotNull(pending.get()).preview)
        }
    }

    fun cancelRestore() {
        if (state.value.action != CapsuleAction.REVIEW) return
        releasePreview()
        current.value = CapsuleUiState(message = "已取消恢复，本机资料未变更")
    }

    fun confirmRestore() {
        if (state.value.action != CapsuleAction.REVIEW) return
        run(CapsuleAction.RESTORE) {
            val candidate = checkNotNull(pending.getAndSet(null))
            val summary = candidate.use { it.confirm().getOrThrow() }
            val refreshed = try {
                refreshWidgets()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            val notice = if (refreshed) "" else "。桌面小组件暂未刷新，请稍后手动刷新"
            CapsuleUiState(message = summary.toRestoreSuccessMessage() + notice)
        }
    }

    private fun releasePreview() {
        val preview = pending.getAndSet(null) ?: return
        Dispatchers.IO.dispatch(EmptyCoroutineContext) { preview.close() }
    }

    private fun run(action: CapsuleAction, perform: suspend (TimeCapsuleBackupManager) -> CapsuleUiState) {
        val service = manager
        if (service == null) {
            current.value = CapsuleUiState(message = "备份功能暂不可用")
            return
        }
        current.value = CapsuleUiState(action)
        scope.launch(Dispatchers.IO) {
            val next = try {
                perform(service)
            } catch (cancelled: CancellationException) {
                releasePreview()
                throw cancelled
            } catch (error: Exception) {
                releasePreview()
                val message = when (error) {
                    is TimeCapsulePassphraseException -> "口令不正确或文件不完整，请检查后重试"
                    is TimeCapsuleFormatException -> error.message ?: "备份内容不完整，请重试"
                    else -> when (action) {
                        CapsuleAction.EXPORT -> "导出中断，目标文件可能不完整，请重新导出"
                        CapsuleAction.CHECK -> "备份校验未完成，请核对口令和文件后重试"
                        else -> "恢复未完成，请检查本机剩余空间后重试"
                    }
                }
                current.value = CapsuleUiState(message = message)
                feedback(false)
                return@launch
            }
            current.value = next
            if (next.action == CapsuleAction.IDLE) feedback(true)
        }
    }
}

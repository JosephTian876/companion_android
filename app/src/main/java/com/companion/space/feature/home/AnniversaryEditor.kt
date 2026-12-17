package com.companion.space.feature.home

import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.AnniversaryEntity
import com.companion.space.core.model.AnniversaryItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

internal data class AnniversaryDraft(
    val original: AnniversaryItem,
    val item: AnniversaryItem = original,
    val saving: Boolean = false,
    val error: String? = null,
    val conflict: Boolean = false,
    val pending: Change? = null,
) {
    val modified get() = item != original
    data class Change(val next: AnniversaryItem?)
}

/** Retained by the screen ViewModel. Database commit and widget refresh have separate outcomes. */
internal class AnniversaryEditor(
    private val scope: CoroutineScope,
    private val dao: AnniversaryDao?,
    private val refreshWidgets: suspend () -> Boolean,
    private val notifySaved: (String) -> Unit,
) {
    private val current = MutableStateFlow<AnniversaryDraft?>(null)
    val draft = current.asStateFlow()

    private fun blank(today: LocalDate = LocalDate.now()) =
        AnniversaryItem(title = "", targetDateIso = today.toString())

    fun open(item: AnniversaryItem = blank()) {
        if (current.value?.item?.id != item.id) changeTo(item)
    }

    fun close() = changeTo(null)

    fun mayHide(): Boolean {
        val old = current.value ?: return true
        if (old.saving) return false
        if (!old.modified) return true
        close()
        return false
    }

    private fun changeTo(item: AnniversaryItem?) {
        val old = current.value
        if (old?.saving == true || old?.pending != null) return
        current.value = if (old?.modified == true) {
            old.copy(pending = AnniversaryDraft.Change(item))
        } else {
            item?.let { AnniversaryDraft(it) }
        }
    }

    fun resolveChange(discard: Boolean) {
        val old = current.value ?: return
        val pending = old.pending ?: return
        current.value = if (discard) pending.next?.let { AnniversaryDraft(it) } else old.copy(pending = null)
    }

    fun updateToday(today: LocalDate) {
        val old = current.value ?: return
        if (old.original.id == 0L && !old.modified && !old.saving && old.pending == null) {
            current.value = AnniversaryDraft(blank(today))
        }
    }

    fun update(item: AnniversaryItem) {
        val old = current.value ?: return
        if (old.saving || old.pending != null || old.item.id != item.id) return
        current.value = old.copy(item = item, error = old.error.takeIf { old.conflict })
    }

    fun keepAsNew() {
        val old = current.value ?: return
        if (!old.conflict || old.saving || old.pending != null) return
        current.value = AnniversaryDraft(blank(), old.item.copy(id = 0L))
    }

    fun save() {
        val old = current.value ?: return
        if (old.saving || old.pending != null || old.conflict) return
        val item = old.item.run {
            copy(title = title.trim(), targetDateIso = targetDateIso.trim(), emoji = emoji.trim().ifBlank { "✨" }, note = note.trim())
        }
        val error = when {
            item.title.isEmpty() -> "请填写纪念日名称"
            item.title.length > 32 && item.title != old.original.title -> "纪念日名称最多 32 个字符"
            item.note.length > 60 && item.note != old.original.note -> "寄语最多 60 个字符"
            !AnniversaryCountdownMath.isValidIsoDate(item.targetDateIso) -> "请输入有效日期，例如 ${LocalDate.now()}"
            dao == null -> "本机存储暂不可用，请稍后重试"
            else -> null
        }
        if (error != null) {
            current.value = old.copy(error = error)
            return
        }
        val saving = old.copy(saving = true, error = null)
        if (!current.compareAndSet(old, saving)) return
        scope.launch {
            val saved = try {
                checkNotNull(dao).saveIfUnchanged(
                    AnniversaryEntity.fromDomain(old.original),
                    AnniversaryEntity.fromDomain(item),
                )
            } catch (cancelled: CancellationException) {
                current.compareAndSet(saving, old)
                throw cancelled
            } catch (_: Exception) {
                current.compareAndSet(saving, old.copy(error = "保存失败，输入已保留。请检查本机存储后重试"))
                return@launch
            }
            if (!saved) {
                current.compareAndSet(saving, old.copy(conflict = true, error = "原记录已变更，未覆盖。可保留输入，另存为新纪念日"))
                return@launch
            }
            // Clear precisely the committed draft before attempting any optional side effects.
            current.compareAndSet(saving, null)
            val refreshed = try {
                refreshWidgets()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            val notice = if (refreshed) "" else "，桌面小组件暂未刷新"
            notifySaved("已保存纪念日「${item.title}」$notice")
        }
    }
}

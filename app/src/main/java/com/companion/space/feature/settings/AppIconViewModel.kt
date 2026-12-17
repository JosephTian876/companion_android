package com.companion.space.feature.settings

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.icon.PinIconResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

data class AppIconUiState(
    val activePreset: AppIconPreset = AppIconPreset.DEFAULT,
    val customPreviewBitmap: Bitmap? = null,
    val companionAvatarUrl: String = "",
    val companionRoleName: String = "",
    val companionDisplayName: String = "伙伴",
    val hasSyncedCompanionAvatar: Boolean = false,
    val isPinSupported: Boolean = false,
    val isSaving: Boolean = false,
    val customNotification: Boolean = false,
    internal val pairingId: String = "",
    internal val previewOwner: String? = null,
    val isLoadingImage: Boolean = false,
    val isPinningCompanionAvatar: Boolean = false,
    val feedbackMessage: String? = null,
    val feedbackForPreset: Boolean = false,
    val isFeedbackError: Boolean = false,
)

@HiltViewModel
class AppIconViewModel @Inject constructor(
    private val appIconManager: AppIconManager,
    private val companionRepository: CompanionRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val avatarSyncer: CompanionAvatarSyncer,
    private val hapticEngine: HapticFeedbackEngine,
    private val liveUpdatesController: LiveUpdatesController,
) : ViewModel() {

    private val internal = MutableStateFlow(AppIconUiState())
    private var previewJob: Job? = null
    private val previewVersion = AtomicLong()

    val uiState: StateFlow<AppIconUiState> = combine(
        internal,
        companionRepository.presence,
        privacySettingsRepository.settings,
    ) { state, presence, settings ->
        val customAvatar = settings.customAvatarPath.trim().takeIf { path ->
            path.isNotBlank() && File(path.removePrefix("file://")).isFile
        }.orEmpty()
        val liveAvatar = customAvatar
            .ifBlank { presence.avatarUrl.trim() }
            .ifBlank { avatarSyncer.getExistingCachedAvatarPath(settings.pairingId) }
        state.copy(
            pairingId = settings.pairingId,
            customPreviewBitmap = state.customPreviewBitmap.takeIf {
                state.previewOwner == null || state.previewOwner == settings.pairingId
            },
            companionAvatarUrl = liveAvatar,
            companionRoleName = presence.roleName,
            companionDisplayName = settings.customRoleAlias.trim().ifBlank { presence.roleName.trim() }.ifBlank { "伙伴" },
            hasSyncedCompanionAvatar = liveAvatar.isNotBlank(),
        )
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppIconUiState())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val supported = appIconManager.isPinShortcutSupported()
            internal.update {
                it.copy(
                    isPinSupported = supported,
                    activePreset = appIconManager.getCurrentPreset(),
                    customNotification = appIconManager.usingCustomNotification(),
                )
            }
        }
    }

    private fun selectNotification(preset: Boolean, commit: () -> Boolean): Job? {
        if (internal.value.isSaving) return null
        internal.update { it.copy(isSaving = true, feedbackMessage = null, feedbackForPreset = preset) }
        return viewModelScope.launch(Dispatchers.IO) {
            val saved = commit()
            val custom = appIconManager.usingCustomNotification()
            val current = appIconManager.getCurrentPreset()
            if (saved) liveUpdatesController.refreshActiveNotifications()
            internal.update {
                it.copy(
                    isSaving = false,
                    activePreset = current,
                    customNotification = custom,
                    isFeedbackError = !saved,
                    feedbackMessage = when {
                        !saved -> "图标未能保存，请重试"
                        custom -> "已用这张图作为通知头像"
                        else -> "已切换为「${current.title}」图标，通知头像跟随预设"
                    },
                )
            }
            hapticEngine.perform(if (saved) HapticEmotion.MOMENT_SENT else HapticEmotion.GENTLE_ALERT)
        }
    }

    fun selectPreset(preset: AppIconPreset): Job? =
        selectNotification(preset = true) { appIconManager.switchPreset(preset).isSuccess }

    fun usePreviewForNotifications(): Job? {
        val image = uiState.value.customPreviewBitmap ?: return null
        if (internal.value.isLoadingImage) return null
        return selectNotification(preset = false) { appIconManager.saveCustomBrandIcon(image) != null }
    }

    fun clearPreview() {
        previewVersion.incrementAndGet()
        previewJob?.cancel()
        internal.update { it.copy(customPreviewBitmap = null, previewOwner = null, isLoadingImage = false, feedbackMessage = null) }
    }

    fun loadFromGalleryUri(uri: Uri) = preview { appIconManager.loadBitmapFromUri(uri) }

    fun loadFromCompanionAvatar() {
        val current = uiState.value
        preview(current.pairingId) {
            appIconManager.loadSyncedCompanionAvatarBitmap(listOf(current.companionAvatarUrl), current.pairingId)
        }
    }

    private fun preview(owner: String? = null, load: suspend () -> Bitmap?) {
        val version = previewVersion.incrementAndGet()
        previewJob?.cancel()
        internal.update { it.copy(isLoadingImage = true, feedbackMessage = null, feedbackForPreset = false) }
        previewJob = viewModelScope.launch(Dispatchers.IO) {
            val loaded = load()
            val artwork = loaded?.let {
                try {
                    ensureActive()
                    if (owner == null) AppIconManager.createAdaptiveIconBitmap(it)
                    else AppIconManager.createCompanionAvatarAdaptiveBitmap(it)
                } finally {
                    it.recycle()
                }
            }
            ensureActive()
            if (version != previewVersion.get()) return@launch
            val current = owner == null || privacySettingsRepository.currentSettings().pairingId == owner
            internal.update {
                if (version != previewVersion.get()) it
                else it.copy(
                    isLoadingImage = false,
                    customPreviewBitmap = artwork.takeIf { current },
                    previewOwner = owner,
                    feedbackMessage = when {
                        !current -> "伙伴已切换，请重新选择"
                        artwork == null -> "无法读取这张图片，请重新选择"
                        else -> "仅预览，桌面与通知头像均未更改"
                    },
                    isFeedbackError = !current || artwork == null,
                )
            }
        }
    }

    fun pinCompanionAvatarDirectly(
        displayNameOverride: String? = null,
        preferredAvatarOverride: String? = null,
    ) {
        val state = uiState.value
        requestPin {
            val sources = listOf(preferredAvatarOverride.orEmpty(), state.companionAvatarUrl)
            val loaded = appIconManager.loadSyncedCompanionAvatarBitmap(sources, state.pairingId)
                ?: return@requestPin PinIconResult.Failed(AppIconManager.MSG_COMPANION_AVATAR_NOT_READY)
            try {
                if (state.pairingId != privacySettingsRepository.currentSettings().pairingId) {
                    PinIconResult.Failed("伙伴已切换，请重新选择")
                } else {
                    val label = displayNameOverride?.takeIf { it.isNotBlank() } ?: state.companionDisplayName
                    appIconManager.pinCompanionAvatarDesktopIcon(label, loaded)
                }
            } finally {
                loaded.recycle()
            }
        }
    }

    fun pinCustomIcon(label: String) {
        val bitmap = uiState.value.customPreviewBitmap ?: return
        requestPin { appIconManager.pinCustomDesktopIcon(label, bitmap) }
    }

    private fun requestPin(action: suspend () -> PinIconResult) {
        if (internal.value.isPinningCompanionAvatar || !internal.value.isPinSupported) return
        internal.update { it.copy(isPinningCompanionAvatar = true, feedbackMessage = null, feedbackForPreset = false) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { action() }
            val requested = result is PinIconResult.Requested
            internal.update {
                it.copy(
                    isPinningCompanionAvatar = false,
                    isFeedbackError = !requested,
                    feedbackMessage = when (result) {
                        is PinIconResult.Requested -> "已请求添加「${result.label}」到桌面，请在系统弹窗中确认"
                        is PinIconResult.Unsupported -> result.message
                        is PinIconResult.Failed -> result.message
                    },
                )
            }
            hapticEngine.perform(if (requested) HapticEmotion.CALL_CONNECT else HapticEmotion.GENTLE_ALERT)
        }
    }

    fun clearFeedback() {
        internal.update { it.copy(feedbackMessage = null) }
    }
}

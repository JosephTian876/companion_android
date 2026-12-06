package com.companion.space.feature.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class AppIconUiState(
    val activePreset: AppIconPreset = AppIconPreset.DEFAULT,
    val customPreviewBitmap: Bitmap? = null,
    val companionAvatarUrl: String = "",
    val companionRoleName: String = "",
    val companionDisplayName: String = "伙伴",
    val hasSyncedCompanionAvatar: Boolean = false,
    val isPinSupported: Boolean = true,
    val isLoadingImage: Boolean = false,
    val isPinningCompanionAvatar: Boolean = false,
    val feedbackMessage: String? = null,
    val isFeedbackError: Boolean = false,
)

private data class AppIconInternalState(
    val activePreset: AppIconPreset = AppIconPreset.DEFAULT,
    val customPreviewBitmap: Bitmap? = null,
    val isPinSupported: Boolean = true,
    val isLoadingImage: Boolean = false,
    val isPinningCompanionAvatar: Boolean = false,
    val feedbackMessage: String? = null,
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

    private val internal = MutableStateFlow(
        AppIconInternalState(
            activePreset = appIconManager.getCurrentPreset(),
            isPinSupported = appIconManager.isPinShortcutSupported(),
        ),
    )

    val uiState: StateFlow<AppIconUiState> = combine(
        internal,
        companionRepository.presence,
        privacySettingsRepository.settings,
    ) { state, presence, settings ->
        val customAvatar = settings.customAvatarPath.trim().takeIf { path ->
            path.isNotBlank() && File(path.removePrefix("file://")).let { it.exists() && it.length() > 0L }
        }.orEmpty()
        val liveAvatar = customAvatar
            .ifBlank { presence.avatarUrl.trim() }
            .ifBlank { avatarSyncer.getExistingCachedAvatarPath() }
        val displayName = settings.customRoleAlias.trim()
            .ifBlank { presence.roleName.trim() }
            .ifBlank { "伙伴" }
        AppIconUiState(
            activePreset = state.activePreset,
            customPreviewBitmap = state.customPreviewBitmap,
            companionAvatarUrl = liveAvatar,
            companionRoleName = presence.roleName,
            companionDisplayName = displayName,
            hasSyncedCompanionAvatar = liveAvatar.isNotBlank(),
            isPinSupported = state.isPinSupported,
            isLoadingImage = state.isLoadingImage,
            isPinningCompanionAvatar = state.isPinningCompanionAvatar,
            feedbackMessage = state.feedbackMessage,
            isFeedbackError = state.isFeedbackError,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppIconUiState(
            activePreset = appIconManager.getCurrentPreset(),
            isPinSupported = appIconManager.isPinShortcutSupported(),
        ),
    )

    init {
        viewModelScope.launch {
            val savedBitmap = withContext(Dispatchers.IO) {
                appIconManager.getCustomBrandIconFile()?.let { file ->
                    runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
                }
            }
            if (savedBitmap != null) {
                internal.update { it.copy(customPreviewBitmap = savedBitmap) }
            }
        }
    }

    fun selectPreset(preset: AppIconPreset) {
        if (preset == internal.value.activePreset) return
        val res = appIconManager.switchPreset(preset)
        if (res.isSuccess) {
            liveUpdatesController.refreshActiveNotifications()
            hapticEngine.perform(HapticEmotion.MOMENT_SENT)
            internal.update {
                it.copy(
                    activePreset = preset,
                    feedbackMessage = "已切换为「${preset.title}」图标，桌面与通知卡片头像已同步更新",
                    isFeedbackError = false,
                )
            }
        } else {
            hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
            internal.update {
                it.copy(
                    feedbackMessage = "切换应用图标失败，请稍后重试",
                    isFeedbackError = true,
                )
            }
        }
    }

    fun loadFromGalleryUri(uri: Uri) {
        viewModelScope.launch {
            internal.update { it.copy(isLoadingImage = true, feedbackMessage = null) }
            val loaded = appIconManager.loadBitmapFromUri(uri)
            if (loaded != null) {
                val cropped = withContext(Dispatchers.Default) {
                    AppIconManager.createAdaptiveIconBitmap(loaded)
                }
                if (cropped !== loaded) loaded.recycle()
                appIconManager.saveCustomBrandIcon(cropped)
                hapticEngine.perform(HapticEmotion.TAB_TICK)
                internal.update {
                    it.copy(
                        customPreviewBitmap = cropped,
                        isLoadingImage = false,
                        feedbackMessage = "已加载相册图片，点击下方按钮即可添加到手机桌面",
                        isFeedbackError = false,
                    )
                }
            } else {
                hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                internal.update {
                    it.copy(
                        isLoadingImage = false,
                        feedbackMessage = "无法读取所选图片，请换一张清晰照片重试",
                        isFeedbackError = true,
                    )
                }
            }
        }
    }

    fun loadFromCompanionAvatar() {
        val current = uiState.value
        val candidateSources = buildCompanionAvatarCandidates(current.companionAvatarUrl)
        if (candidateSources.isEmpty()) {
            hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
            internal.update {
                it.copy(
                    feedbackMessage = AppIconManager.MSG_COMPANION_AVATAR_NOT_READY,
                    isFeedbackError = true,
                )
            }
            return
        }
        viewModelScope.launch {
            internal.update { it.copy(isLoadingImage = true, feedbackMessage = null) }
            val loaded = appIconManager.loadSyncedCompanionAvatarBitmap(candidateSources)
            if (loaded != null) {
                val polished = withContext(Dispatchers.Default) {
                    AppIconManager.createCompanionAvatarAdaptiveBitmap(loaded)
                }
                if (polished !== loaded) loaded.recycle()
                withContext(Dispatchers.IO) {
                    appIconManager.saveCustomBrandIcon(polished)
                }
                hapticEngine.perform(HapticEmotion.TAB_TICK)
                internal.update {
                    it.copy(
                        customPreviewBitmap = polished,
                        isLoadingImage = false,
                        feedbackMessage = "已加载当前伙伴头像并完成微光润色，点击下方即可添加到桌面",
                        isFeedbackError = false,
                    )
                }
            } else {
                hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                internal.update {
                    it.copy(
                        isLoadingImage = false,
                        feedbackMessage = "暂时无法获取伙伴头像，你也可以从相册选择照片",
                        isFeedbackError = true,
                    )
                }
            }
        }
    }

    /**
     * 1-Click "用「<当前伙伴名>」头像设为桌面图标":
     * Automatically loads the live synced companion avatar (from local custom crop, live presence,
     * or `CompanionAvatarSyncer` disk cache), applies adaptive squircle + botanical rim polish,
     * and pins a home-screen shortcut labeled cleanly with the companion's display name (or `"陪伴空间"`).
     */
    fun pinCompanionAvatarDirectly(
        displayNameOverride: String? = null,
        preferredAvatarOverride: String? = null,
    ) {
        if (internal.value.isPinningCompanionAvatar) return
        val snapshot = uiState.value
        val effectiveDisplayName = displayNameOverride?.trim().takeIf { !it.isNullOrBlank() }
            ?: snapshot.companionDisplayName
        val candidateSources = buildCompanionAvatarCandidates(
            preferredAvatarOverride.orEmpty(),
            snapshot.companionAvatarUrl,
        )
        if (candidateSources.isEmpty()) {
            hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
            internal.update {
                it.copy(
                    feedbackMessage = AppIconManager.MSG_COMPANION_AVATAR_NOT_READY,
                    isFeedbackError = true,
                )
            }
            return
        }
        viewModelScope.launch {
            internal.update {
                it.copy(
                    isPinningCompanionAvatar = true,
                    feedbackMessage = null,
                )
            }
            val loaded = appIconManager.loadSyncedCompanionAvatarBitmap(candidateSources)
            if (loaded == null) {
                hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                internal.update {
                    it.copy(
                        isPinningCompanionAvatar = false,
                        feedbackMessage = AppIconManager.MSG_COMPANION_AVATAR_NOT_READY,
                        isFeedbackError = true,
                    )
                }
                return@launch
            }

            val result = withContext(Dispatchers.Default) {
                appIconManager.pinCompanionAvatarDesktopIcon(
                    companionDisplayName = effectiveDisplayName,
                    sourceBitmap = loaded,
                )
            }
            loaded.recycle()
            liveUpdatesController.refreshActiveNotifications()

            val previewBitmap = withContext(Dispatchers.IO) {
                appIconManager.getCustomBrandIconFile()?.let { file ->
                    runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
                }
            }

            when (result) {
                is PinIconResult.Requested -> {
                    hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                    internal.update {
                        it.copy(
                            customPreviewBitmap = previewBitmap ?: it.customPreviewBitmap,
                            isPinningCompanionAvatar = false,
                            feedbackMessage = "已发起添加「${result.label}」伙伴头像桌面图标，请在系统弹窗中确认",
                            isFeedbackError = false,
                        )
                    }
                }

                is PinIconResult.Unsupported -> {
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    internal.update {
                        it.copy(
                            customPreviewBitmap = previewBitmap ?: it.customPreviewBitmap,
                            isPinningCompanionAvatar = false,
                            feedbackMessage = result.message,
                            isFeedbackError = true,
                        )
                    }
                }

                is PinIconResult.Failed -> {
                    hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    internal.update {
                        it.copy(
                            customPreviewBitmap = previewBitmap ?: it.customPreviewBitmap,
                            isPinningCompanionAvatar = false,
                            feedbackMessage = result.message,
                            isFeedbackError = true,
                        )
                    }
                }
            }
        }
    }

    fun pinCustomIcon(label: String) {
        val bitmap = internal.value.customPreviewBitmap
        if (bitmap == null) {
            hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
            internal.update {
                it.copy(
                    feedbackMessage = "请先从相册选一张图片，或点击使用当前伙伴头像",
                    isFeedbackError = true,
                )
            }
            return
        }
        when (val result = appIconManager.pinCustomDesktopIcon(label, bitmap)) {
            is PinIconResult.Requested -> {
                liveUpdatesController.refreshActiveNotifications()
                hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                internal.update {
                    it.copy(
                        feedbackMessage = "已向桌面发起添加「${result.label}」图标，请在系统弹窗中确认",
                        isFeedbackError = false,
                    )
                }
            }

            is PinIconResult.Unsupported -> {
                hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                internal.update {
                    it.copy(
                        feedbackMessage = result.message,
                        isFeedbackError = true,
                    )
                }
            }

            is PinIconResult.Failed -> {
                hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                internal.update {
                    it.copy(
                        feedbackMessage = result.message,
                        isFeedbackError = true,
                    )
                }
            }
        }
    }

    fun clearFeedback() {
        internal.update { it.copy(feedbackMessage = null) }
    }

    private fun buildCompanionAvatarCandidates(vararg sources: String): List<String> =
        buildList {
            sources.forEach { src ->
                val clean = src.trim()
                if (clean.isNotEmpty() && !contains(clean)) add(clean)
            }
            val cached = avatarSyncer.getExistingCachedAvatarPath()
            if (cached.isNotEmpty() && !contains(cached)) add(cached)
        }
}

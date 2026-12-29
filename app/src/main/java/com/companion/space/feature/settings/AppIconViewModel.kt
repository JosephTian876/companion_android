package com.companion.space.feature.settings

import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.space.core.icon.AppIconManager
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.icon.PinIconResult
import com.companion.space.core.icon.ShortcutPermissionGuide
import com.companion.space.core.icon.ShortcutPermissionHelper
import com.companion.space.core.icon.ShortcutPermissionState
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

data class AppIconUiState(
    val activePreset: AppIconPreset = AppIconPreset.DEFAULT,
    val pendingPreset: AppIconPreset? = null,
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
    val shortcutPermissionGuide: ShortcutPermissionGuide? = null,
    val feedbackMessage: String? = null,
    val feedbackForPreset: Boolean = false,
    val isFeedbackError: Boolean = false,
)

@HiltViewModel
class AppIconViewModel internal constructor(
    private val appIconManager: AppIconManager,
    private val companionRepository: CompanionRepository,
    private val privacySettingsRepository: PrivacySettingsRepository,
    private val avatarSyncer: CompanionAvatarSyncer,
    private val hapticEngine: HapticFeedbackEngine,
    private val liveUpdatesController: LiveUpdatesController,
    private val pinTimeoutMs: Long,
    private val pinGraceMs: Long,
) : ViewModel() {

    @Inject
    constructor(
        appIconManager: AppIconManager,
        companionRepository: CompanionRepository,
        privacySettingsRepository: PrivacySettingsRepository,
        avatarSyncer: CompanionAvatarSyncer,
        hapticEngine: HapticFeedbackEngine,
        liveUpdatesController: LiveUpdatesController,
    ) : this(
        appIconManager = appIconManager,
        companionRepository = companionRepository,
        privacySettingsRepository = privacySettingsRepository,
        avatarSyncer = avatarSyncer,
        hapticEngine = hapticEngine,
        liveUpdatesController = liveUpdatesController,
        pinTimeoutMs = ShortcutPermissionHelper.PIN_CONFIRMATION_TIMEOUT_MS,
        pinGraceMs = ShortcutPermissionHelper.PIN_RECEIVER_GRACE_MS,
    )

    private val internal = MutableStateFlow(AppIconUiState())
    private var previewJob: Job? = null
    private var pinMonitorJob: Job? = null
    private var activePinCleanup: (() -> Unit)? = null
    private val previewVersion = AtomicLong()
    private val pinRequestSeq = AtomicLong()
    private val hostPausedDuringPin = AtomicBoolean(false)
    private val lastResumeRefreshMs = AtomicLong(0L)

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
        refreshIconState()
    }

    fun onHostPaused() {
        hostPausedDuringPin.set(true)
    }

    fun onHostResumed() {
        AppIconManager.resetExternalActivityFlow()
        val now = SystemClock.elapsedRealtime()
        val prev = lastResumeRefreshMs.get()
        if (prev != 0L && now - prev < RESUME_REFRESH_COALESCE_MS) return
        if (!lastResumeRefreshMs.compareAndSet(prev, now)) return
        refreshIconState()
    }

    private fun refreshIconState() {
        viewModelScope.launch(Dispatchers.IO) {
            val supported = appIconManager.isPinShortcutSupported()
            val current = appIconManager.getCurrentPreset()
            val pending = appIconManager.getPendingPreset()?.takeIf { appIconManager.hasPendingPresetSwitch() }
            val permState = appIconManager.checkShortcutPermission()
            internal.update { prev ->
                val clearGuide = permState == ShortcutPermissionState.ALLOWED && prev.shortcutPermissionGuide != null
                prev.copy(
                    isPinSupported = supported,
                    activePreset = current,
                    pendingPreset = pending,
                    customNotification = appIconManager.usingCustomNotification(),
                    shortcutPermissionGuide = if (clearGuide) null else prev.shortcutPermissionGuide,
                    feedbackMessage = if (clearGuide) "已开启桌面快捷方式权限，现在可以添加到桌面啦" else prev.feedbackMessage,
                    isFeedbackError = if (clearGuide) false else prev.isFeedbackError,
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
            val pending = appIconManager.getPendingPreset()?.takeIf { appIconManager.hasPendingPresetSwitch() }
            if (saved) liveUpdatesController.refreshActiveNotifications()
            internal.update {
                it.copy(
                    isSaving = false,
                    activePreset = current,
                    pendingPreset = pending,
                    customNotification = custom,
                    isFeedbackError = !saved,
                    feedbackMessage = when {
                        !saved -> "图标未能保存，请重试"
                        custom -> "已用这张图作为通知头像"
                        pending != null -> "图标已设为「${current.title}」，切回桌面后将自动无感生效"
                        else -> "已保持「${current.title}」图标，通知头像跟随预设"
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

    /** Applies a `432x432` full-bleed cropped bitmap produced by [FullScreenImageCropDialog]. */
    fun applyCroppedCustomPreview(croppedBitmap: Bitmap) {
        previewVersion.incrementAndGet()
        previewJob?.cancel()
        internal.update {
            it.copy(
                isLoadingImage = false,
                customPreviewBitmap = croppedBitmap,
                previewOwner = null,
                feedbackMessage = "裁切已就绪，可添加到手机桌面或用作通知头像",
                feedbackForPreset = false,
                isFeedbackError = false,
            )
        }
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
                        else -> "已载入满幅图标预览，点击预览图可微调裁切"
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
        requestPin { requestId ->
            val sources = listOf(preferredAvatarOverride.orEmpty(), state.companionAvatarUrl)
            val loaded = appIconManager.loadSyncedCompanionAvatarBitmap(sources, state.pairingId)
                ?: return@requestPin PinIconResult.Failed(AppIconManager.MSG_COMPANION_AVATAR_NOT_READY)
            try {
                if (state.pairingId != privacySettingsRepository.currentSettings().pairingId) {
                    PinIconResult.Failed("伙伴已切换，请重新选择")
                } else {
                    val label = displayNameOverride?.takeIf { it.isNotBlank() } ?: state.companionDisplayName
                    appIconManager.pinCompanionAvatarDesktopIcon(label, loaded, requestId)
                }
            } finally {
                loaded.recycle()
            }
        }
    }

    fun pinCustomIcon(label: String) {
        val bitmap = uiState.value.customPreviewBitmap ?: internal.value.customPreviewBitmap ?: return
        requestPin { requestId -> appIconManager.pinCustomDesktopIcon(label, bitmap, requestId) }
    }

    private fun requestPin(action: suspend (requestId: String) -> PinIconResult) {
        if (internal.value.isPinningCompanionAvatar) return
        if (!internal.value.isPinSupported) {
            internal.update {
                it.copy(
                    isFeedbackError = true,
                    feedbackForPreset = false,
                    feedbackMessage = AppIconManager.MSG_PIN_UNSUPPORTED,
                    shortcutPermissionGuide = ShortcutPermissionHelper.buildGuide(timedOutAfterRequest = false),
                )
            }
            hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
            return
        }
        cancelPinMonitor()
        hostPausedDuringPin.set(false)
        val requestSeq = pinRequestSeq.incrementAndGet()
        fun isCurrentRequest(): Boolean = pinRequestSeq.get() == requestSeq
        internal.update {
            it.copy(
                isPinningCompanionAvatar = true,
                feedbackMessage = null,
                feedbackForPreset = false,
                shortcutPermissionGuide = null,
            )
        }
        val requestId = UUID.randomUUID().toString()
        val confirmed = CompletableDeferred<Boolean>()
        val cleanup = appIconManager.registerPinResultListener(requestId) {
            confirmed.complete(true)
        }
        activePinCleanup = cleanup

        pinMonitorJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { action(requestId) }
                if (!isCurrentRequest()) return@launch
                when (result) {
                    is PinIconResult.PermissionDenied -> {
                        cleanup()
                        internal.update {
                            it.copy(
                                isPinningCompanionAvatar = false,
                                isFeedbackError = true,
                                feedbackMessage = result.guide.message,
                                shortcutPermissionGuide = result.guide,
                            )
                        }
                        hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    }

                    is PinIconResult.Unsupported -> {
                        cleanup()
                        internal.update {
                            it.copy(
                                isPinningCompanionAvatar = false,
                                isFeedbackError = true,
                                feedbackMessage = result.message,
                                shortcutPermissionGuide = ShortcutPermissionHelper.buildGuide(timedOutAfterRequest = false),
                            )
                        }
                        hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    }

                    is PinIconResult.Failed -> {
                        cleanup()
                        val showGuide = result.message == AppIconManager.MSG_PIN_FAILED
                        internal.update {
                            it.copy(
                                isPinningCompanionAvatar = false,
                                isFeedbackError = true,
                                feedbackMessage = result.message,
                                shortcutPermissionGuide = if (showGuide) {
                                    ShortcutPermissionHelper.buildGuide(timedOutAfterRequest = true)
                                } else {
                                    null
                                },
                            )
                        }
                        hapticEngine.perform(HapticEmotion.GENTLE_ALERT)
                    }

                    is PinIconResult.Requested -> {
                        internal.update {
                            it.copy(
                                isPinningCompanionAvatar = false,
                                isFeedbackError = false,
                                feedbackMessage = "正在等待桌面确认添加「${result.label}」…",
                            )
                        }
                        val quickConfirmed = withTimeoutOrNull(pinTimeoutMs) { confirmed.await() } == true
                        if (!isCurrentRequest()) return@launch
                        if (quickConfirmed) {
                            internal.update {
                                it.copy(
                                    isFeedbackError = false,
                                    shortcutPermissionGuide = null,
                                    feedbackMessage = "已成功将「${result.label}」添加到手机桌面",
                                )
                            }
                            hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                        } else if (hostPausedDuringPin.get()) {
                            // Host paused/lost focus -> real system pin dialog appeared (or MIUI ASK prompt);
                            // wait calmly through the grace window without firing a false error or vibration.
                            val lateConfirmed = withTimeoutOrNull(pinGraceMs) { confirmed.await() } == true
                            if (!isCurrentRequest()) return@launch
                            if (lateConfirmed) {
                                internal.update {
                                    it.copy(
                                        isFeedbackError = false,
                                        shortcutPermissionGuide = null,
                                        feedbackMessage = "已成功将「${result.label}」添加到手机桌面",
                                    )
                                }
                                hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                            } else {
                                internal.update {
                                    it.copy(
                                        isFeedbackError = false,
                                        feedbackMessage = "未收到桌面添加确认，如需添加可再次点击",
                                    )
                                }
                            }
                        } else {
                            // Host remained continuously focused/resumed with zero callback -> silent OEM drop:
                            // surface permission guide immediately, while still listening during grace window
                            // in case a slow system dialog confirms afterwards.
                            val guide = ShortcutPermissionHelper.buildGuide(timedOutAfterRequest = true)
                            internal.update {
                                it.copy(
                                    isFeedbackError = true,
                                    shortcutPermissionGuide = guide,
                                    feedbackMessage = "桌面未弹出或未返回确认，请开启「桌面快捷方式」权限后重试",
                                )
                            }
                            hapticEngine.perform(HapticEmotion.GENTLE_ALERT)

                            val lateConfirmed = withTimeoutOrNull(pinGraceMs) { confirmed.await() } == true
                            if (!isCurrentRequest()) return@launch
                            if (lateConfirmed) {
                                internal.update {
                                    it.copy(
                                        isFeedbackError = false,
                                        shortcutPermissionGuide = null,
                                        feedbackMessage = "已成功将「${result.label}」添加到手机桌面",
                                    )
                                }
                                hapticEngine.perform(HapticEmotion.CALL_CONNECT)
                            }
                        }
                    }
                }
            } finally {
                cleanup()
                if (activePinCleanup === cleanup) {
                    activePinCleanup = null
                }
                if (isCurrentRequest()) {
                    internal.update { it.copy(isPinningCompanionAvatar = false) }
                }
            }
        }
    }

    private fun cancelPinMonitor() {
        pinRequestSeq.incrementAndGet()
        pinMonitorJob?.cancel()
        pinMonitorJob = null
        activePinCleanup?.invoke()
        activePinCleanup = null
    }

    fun dismissPermissionGuide() {
        internal.update { it.copy(shortcutPermissionGuide = null) }
    }

    fun clearFeedback() {
        internal.update { it.copy(feedbackMessage = null) }
    }

    override fun onCleared() {
        cancelPinMonitor()
        super.onCleared()
    }

    private companion object {
        const val RESUME_REFRESH_COALESCE_MS = 150L
    }
}

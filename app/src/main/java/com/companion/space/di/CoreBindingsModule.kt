package com.companion.space.di

import com.companion.space.core.audio.AndroidTogetherMediaServiceController
import com.companion.space.core.audio.AudioDuckingController
import com.companion.space.core.audio.FullDuplexAudioEngine
import com.companion.space.core.audio.LocalBookImporter
import com.companion.space.core.haptics.HapticEmotionEngine
import com.companion.space.core.model.BookFileImporter
import com.companion.space.core.model.CallSessionController
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.SystemPermissionChecker
import com.companion.space.core.model.TogetherMediaServiceController
import com.companion.space.core.model.TravelCompanionController
import com.companion.space.core.model.WatchDuckingSessionController
import com.companion.space.core.notifications.LiveUpdateNotificationManager
import com.companion.space.core.security.AndroidSystemPermissionChecker
import com.companion.space.core.travel.TravelCompanionCoordinator
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class CoreBindingsModule {

    @Binds
    @Singleton
    abstract fun bindHapticFeedbackEngine(impl: HapticEmotionEngine): HapticFeedbackEngine

    @Binds
    abstract fun bindCallSessionController(impl: FullDuplexAudioEngine): CallSessionController

    @Binds
    abstract fun bindWatchDuckingSessionController(impl: AudioDuckingController): WatchDuckingSessionController

    @Binds
    @Singleton
    abstract fun bindBookFileImporter(impl: LocalBookImporter): BookFileImporter

    @Binds
    @Singleton
    abstract fun bindLiveUpdatesController(impl: LiveUpdateNotificationManager): LiveUpdatesController

    @Binds
    @Singleton
    abstract fun bindSystemPermissionChecker(impl: AndroidSystemPermissionChecker): SystemPermissionChecker

    @Binds
    @Singleton
    abstract fun bindTravelCompanionController(impl: TravelCompanionCoordinator): TravelCompanionController

    @Binds
    @Singleton
    abstract fun bindTogetherMediaServiceController(
        impl: AndroidTogetherMediaServiceController,
    ): TogetherMediaServiceController
}

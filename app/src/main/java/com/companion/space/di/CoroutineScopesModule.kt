package com.companion.space.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * Application-lifetime IO [CoroutineScope] bound to [SingletonComponent].
 *
 * Used for fire-and-forget teardown / cleanup calls (such as game room `/leave`)
 * that MUST survive `ViewModel.onCleared()` when `NavBackStackEntry` pops synchronously.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationIoScope

@Module
@InstallIn(SingletonComponent::class)
object CoroutineScopesModule {

    @Provides
    @Singleton
    @ApplicationIoScope
    fun provideApplicationIoScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

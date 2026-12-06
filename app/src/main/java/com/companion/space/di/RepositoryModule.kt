package com.companion.space.di

import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.DiagnosticsRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocalJournalRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.MomentRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.data.repository.TogetherRepository
import com.companion.space.data.repository.impl.AuthRepositoryImpl
import com.companion.space.data.repository.impl.CompanionRepositoryImpl
import com.companion.space.data.repository.impl.DiagnosticsRepositoryImpl
import com.companion.space.data.repository.impl.HealthTelemetryRepositoryImpl
import com.companion.space.data.repository.impl.LocalJournalRepositoryImpl
import com.companion.space.data.repository.impl.LocationRepositoryImpl
import com.companion.space.data.repository.impl.MomentRepositoryImpl
import com.companion.space.data.repository.impl.PrivacySettingsRepositoryImpl
import com.companion.space.data.repository.impl.TogetherRepositoryImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindPrivacySettingsRepository(impl: PrivacySettingsRepositoryImpl): PrivacySettingsRepository

    @Binds
    @Singleton
    abstract fun bindAuthRepository(impl: AuthRepositoryImpl): AuthRepository

    @Binds
    @Singleton
    abstract fun bindCompanionRepository(impl: CompanionRepositoryImpl): CompanionRepository

    @Binds
    @Singleton
    abstract fun bindLocationRepository(impl: LocationRepositoryImpl): LocationRepository

    @Binds
    @Singleton
    abstract fun bindMomentRepository(impl: MomentRepositoryImpl): MomentRepository

    @Binds
    @Singleton
    abstract fun bindTogetherRepository(impl: TogetherRepositoryImpl): TogetherRepository

    @Binds
    @Singleton
    abstract fun bindLocalJournalRepository(impl: LocalJournalRepositoryImpl): LocalJournalRepository

    @Binds
    @Singleton
    abstract fun bindHealthTelemetryRepository(impl: HealthTelemetryRepositoryImpl): HealthTelemetryRepository

    @Binds
    @Singleton
    abstract fun bindDiagnosticsRepository(impl: DiagnosticsRepositoryImpl): DiagnosticsRepository
}

package com.companion.space.di

import com.companion.space.core.network.AuthGatewayApi
import com.companion.space.core.network.CompanionGatewayApi
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.network.MapGatewayApi
import com.companion.space.core.network.TogetherGatewayApi
import com.companion.space.core.security.AuthOriginCaptureInterceptor
import com.companion.space.core.security.CrossOriginAuthHeaderStripInterceptor
import com.companion.space.core.security.PrivateCleartextGuardInterceptor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(
        authOriginCaptureInterceptor: AuthOriginCaptureInterceptor,
        crossOriginAuthHeaderStripInterceptor: CrossOriginAuthHeaderStripInterceptor,
        privateCleartextGuardInterceptor: PrivateCleartextGuardInterceptor,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(authOriginCaptureInterceptor)
        .addNetworkInterceptor(crossOriginAuthHeaderStripInterceptor)
        .addNetworkInterceptor(privateCleartextGuardInterceptor)
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(30L, TimeUnit.SECONDS)
        .writeTimeout(30L, TimeUnit.SECONDS)
        .pingInterval(25L, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Provides
    @Singleton
    fun provideAuthGatewayApi(client: GatewayApiClient): AuthGatewayApi = client.auth

    @Provides
    @Singleton
    fun provideCompanionGatewayApi(client: GatewayApiClient): CompanionGatewayApi = client.companion

    @Provides
    @Singleton
    fun provideTogetherGatewayApi(client: GatewayApiClient): TogetherGatewayApi = client.together

    @Provides
    @Singleton
    fun provideMapGatewayApi(client: GatewayApiClient): MapGatewayApi = client.map
}

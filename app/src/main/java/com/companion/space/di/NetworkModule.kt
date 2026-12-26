package com.companion.space.di

import android.content.Context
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
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * Qualifier for the WebView/static-asset derived [OkHttpClient] backed by a bounded 48 MiB
 * HTTP disk cache (`map_webview_http_cache`) sharing the singleton connection pool & security
 * interceptors so offline static assets, cached map tiles, and `/game-assets/` serve cleanly
 * from disk instead of synthetic 503 responses.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class WebViewCacheClient

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    const val WEBVIEW_HTTP_CACHE_DIR = "map_webview_http_cache"
    const val WEBVIEW_HTTP_CACHE_MAX_BYTES = 48L * 1024L * 1024L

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
    @WebViewCacheClient
    fun provideWebViewCachedOkHttpClient(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
    ): OkHttpClient = createWebViewCachedOkHttpClient(context.cacheDir, okHttpClient)

    fun createWebViewCachedOkHttpClient(
        cacheRootDir: File,
        baseClient: OkHttpClient,
        maxBytes: Long = WEBVIEW_HTTP_CACHE_MAX_BYTES,
    ): OkHttpClient {
        val dir = File(cacheRootDir, WEBVIEW_HTTP_CACHE_DIR)
        return baseClient.newBuilder()
            .cache(Cache(dir, maxBytes))
            .build()
    }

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

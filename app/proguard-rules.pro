# ProGuard / R8 rules for Companion Space (com.companion.space)
# Surgically tuned for release & releaseLite (<= 5.0 MB) builds:
# protects all reflection/serialization/DI/bridge entry points without blocking R8 shrinking.

-keepattributes *Annotation*, InnerClasses, SourceFile, LineNumberTable

# -------------------------------------------------------------------------
# 1. kotlinx.serialization (exact @Serializable models & serializers only)
# -------------------------------------------------------------------------
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.companion.space.**$$serializer { *; }
-keepclasseswithmembers class com.companion.space.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.companion.space.core.model.**$$serializer { *; }
-keepclassmembers class com.companion.space.core.model.** {
    *** Companion;
}
-keep,includedescriptorclasses class com.companion.space.core.security.VaultTokens { *; }
-keepclassmembers class com.companion.space.core.security.VaultTokens {
    *** Companion;
}
-keep,includedescriptorclasses class com.companion.space.core.network.PersonaInfo { *; }
-keepclassmembers class com.companion.space.core.network.PersonaInfo {
    *** Companion;
}
-keep,includedescriptorclasses class com.companion.space.widget.WidgetDisplaySnapshot { *; }
-keepclassmembers class com.companion.space.widget.WidgetDisplaySnapshot {
    *** Companion;
}
-keep,includedescriptorclasses class com.companion.space.core.backup.**$$serializer { *; }
-keepclassmembers class com.companion.space.core.backup.** {
    *** Companion;
}

# -------------------------------------------------------------------------
# 2. Room entities & Database implementations
# -------------------------------------------------------------------------
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# -------------------------------------------------------------------------
# 3. Hilt @EntryPoint & WorkManager @HiltWorker (Hilt AAR supplies core DI rules)
# -------------------------------------------------------------------------
-keep @dagger.hilt.EntryPoint interface * { *; }
-keep @androidx.hilt.work.HiltWorker class * {
    public <init>(...);
}

# -------------------------------------------------------------------------
# 4. OkHttp, Okio & Coroutines
# -------------------------------------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# -------------------------------------------------------------------------
# 5. Jetpack Glance Desktop Widgets & Quick Settings Tiles
# -------------------------------------------------------------------------
-keep class com.companion.space.widget.CompanionMiniWidgetReceiver { *; }
-keep class com.companion.space.widget.CompanionDualCityWidgetReceiver { *; }
-keep class com.companion.space.widget.CompanionDashboardWidgetReceiver { *; }
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>(...);
}
-keep class com.companion.space.tile.*TileService { *; }

# -------------------------------------------------------------------------
# 6. WebView @JavascriptInterface bridges (GameRoomBridge, CompanionAndroidBridge)
# -------------------------------------------------------------------------
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# -------------------------------------------------------------------------
# 7. Strip verbose/debug logs in minified release builds (keep warn/error)
# -------------------------------------------------------------------------
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# -------------------------------------------------------------------------
# 8. Health Connect, CameraX & Media3 optional platform classes
# -------------------------------------------------------------------------
-dontwarn androidx.health.connect.**
-dontwarn androidx.camera.**
-dontwarn androidx.media3.**

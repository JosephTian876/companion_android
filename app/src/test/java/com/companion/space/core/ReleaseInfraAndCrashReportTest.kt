package com.companion.space.core

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.companion.space.BuildConfig
import com.companion.space.core.icon.AppIconPreset
import com.companion.space.core.security.CrashReportStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * PR-A6 single-APK release infrastructure & diagnosable crash report tests:
 * 1. `.debug` applicationIdSuffix coexistence + FileProvider `${applicationId}` alignment + single APK + preserved anime icon.
 * 2. CrashReportStore preserves versionName/versionCode, Android SDK, sanitized `throwable.cause` chain, and retraceable frames with zero PII/URL/token leaks.
 * 3. `.github/workflows/release.yml` enforces tag trigger, dual-mode signing validation (signed publish with secrets, verification-only local-release guidance without secrets, fail-fast on partial secrets), tag↔versionName check, vital lint, OkHttp NOTICE check, mapping.txt archive, <=5.8 MiB APK size gate, and SHA256SUMS.txt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReleaseInfraAndCrashReportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun debugCoexistenceFileProviderSingleApkAndAnimeIconInvariants_hold() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.companion.space.debug", BuildConfig.APPLICATION_ID)
        assertEquals("com.companion.space.debug", context.packageName)

        val repoRoot = resolveRepoRoot()
        val buildGradle = File(repoRoot, "app/build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(
            "debug buildType must set applicationIdSuffix = \".debug\" for side-by-side coexistence with release",
            buildGradle.contains("applicationIdSuffix = \".debug\""),
        )
        assertFalse(
            "Single-APK policy forbids splitting productFlavors",
            buildGradle.contains("productFlavors"),
        )

        val manifest = File(repoRoot, "app/src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(
            "FileProvider authority must dynamically track \${applicationId}.fileprovider",
            manifest.contains("android:authorities=\"\${applicationId}.fileprovider\""),
        )
        assertTrue(
            "InitializationProvider authority must dynamically track \${applicationId}.androidx-startup",
            manifest.contains("android:authorities=\"\${applicationId}.androidx-startup\""),
        )
        assertTrue(
            "KazusaCompanionIconAlias must remain intact in AndroidManifest.xml",
            manifest.contains("android:name=\".KazusaCompanionIconAlias\""),
        )
        assertEquals(".KazusaCompanionIconAlias", AppIconPreset.KAZUSA_COMPANION.aliasSuffix)
        assertEquals("冬马和纱", AppIconPreset.KAZUSA_COMPANION.title)

        // All FileProvider.getUriForFile callers must use context.packageName (which equals applicationId)
        val bridgeSrc = File(repoRoot, "app/src/main/java/com/companion/space/feature/map/CompanionAndroidBridge.kt").readText(Charsets.UTF_8)
        val momentSrc = File(repoRoot, "app/src/main/java/com/companion/space/feature/moment/MomentSnapSheet.kt").readText(Charsets.UTF_8)
        assertTrue(bridgeSrc.contains("\"\${context.packageName}.fileprovider\""))
        assertTrue(momentSrc.contains("\"\${context.packageName}.fileprovider\""))
    }

    @Test
    fun crashReportStore_includesVersionSdkAndSanitizedCauseChainWithoutPrivacyLeaks() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val isolatedFilesDir = tempFolder.newFolder("crash_files")
        val testContext = object : ContextWrapper(baseContext) {
            override fun getFilesDir(): File = isolatedFilesDir
        }

        val rootCause = FileNotFoundException(
            "Missing /data/user/0/com.companion.space/files/private_note.jpg for alice@example.com lat=31.230456",
        )
        val middleCause = IOException(
            "Failed https://my-home.tailnet.ts.net:6322/map?token=tok_secret_123456789012345678901234567890 " +
                "Authorization: Bearer bearer_secret_abcdefghijklmnopqrstuvwxyz123456 at 192.168.1.55 " +
                "JSON input: {\"diary\":\"私密日记全文不应该出现在崩溃日志里\"}",
            rootCause,
        )
        val topError = IllegalStateException("Sync failed cookie=mc_map_sid=supersecret", middleCause)

        CrashReportStore.writeCrashReport(testContext, threadName = "main", throwable = topError)
        val stored = CrashReportStore.readLastCrashReport(testContext)
        assertNotNull("Crash report must be persisted and readable", stored)
        val report = stored!!

        // Version, SDK, thread, exception, and full cause chain must be preserved
        assertTrue("Report must contain VERSION_NAME", report.contains(BuildConfig.VERSION_NAME))
        assertTrue("Report must contain VERSION_CODE", report.contains("(${BuildConfig.VERSION_CODE})"))
        assertTrue("Report must contain Android API SDK level", report.contains("API ${Build.VERSION.SDK_INT}"))
        assertTrue("Report must contain main thread marker", report.contains("主线程"))
        assertTrue("Report must contain top exception class", report.contains("java.lang.IllegalStateException"))
        assertTrue("Report must contain middle cause in Caused by chain", report.contains("Caused by: java.io.IOException"))
        assertTrue("Report must contain root cause in Caused by chain", report.contains("Caused by: java.io.FileNotFoundException"))
        assertTrue("Report must contain retrace-friendly stack frames", report.contains("    at "))

        // Zero leaks of URLs, tokens, cookies, IPs, file paths, emails, coordinates, or raw JSON payloads
        val forbiddenTokens = listOf(
            "my-home.tailnet.ts.net",
            "tok_secret_123456789012345678901234567890",
            "bearer_secret_abcdefghijklmnopqrstuvwxyz123456",
            "192.168.1.55",
            "mc_map_sid=supersecret",
            "private_note.jpg",
            "/data/user/0/",
            "alice@example.com",
            "31.230456",
            "私密日记全文不应该出现在崩溃日志里",
        )
        for (secret in forbiddenTokens) {
            assertFalse("Crash report leaked forbidden sensitive text: $secret\n$report", report.contains(secret))
        }

        // Circular cause chains must terminate cleanly without StackOverflowError
        val cycleA = RuntimeException("cycle A")
        val cycleB = IllegalArgumentException("cycle B", cycleA)
        cycleA.initCause(cycleB)
        val cycleReport = CrashReportStore.formatCrashReport("worker-1", cycleA)
        assertTrue(cycleReport.contains("后台线程"))
        assertTrue(cycleReport.contains("java.lang.RuntimeException"))
        assertTrue(cycleReport.contains("Caused by: java.lang.IllegalArgumentException"))

        // P2-1: Deep R8-obfuscated app frames past top lead frames MUST be retained for Retrace!
        val syntheticFrames = buildList {
            repeat(20) { idx ->
                add(StackTraceElement("androidx.compose.runtime.ComposerImpl", "recompose$idx", "Composer.kt", 100 + idx))
            }
            add(StackTraceElement("y5.d0", "invokeSuspend", "SourceFile", 42))
            add(StackTraceElement("K5.s", "run", "SourceFile", 88))
        }.toTypedArray()
        val obfuscatedErr = IllegalStateException("obfuscated boom").apply { stackTrace = syntheticFrames }
        val obfReport = CrashReportStore.formatCrashReport("main", obfuscatedErr)
        assertTrue("Deep R8 obfuscated frame y5.d0 must be retained:\n$obfReport", obfReport.contains("at y5.d0.invokeSuspend(SourceFile:42)"))
        assertTrue("Deep R8 obfuscated frame K5.s must be retained:\n$obfReport", obfReport.contains("at K5.s.run(SourceFile:88)"))

        val proguard = File(resolveRepoRoot(), "app/proguard-rules.pro").readText(Charsets.UTF_8)
        assertTrue("proguard-rules.pro should preserve com.companion.space package names", proguard.contains("-keeppackagenames com.companion.space.**"))
    }

    @Test
    fun releaseWorkflow_enforcesTagTriggerDualModeSigningTagMatchLintNoticeMappingSizeGateAndSha256() {
        val workflowFile = File(resolveRepoRoot(), ".github/workflows/release.yml")
        assertTrue(".github/workflows/release.yml must exist", workflowFile.isFile)
        val yaml = workflowFile.readText(Charsets.UTF_8)

        assertTrue("release.yml must trigger on version tags", yaml.contains("tags:") && yaml.contains("\"v*\""))
        assertFalse("release.yml must not run on pull_request CI", yaml.contains("pull_request:"))
        assertTrue(
            "release.yml must detect full/zero/partial signing secrets and fail fast on incomplete secrets",
            yaml.contains("has_signing_secrets=true") &&
                yaml.contains("has_signing_secrets=false") &&
                yaml.contains("Incomplete release signing secrets") &&
                yaml.contains("exit 1"),
        )
        assertTrue(
            "release.yml must verify Git tag matches app/build.gradle.kts versionName",
            yaml.contains("TAG_VER") && yaml.contains("GRADLE_VER"),
        )
        assertTrue(
            "release.yml must run lintVitalReleaseLite before assembling APK",
            yaml.contains(":app:lintVitalReleaseLite"),
        )
        assertTrue(
            "release.yml signed mode must assemble releaseLite without debug signing override",
            yaml.contains("run: ./gradlew :app:assembleReleaseLite --no-daemon"),
        )
        assertTrue(
            "release.yml must guard GitHub Release publishing strictly behind has_signing_secrets == 'true'",
            yaml.contains("steps.signing.outputs.has_signing_secrets == 'true' && startsWith(github.ref, 'refs/tags/v')"),
        )
        assertTrue(
            "release.yml must verify OkHttp MPL-2.0 NOTICE is retained in the APK",
            yaml.contains("okhttp3/internal/publicsuffix/NOTICE"),
        )
        assertTrue("release.yml must enforce calibrated 5.8 MiB (6081740 bytes) APK size gate", yaml.contains("6081740"))
        assertTrue("release.yml must archive R8 mapping.txt", yaml.contains("mapping.txt") && yaml.contains("r8-mapping-"))
        assertTrue("release.yml must generate and verify SHA256SUMS.txt", yaml.contains("SHA256SUMS.txt") && yaml.contains("sha256sum"))
        assertTrue(
            "release.yml verify-only mode must guide contributors to package_release_assets.ps1",
            yaml.contains("package_release_assets.ps1") &&
                File(resolveRepoRoot(), "scripts/package_release_assets.ps1").isFile,
        )
    }

    private fun resolveRepoRoot(): File =
        listOf(File("."), File("..")).first { File(it, "app/build.gradle.kts").isFile }
}

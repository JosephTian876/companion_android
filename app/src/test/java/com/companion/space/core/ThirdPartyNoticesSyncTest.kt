package com.companion.space.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Automated license-notice synchronization guard:
 * parses `app/build.gradle.kts` + `gradle/libs.versions.toml` and verifies that every
 * non-test dependency and plugin is declared in the packaged runtime/build section of
 * `THIRD_PARTY_NOTICES.md`.
 */
class ThirdPartyNoticesSyncTest {

    data class DependencyCoord(
        val group: String,
        val name: String,
        val source: String,
    ) {
        val notation: String get() = "$group:$name"
    }

    data class NoticeMatcher(
        val exactCoords: Set<String>,
        val groupWildcards: Map<String, List<String>>,
        val composeBomArtifacts: Set<String>,
        val pluginIds: Set<String>,
    ) {
        fun covers(dep: DependencyCoord): Boolean {
            if (dep.notation in exactCoords) return true
            if (dep.group.startsWith("androidx.compose") && dep.name in composeBomArtifacts) return true
            val patterns = groupWildcards[dep.group].orEmpty()
            return patterns.any { pattern ->
                val regex = Regex("^" + pattern.split("*").joinToString(".*") { Regex.escape(it) } + "$")
                regex.matches(dep.name)
            }
        }

        fun coversPlugin(pluginId: String): Boolean {
            if (pluginId in pluginIds) return true
            if (pluginId.startsWith("org.jetbrains.kotlin.") && "org.jetbrains.kotlin" in groupWildcards) return true
            if (pluginId == "com.google.dagger.hilt.android" && "com.google.dagger:hilt-android" in exactCoords) return true
            return false
        }
    }

    @Test
    fun allNonTestDependenciesAndPlugins_areDeclaredInThirdPartyNotices() {
        val repoRoot = resolveRepoRoot()
        val tomlText = File(repoRoot, "gradle/libs.versions.toml").readText(Charsets.UTF_8)
        val gradleText = File(repoRoot, "app/build.gradle.kts").readText(Charsets.UTF_8)
        val noticesText = File(repoRoot, "THIRD_PARTY_NOTICES.md").readText(Charsets.UTF_8)

        val catalog = parseVersionCatalog(tomlText)
        val nonTestDeps = parseNonTestDependencies(gradleText, catalog.libraries)
        val appliedPlugins = parseAppliedPlugins(gradleText, catalog.plugins)
        val matcher = parseRuntimeNotices(noticesText)

        assertTrue("Expected at least 25 non-test dependencies, parsed ${nonTestDeps.size}", nonTestDeps.size >= 25)
        assertTrue(
            "Expected androidx.exifinterface:exifinterface to be tracked in non-test dependencies",
            nonTestDeps.any { it.notation == "androidx.exifinterface:exifinterface" },
        )

        val missingDeps = nonTestDeps.filterNot(matcher::covers)
        assertTrue(
            "Non-test dependencies missing from THIRD_PARTY_NOTICES.md runtime section:\n" +
                missingDeps.joinToString("\n") { "  - ${it.notation} (from ${it.source})" },
            missingDeps.isEmpty(),
        )

        val missingPlugins = appliedPlugins.filterNot(matcher::coversPlugin)
        assertTrue(
            "Build plugins missing from THIRD_PARTY_NOTICES.md runtime section:\n" +
                missingPlugins.joinToString("\n") { "  - $it" },
            missingPlugins.isEmpty(),
        )

        assertTrue(
            "THIRD_PARTY_NOTICES.md must document OkHttp Public Suffix List MPL-2.0 NOTICE retention",
            noticesText.contains("okhttp3/internal/publicsuffix/NOTICE"),
        )
    }

    @Test
    fun noticeMatcher_rejectsUnlistedSyntheticDependency() {
        val noticesText = File(resolveRepoRoot(), "THIRD_PARTY_NOTICES.md").readText(Charsets.UTF_8)
        val matcher = parseRuntimeNotices(noticesText)

        assertFalse(
            "Unlisted dependency must not match THIRD_PARTY_NOTICES.md",
            matcher.covers(DependencyCoord("com.example", "unlisted-sdk", "synthetic")),
        )
        assertFalse(
            "Test-only dependency (junit:junit) must not match runtime section",
            matcher.covers(DependencyCoord("junit", "junit", "synthetic")),
        )
    }

    private data class VersionCatalog(
        val libraries: Map<String, Pair<String, String>>,
        val plugins: Map<String, String>,
    )

    private fun parseVersionCatalog(tomlText: String): VersionCatalog {
        val libraries = mutableMapOf<String, Pair<String, String>>()
        val plugins = mutableMapOf<String, String>()
        var section = ""
        val groupNameRe = Regex("""group\s*=\s*"([^"]+)".*name\s*=\s*"([^"]+)"""")
        val moduleRe = Regex("""module\s*=\s*"([^":]+):([^"]+)"""")
        val pluginIdRe = Regex("""id\s*=\s*"([^"]+)"""")

        for (rawLine in tomlText.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.removeSurrounding("[", "]").trim()
                continue
            }
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) continue
            val alias = line.substring(0, eqIdx).trim().replace('-', '.').replace('_', '.')
            val rhs = line.substring(eqIdx + 1).trim()
            when (section) {
                "libraries" -> {
                    val gn = groupNameRe.find(rhs)
                    val mod = moduleRe.find(rhs)
                    when {
                        gn != null -> libraries[alias] = gn.groupValues[1] to gn.groupValues[2]
                        mod != null -> libraries[alias] = mod.groupValues[1] to mod.groupValues[2]
                    }
                }
                "plugins" -> {
                    pluginIdRe.find(rhs)?.let { plugins[alias] = it.groupValues[1] }
                }
            }
        }
        return VersionCatalog(libraries, plugins)
    }

    private fun parseNonTestDependencies(
        gradleText: String,
        catalogLibs: Map<String, Pair<String, String>>,
    ): List<DependencyCoord> {
        val depsBlock = extractTopLevelBlock(gradleText, "dependencies")
        val nonTestConfigRe = Regex(
            """^\s*(implementation|api|runtimeOnly|compileOnly|ksp|kapt|annotationProcessor|debugImplementation|releaseImplementation|releaseLiteImplementation)\s*\((.+)\)\s*$""",
        )
        val libsRefRe = Regex("""libs\.([A-Za-z0-9_.]+)""")
        val directStringRe = Regex(""""([A-Za-z0-9._-]+):([A-Za-z0-9._-]+)(?::[^"]+)?"""")

        val results = mutableListOf<DependencyCoord>()
        for (rawLine in depsBlock.lineSequence()) {
            val line = rawLine.substringBefore("//").trim()
            val match = nonTestConfigRe.matchEntire(line) ?: continue
            val arg = match.groupValues[2].trim()
            val libsMatch = libsRefRe.find(arg)
            if (libsMatch != null) {
                val alias = libsMatch.groupValues[1]
                val coord = catalogLibs[alias]
                    ?: error("Unresolved version catalog library reference 'libs.$alias' in app/build.gradle.kts")
                results += DependencyCoord(coord.first, coord.second, "libs.$alias")
            } else {
                val strMatch = directStringRe.find(arg)
                if (strMatch != null) {
                    results += DependencyCoord(strMatch.groupValues[1], strMatch.groupValues[2], arg)
                }
            }
        }
        return results
    }

    private fun parseAppliedPlugins(
        gradleText: String,
        catalogPlugins: Map<String, String>,
    ): List<String> {
        val pluginsBlock = extractTopLevelBlock(gradleText, "plugins")
        val aliasRe = Regex("""alias\(\s*libs\.plugins\.([A-Za-z0-9_.]+)\s*\)""")
        val idRe = Regex("""id\(\s*"([^"]+)"\s*\)""")
        val results = mutableListOf<String>()
        for (rawLine in pluginsBlock.lineSequence()) {
            val line = rawLine.substringBefore("//").trim()
            aliasRe.find(line)?.let { m ->
                val alias = m.groupValues[1]
                results += catalogPlugins[alias]
                    ?: error("Unresolved plugin alias 'libs.plugins.$alias' in app/build.gradle.kts")
            }
            idRe.find(line)?.let { m -> results += m.groupValues[1] }
        }
        return results
    }

    private fun parseRuntimeNotices(noticesText: String): NoticeMatcher {
        val runtimeSection = noticesText.substringBefore("## Test-Only Dependencies")
        val exactCoords = mutableSetOf<String>()
        val groupWildcards = mutableMapOf<String, MutableList<String>>()
        val composeBomArtifacts = mutableSetOf<String>()
        val pluginIds = mutableSetOf<String>()
        val backtickRe = Regex("""`([^`]+)`""")

        for (rawLine in runtimeSection.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("|")) continue
            val cols = line.split("|").map { it.trim() }.filter { it.isNotEmpty() }
            if (cols.size < 4 || cols[0].startsWith("---") || cols[0] == "Component") continue

            val artifactCell = cols[1]
            val tokens = backtickRe.findAll(artifactCell).map { it.groupValues[1].trim() }.toList()
            var currentGroup: String? = null
            var primaryPrefix: String? = null
            var isComposeBomRow = false

            for (token in tokens) {
                if (token.contains(':')) {
                    val parts = token.split(':', limit = 2)
                    val group = parts[0]
                    val name = parts[1]
                    currentGroup = group
                    primaryPrefix = name.substringBefore('-', missingDelimiterValue = "").takeIf { it.isNotEmpty() }
                    isComposeBomRow = (group == "androidx.compose" && name == "compose-bom")
                    if (name.contains('*')) {
                        groupWildcards.getOrPut(group) { mutableListOf() }.add(name)
                    } else {
                        exactCoords += "$group:$name"
                    }
                } else if (isComposeBomRow) {
                    composeBomArtifacts += token
                } else if (currentGroup != null) {
                    exactCoords += "$currentGroup:$token"
                    if (primaryPrefix != null && !token.startsWith("$primaryPrefix-")) {
                        exactCoords += "$currentGroup:$primaryPrefix-$token"
                    }
                } else if (!token.contains('/')) {
                    pluginIds += token
                }
            }
        }
        return NoticeMatcher(exactCoords, groupWildcards, composeBomArtifacts, pluginIds)
    }

    private fun extractTopLevelBlock(source: String, blockName: String): String {
        val startMatch = Regex("""(?m)^\s*$blockName\s*\{""").find(source)
            ?: error("Could not locate '$blockName { ... }' block in app/build.gradle.kts")
        var depth = 0
        var idx = startMatch.range.last
        val bodyStart = idx + 1
        while (idx < source.length) {
            when (source[idx]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(bodyStart, idx)
                }
            }
            idx++
        }
        error("Unterminated '$blockName' block in app/build.gradle.kts")
    }

    private fun resolveRepoRoot(): File =
        listOf(File("."), File("..")).first { File(it, "app/build.gradle.kts").isFile }
}

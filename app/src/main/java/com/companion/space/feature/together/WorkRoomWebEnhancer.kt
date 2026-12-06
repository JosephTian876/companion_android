package com.companion.space.feature.together

/**
 * Pure JVM-testable WebView polish script builder for `工作协同空间` (`WorkRoomScreen`):
 * 1. Injects a clean, responsive Botanical Warm Paper CSS overlay (`#companion-android-work-polish`)
 *    that prevents vertical wrapping on the 4-tab mode switcher (`电话 / 一起看 / 阅读 / 协同`),
 *    keeps active pill highlights strictly inside the pill track with ZERO circular overflow,
 *    fixes `.work-context-list` horizontal alignment & generous spacing, and harmonizes cards.
 * 2. Replaces any raw ASCII persona slug shown in `#brandName` / `#workBotName` / `#callName`
 *    with the live companion display name (`roleName`) passed dynamically from Android, observing
 *    DOM updates so WebSocket `ready` frames never revert the header back to an internal ID.
 */
object WorkRoomWebEnhancer {

    const val STYLE_ELEMENT_ID = "companion-android-work-polish"

    private val ASCII_SLUG_REGEX = Regex("^[a-z0-9_\\-]{2,32}$", RegexOption.IGNORE_CASE)

    fun looksLikeRawPersonaSlug(raw: String): Boolean {
        val clean = raw.trim()
        if (clean.isEmpty()) return false
        return ASCII_SLUG_REGEX.matches(clean)
    }

    fun buildPolishScript(
        roleName: String,
        isDark: Boolean,
    ): String {
        val safeName = roleName.trim().ifBlank { "伙伴" }
        val escapedNameJson = escapeJsString(safeName)
        val css = buildBotanicalWorkCss(isDark)
        val escapedCssJson = escapeJsString(css)

        return """
            (function() {
              try {
                var STYLE_ID = '$STYLE_ELEMENT_ID';
                var styleEl = document.getElementById(STYLE_ID);
                if (!styleEl) {
                  styleEl = document.createElement('style');
                  styleEl.id = STYLE_ID;
                  (document.head || document.documentElement).appendChild(styleEl);
                }
                styleEl.textContent = $escapedCssJson;

                var preferredName = $escapedNameJson;
                var slugPattern = /^[a-z0-9_-]{2,32}$/i;
                function shouldReplaceName(text) {
                  var clean = String(text || '').trim();
                  if (!clean || clean === preferredName) return false;
                  if (clean === '我会和你在一起') return false;
                  return slugPattern.test(clean);
                }
                function syncDisplayNames() {
                  if (!preferredName || preferredName === '伙伴') return;
                  var ids = ['brandName', 'workBotName', 'callName', 'cameraBotName'];
                  for (var i = 0; i < ids.length; i++) {
                    var el = document.getElementById(ids[i]);
                    if (el && shouldReplaceName(el.textContent)) {
                      el.textContent = preferredName;
                    }
                  }
                }
                syncDisplayNames();
                if (!window.__companionWorkNameObserver) {
                  var target = document.body || document.documentElement;
                  if (target && typeof MutationObserver !== 'undefined') {
                    var obs = new MutationObserver(function() { syncDisplayNames(); });
                    obs.observe(target, { childList: true, subtree: true, characterData: true });
                    window.__companionWorkNameObserver = obs;
                  }
                }
              } catch (e) {}
            })();
        """.trimIndent()
    }

    internal fun escapeJsString(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        sb.append('"')
        for (ch in raw) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    internal fun buildBotanicalWorkCss(isDark: Boolean): String {
        val bg = if (isDark) "#111A16" else "#F4F7F3"
        val surface = if (isDark) "#1A2621" else "#FFFFFF"
        val surface2 = if (isDark) "#22312B" else "#EBF1EB"
        val text = if (isDark) "#EFF5F0" else "#1D2621"
        val muted = if (isDark) "#A4B3AA" else "#627067"
        val line = if (isDark) "#2E4038" else "#D9E2DA"
        val green = if (isDark) "#6EC99B" else "#1E6B4B"
        val greenStrong = if (isDark) "#83D7AC" else "#16553B"
        val greenSoft = if (isDark) "#1D362B" else "#E3F1E9"

        return """
            :root {
              --bg: $bg;
              --surface: $surface;
              --surface-2: $surface2;
              --text: $text;
              --muted: $muted;
              --line: $line;
              --green: $green;
              --green-strong: $greenStrong;
              --green-soft: $greenSoft;
            }
            html, body {
              background: var(--bg) !important;
              color: var(--text) !important;
              overflow-x: hidden !important;
            }
            .topbar {
              position: sticky !important;
              top: 8px !important;
              width: calc(100% - 20px) !important;
              margin: 8px auto 0 !important;
              padding: 10px 12px !important;
              border-radius: 20px !important;
              grid-template-columns: minmax(0, 1fr) auto !important;
              gap: 10px !important;
              box-shadow: 0 8px 24px rgba(24, 38, 30, 0.08) !important;
            }
            .topbar .brand {
              gap: 10px !important;
            }
            .topbar .brand img {
              width: 38px !important;
              height: 38px !important;
            }
            .topbar .brand strong {
              font-size: 14px !important;
              font-weight: 700 !important;
            }
            .topbar .top-actions {
              grid-column: 2 !important;
              grid-row: 1 !important;
              gap: 6px !important;
            }
            .topbar .top-actions .icon-button {
              width: 36px !important;
              height: 36px !important;
              border-radius: 12px !important;
            }
            .topbar .mode-tabs,
            .topbar .mode-tabs.has-work,
            .topbar .mode-tabs.has-novel,
            .topbar .mode-tabs.has-work.has-novel {
              grid-row: 2 !important;
              grid-column: 1 / -1 !important;
              width: 100% !important;
              height: 42px !important;
              display: flex !important;
              align-items: center !important;
              gap: 3px !important;
              padding: 3px !important;
              border-radius: 999px !important;
              overflow: hidden !important;
              background: var(--surface-2) !important;
            }
            .topbar .mode-tabs button {
              flex: 1 1 0 !important;
              min-width: 0 !important;
              height: 36px !important;
              padding: 0 6px !important;
              gap: 4px !important;
              border-radius: 999px !important;
              font-size: 12.5px !important;
              line-height: 1 !important;
              white-space: nowrap !important;
              overflow: hidden !important;
              text-overflow: ellipsis !important;
            }
            .topbar .mode-tabs button svg {
              width: 14px !important;
              height: 14px !important;
              flex: 0 0 auto !important;
            }
            .topbar .mode-tabs button span {
              display: inline !important;
              white-space: nowrap !important;
              overflow: hidden !important;
              text-overflow: ellipsis !important;
            }
            .topbar .mode-tabs button.active {
              height: 36px !important;
              background: var(--surface) !important;
              color: var(--green) !important;
              font-weight: 700 !important;
              box-shadow: 0 2px 8px rgba(20, 36, 28, 0.10) !important;
            }
            body[data-mode="work"] {
              height: auto !important;
              min-height: 100dvh !important;
              overflow-y: auto !important;
              padding-bottom: 86px !important;
            }
            body[data-mode="work"] .work-view {
              position: static !important;
              inset: auto !important;
              height: auto !important;
              min-height: 0 !important;
              display: flex !important;
              flex-direction: column !important;
              gap: 12px !important;
              padding: 12px 10px 16px !important;
              overflow: visible !important;
            }
            .work-overview,
            .work-conversation {
              border-radius: 20px !important;
              border: 1px solid var(--line) !important;
              background: var(--surface) !important;
              box-shadow: 0 6px 20px rgba(24, 38, 30, 0.06) !important;
              overflow: hidden !important;
            }
            .work-heading {
              padding: 16px 16px 12px !important;
            }
            .work-subtitle {
              margin: 12px 0 0 !important;
              font-size: 12px !important;
              letter-spacing: 0.02em !important;
            }
            .work-context-list {
              padding: 8px 12px 12px !important;
              display: flex !important;
              flex-direction: column !important;
              gap: 6px !important;
              overflow: visible !important;
            }
            .work-context-list > div {
              display: grid !important;
              grid-template-columns: 74px minmax(0, 1fr) !important;
              align-items: baseline !important;
              gap: 10px !important;
              padding: 9px 12px !important;
              border-bottom: 0 !important;
              border-radius: 12px !important;
              background: color-mix(in srgb, var(--surface-2) 55%, transparent) !important;
            }
            .work-context-list > div.work-goal-row {
              background: color-mix(in srgb, var(--green-soft) 72%, transparent) !important;
              border: 1px solid color-mix(in srgb, var(--green) 16%, transparent) !important;
            }
            .work-context-list dt {
              font-size: 12px !important;
              color: var(--muted) !important;
              white-space: nowrap !important;
            }
            .work-context-list dd {
              font-size: 13px !important;
              line-height: 1.45 !important;
              color: var(--text) !important;
            }
            .work-presence {
              grid-template-columns: 40px minmax(0, 1fr) 44px 38px !important;
              gap: 10px !important;
              padding: 12px 16px !important;
              background: color-mix(in srgb, var(--surface-2) 65%, var(--surface)) !important;
            }
            .work-presence img {
              width: 40px !important;
              height: 40px !important;
            }
            .work-presence .round-control,
            .work-presence .round-control.primary {
              width: 44px !important;
              height: 44px !important;
            }
            .work-presence .icon-button {
              width: 38px !important;
              height: 38px !important;
              border-radius: 12px !important;
            }
            .work-conversation {
              min-height: 180px !important;
            }
            .work-conversation-heading {
              padding: 14px 16px 11px !important;
            }
            .work-conversation .transcript {
              min-height: 120px !important;
              max-height: 36vh !important;
              padding: 12px 14px !important;
            }
            body[data-mode="work"] .message-composer {
              position: fixed !important;
              left: 12px !important;
              right: 12px !important;
              bottom: 10px !important;
              width: auto !important;
              min-height: 54px !important;
              padding: 6px 6px 6px 18px !important;
              border-radius: 999px !important;
              box-shadow: 0 10px 28px rgba(20, 36, 28, 0.14) !important;
            }
            body[data-mode="work"] .send-button {
              width: 42px !important;
              height: 42px !important;
            }
        """.trimIndent()
    }
}

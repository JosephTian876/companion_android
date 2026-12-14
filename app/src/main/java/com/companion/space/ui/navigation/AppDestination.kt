package com.companion.space.ui.navigation

import android.content.Intent
import android.net.Uri
import com.companion.space.ui.components.MainTab

/**
 * Navigation route constants & URL-safe route builders for Companion Space.
 */
object AppDestination {
    const val PAIRING_PATTERN = "pairing?qr={qr}"
    const val CALL_PATTERN = "call?roomUrl={roomUrl}"
    const val WATCH_PATTERN = "watch?roomUrl={roomUrl}&mediaUrl={mediaUrl}"
    const val READ_PATTERN = "read?bookId={bookId}&roomUrl={roomUrl}"
    const val WORK_PATTERN = "work?roomUrl={roomUrl}"
    const val GAME_ROOM_PATTERN = "game_room?type={type}&title={title}&url={url}"
    const val ABOUT = "about"
    const val MOMENTS_TAB = "tab_moments"
    const val NOTEBOOK = "notebook"
    const val NOTE_EDITOR_PATTERN = "note_editor?noteId={noteId}"

    fun pairing(qrUri: String? = null): String =
        "pairing?qr=${Uri.encode(qrUri.orEmpty())}"

    fun call(roomUrl: String? = null): String =
        "call?roomUrl=${Uri.encode(roomUrl.orEmpty())}"

    fun watch(roomUrl: String? = null, mediaUrl: String? = null): String =
        "watch?roomUrl=${Uri.encode(roomUrl.orEmpty())}&mediaUrl=${Uri.encode(mediaUrl.orEmpty())}"

    fun read(bookId: Long? = null, roomUrl: String? = null): String =
        "read?bookId=${bookId ?: -1L}&roomUrl=${Uri.encode(roomUrl.orEmpty())}"

    fun workRoom(roomUrl: String): String =
        "work?roomUrl=${Uri.encode(roomUrl)}"

    fun gameRoom(gameType: String, title: String, roomUrl: String): String =
        "game_room?type=${Uri.encode(gameType)}&title=${Uri.encode(title)}&url=${Uri.encode(roomUrl)}"

    fun noteEditor(noteId: Long = -1L): String =
        "note_editor?noteId=$noteId"

    fun isMainTabRoute(route: String?): Boolean =
        route == MOMENTS_TAB || MainTab.entries.any { it.route == route }
}

sealed interface IncomingAppAction {
    data object OpenLocationPrivacy : IncomingAppAction
    data object OpenMomentSnap : IncomingAppAction
    data object OpenMapTab : IncomingAppAction
    data object OpenNotebook : IncomingAppAction
    data object OpenCall : IncomingAppAction
    data object OpenSettingsTab : IncomingAppAction
    data class OpenPairingQr(val rawUri: String) : IncomingAppAction
}

/**
 * Maps Quick Settings Tile, Glance Widget, Health Connect rationale, and companion://pair deep-link
 * intents into strongly-typed navigation actions.
 */
fun parseIntentToAppAction(intent: Intent?): IncomingAppAction? {
    if (intent == null) return null

    // 1. Deep-link URI (companion://pair?... / companion://moment / companion://map)
    val data = intent.data
    if (data != null && data.scheme.equals("companion", ignoreCase = true)) {
        return when (data.host?.lowercase()) {
            "pair" -> IncomingAppAction.OpenPairingQr(data.toString())
            "moment" -> IncomingAppAction.OpenMomentSnap
            "notebook", "moments", "journal" -> IncomingAppAction.OpenNotebook
            "map" -> IncomingAppAction.OpenMapTab
            "call" -> IncomingAppAction.OpenCall
            "settings" -> IncomingAppAction.OpenSettingsTab
            else -> null
        }
    }

    // 2. Health Connect permission rationale / usage screen
    val action = intent.action.orEmpty()
    if (action == "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE" ||
        action == "android.intent.action.VIEW_PERMISSION_USAGE"
    ) {
        return IncomingAppAction.OpenSettingsTab
    }

    // 3. Quick Settings Tiles & Glance Desktop Widgets
    val quickAction = intent.getStringExtra("companion_quick_action")
        ?: intent.getStringExtra("shortcut_action")
        ?: intent.getStringExtra("target_action")
        ?: action

    return when (quickAction.lowercase()) {
        "open_location_privacy" -> IncomingAppAction.OpenLocationPrivacy

        "open_moment_snap", "action_open_moment", "com.companion.space.action_open_moment" ->
            IncomingAppAction.OpenMomentSnap

        "open_map", "action_open_map", "com.companion.space.action_open_map" ->
            IncomingAppAction.OpenMapTab

        "open_notebook", "open_moments", "action_open_notebook", "com.companion.space.action_open_notebook" ->
            IncomingAppAction.OpenNotebook

        "open_call", "action_open_call" ->
            IncomingAppAction.OpenCall

        else -> null
    }
}

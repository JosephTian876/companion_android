package com.companion.space.ui.navigation

import android.content.Intent
import com.companion.space.ui.components.MainTab

/**
 * Navigation route constants & URL-safe route builders for Companion Space.
 */
object AppDestination {
    const val PAIRING_PATTERN = "pairing?request={request}"
    const val CALL_PATTERN = "call?launch={launch}"
    const val WATCH_PATTERN = "watch?launch={launch}"
    const val READ_PATTERN = "read?bookId={bookId}&launch={launch}"
    const val WORK_PATTERN = "work?launch={launch}"
    const val GAME_ROOM_PATTERN = "game_room?launch={launch}"
    const val ABOUT = "about"
    const val MOMENTS_TAB = "tab_moments"
    const val NOTEBOOK = "notebook"
    const val NOTE_EDITOR_PATTERN = "note_editor?noteId={noteId}"

    fun pairing(requestId: Long = 0): String = "pairing?request=$requestId"

    fun call(launch: Long = 0): String = "call?launch=$launch"

    fun watch(launch: Long = 0): String = "watch?launch=$launch"

    fun read(bookId: Long? = null, launch: Long = 0): String =
        "read?bookId=${bookId ?: -1L}&launch=$launch"

    fun workRoom(launch: Long): String = "work?launch=$launch"

    fun gameRoom(launch: Long): String = "game_room?launch=$launch"

    fun noteEditor(noteId: Long = -1L): String =
        "note_editor?noteId=$noteId"

    fun isMainTabRoute(route: String?): Boolean =
        route != null &&
            route != MOMENTS_TAB &&
            MainTab.entries.any { it != MainTab.MOMENTS && it.route == route }
}

sealed interface IncomingAppAction {
    data object OpenLocationPrivacy : IncomingAppAction
    data object OpenMomentSnap : IncomingAppAction
    data object OpenMapTab : IncomingAppAction
    data object OpenMapScene : IncomingAppAction
    data class OpenPostcard(val pinId: String = "") : IncomingAppAction
    data object OpenNotebook : IncomingAppAction
    data object OpenGamesTab : IncomingAppAction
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
            "games", "game" -> IncomingAppAction.OpenGamesTab
            "map" -> IncomingAppAction.OpenMapTab
            "window", "scene" -> IncomingAppAction.OpenMapScene
            "postcard" -> IncomingAppAction.OpenPostcard(data.getQueryParameter("pin_id").orEmpty())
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

        "open_games", "action_open_games" ->
            IncomingAppAction.OpenGamesTab

        "open_map_scene", "action_open_map_scene" ->
            IncomingAppAction.OpenMapScene

        "open_postcard", "action_open_postcard", "com.companion.space.action_open_postcard" ->
            IncomingAppAction.OpenPostcard(intent.getStringExtra("postcard_pin_id").orEmpty())

        "open_call", "action_open_call" ->
            IncomingAppAction.OpenCall

        else -> null
    }
}

package com.companion.space.ui.navigation

import androidx.lifecycle.ViewModel
import java.util.UUID

/** Room links and media paths can contain tickets. Keep them out of saved navigation state. */
internal data class RoomLaunch(
    val pairingId: String,
    val roomUrl: String? = null,
    val mediaUrl: String? = null,
    val gameType: String = "",
    val title: String = "",
    val roomId: String = "",
    val roundNumber: Int = 1,
)

internal class RoomLaunchStore : ViewModel() {
    private val rooms = mutableMapOf<Long, RoomLaunch>()

    fun hold(request: RoomLaunch): Long {
        val id = UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE
        rooms[id] = request
        return id
    }

    fun read(id: Long, pairingId: String): RoomLaunch? =
        rooms[id]?.takeIf { it.pairingId == pairingId }

    fun release(id: Long) {
        rooms.remove(id)
    }

    fun keepOnly(pairingId: String) {
        rooms.entries.removeAll { it.value.pairingId != pairingId }
    }
}

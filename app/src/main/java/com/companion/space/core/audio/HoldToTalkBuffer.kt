package com.companion.space.core.audio

import java.io.ByteArrayOutputStream

/** Each press owns one bounded clip. Only the release handler can take it for submission. */
internal class HoldToTalkBuffer(private val maxBytes: Int) {
    private var clip: ByteArrayOutputStream? = null

    @Synchronized
    fun begin(): Boolean {
        if (clip != null) return false
        clip = ByteArrayOutputStream(8_192)
        return true
    }

    @Synchronized
    fun append(frame: ByteArray): Boolean {
        val target = clip ?: return false
        target.write(frame, 0, minOf(maxBytes - target.size(), frame.size))
        return target.size() == maxBytes
    }

    @Synchronized
    fun release(): ByteArray? {
        val result = clip?.toByteArray()
        clip = null
        return result
    }

    @Synchronized
    fun cancel() {
        clip = null
    }
}

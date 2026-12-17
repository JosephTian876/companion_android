package com.companion.space.core

import com.companion.space.core.audio.LocalTtsFallbackPlayer
import com.companion.space.core.audio.LocalTtsFallbackPlayer.End
import com.companion.space.core.audio.LocalTtsFallbackPlayer.Session
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalTtsFallbackPlayerTest {
    private class Fake(val ready: (Boolean) -> Unit) : LocalTtsFallbackPlayer.Engine {
        lateinit var start: (String?) -> Unit
        lateinit var end: (String?, End) -> Unit
        val spoken = mutableMapOf<String, Pair<String, String?>>()
        var stops = 0
        var closed = false

        override fun configure(notifyStart: (String?) -> Unit, notifyEnd: (String?, End) -> Unit): Boolean {
            start = notifyStart
            end = notifyEnd
            return true
        }

        override fun enqueue(id: String, text: String, languageCode: String?): Boolean {
            if (text == "reject") return false
            if (text == "throw") error("service unavailable")
            spoken[id] = text to languageCode
            return true
        }

        override fun stop() { stops++ }
        override fun shutdown() { closed = true }
    }

    private val call = Session { true }
    private val watch = Session { true }
    private val events = mutableListOf<String>()
    private val engines = mutableListOf<Fake>()
    private val dispatcher = StandardTestDispatcher()
    private val player = LocalTtsFallbackPlayer(dispatcher) { Fake(it).also(engines::add) }

    private fun speak(text: String, owner: Session = call, language: String = "en") {
        player.speak(owner, text, language, { events += "$text started" }, { events += "$text $it" })
    }

    @Test
    fun replacingBeforeInitKeepsBothCallbacksAndLanguageWithTheirUtterance() = runTest(dispatcher) {
        speak("A")
        speak("B", watch, "ja")
        player.stop(call)
        runCurrent()
        val engine = engines.single()
        engine.ready(true)
        runCurrent()
        assertEquals("B" to "ja", engine.spoken.values.single())
        val id = engine.spoken.keys.single()
        repeat(2) { engine.start(id) }
        repeat(2) { engine.end(id, End.DONE) }
        engine.start(id)
        runCurrent()
        assertEquals(listOf("A REPLACED", "B started", "B DONE"), events)
    }

    @Test
    fun oldRoomCannotStopOrCompleteNewPlayback() = runTest(dispatcher) {
        speak("A")
        runCurrent()
        val engine = engines.single()
        engine.ready(true)
        runCurrent()
        val old = engine.spoken.keys.single()
        engine.start(old)
        speak("B", watch)
        player.stop(call)
        runCurrent()
        val current = engine.spoken.keys.last()
        engine.start(old)
        engine.end(old, End.FAILED)
        engine.start(current)
        player.stop(watch)
        engine.end(current, End.DONE)
        runCurrent()
        assertEquals(2, engine.stops)
        assertEquals(listOf("A started", "A REPLACED", "B started", "B CANCELLED"), events)
    }

    @Test
    fun queueErrorsAndEngineTerminationsEachFinishOnce() = runTest(dispatcher) {
        speak("reject")
        runCurrent()
        val engine = engines.single()
        engine.ready(true)
        runCurrent()
        speak("throw")
        speak("A")
        runCurrent()
        engine.end(engine.spoken.keys.single(), End.CANCELLED)
        speak("B")
        runCurrent()
        engine.end(engine.spoken.keys.last(), End.FAILED)
        runCurrent()
        assertEquals(listOf("reject REJECTED", "throw REJECTED", "A CANCELLED", "B FAILED"), events)
    }

    @Test
    fun shutdownAndFailedInitializationAllowFreshEngineAndIgnoreLateCallbacks() = runTest(dispatcher) {
        speak("A")
        runCurrent()
        player.shutdown()
        speak("B")
        runCurrent()
        engines.first().ready(true)
        engines.last().ready(false)
        runCurrent()
        speak("C")
        advanceUntilIdle()
        engines.last().ready(true)
        assertTrue(engines.all { it.closed && it.spoken.isEmpty() })
        speak("D")
        runCurrent()
        engines.last().ready(true)
        runCurrent()
        assertEquals("D", engines.last().spoken.values.single().first)
        assertEquals(listOf("A CANCELLED", "B FAILED", "C FAILED"), events)
    }

    @Test
    fun disabledOrStoppedDuringInitializationCannotStartLater() = runTest(dispatcher) {
        var enabled = true
        speak("A")
        player.stop(call)
        speak("B", Session { enabled })
        runCurrent()
        enabled = false
        engines.single().ready(true)
        runCurrent()
        assertEquals(listOf("A CANCELLED", "B CANCELLED"), events)
        assertTrue(engines.single().spoken.isEmpty())
    }
}

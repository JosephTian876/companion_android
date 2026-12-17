package com.companion.space.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.companion.space.core.audio.LocalTtsFallbackPlayer.End
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One lazy engine for call and watch. All commands and Android callbacks use the same serial lane. */
@Singleton
class LocalTtsFallbackPlayer internal constructor(
    dispatcher: CoroutineDispatcher,
    private val createEngine: (onInit: (Boolean) -> Unit) -> Engine,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        Dispatchers.IO.limitedParallelism(1),
        { AndroidEngine(context, it) },
    )

    /** Each controller owns its own session, even during a transition between two watch rooms. */
    class Session(val isActive: () -> Boolean)

    enum class End { DONE, REJECTED, FAILED, CANCELLED, REPLACED }

    internal interface Engine {
        fun configure(notifyStart: (String?) -> Unit, notifyEnd: (String?, End) -> Unit): Boolean
        fun enqueue(id: String, text: String, languageCode: String?): Boolean
        fun stop()
        fun shutdown()
    }

    private class Request(
        val session: Session,
        val id: String,
        val text: String,
        val language: String?,
        val onStart: () -> Unit,
        val onComplete: (End) -> Unit,
    ) {
        var started = false
    }

    private val scope = CoroutineScope(dispatcher)
    private var engine: Engine? = null
    private var initializing: Job? = null
    private var sequence = 0L
    private var current: Request? = null

    fun speak(
        session: Session,
        text: String,
        languageCode: String?,
        onStart: () -> Unit,
        onComplete: (End) -> Unit,
    ) {
        scope.launch {
            if (text.isBlank()) return@launch onComplete(End.REJECTED)
            if (!session.isActive()) return@launch onComplete(End.CANCELLED)
            finish(End.REPLACED)
            // tts_fallback carries no server utterance ID. Never reuse one after shutdown.
            current = Request(session, "tts_${++sequence}", text.trim(), languageCode, onStart, onComplete)
            if (engine == null) initialize() else if (initializing == null) enqueue()
        }
    }

    fun stop(session: Session) {
        scope.launch {
            if (current?.session === session) finish(End.CANCELLED)
        }
    }

    fun shutdown() {
        scope.launch {
            finish(End.CANCELLED)
            release()
        }
    }

    private fun initialize() {
        // Some engines report failure synchronously inside the constructor.
        val ready = CompletableDeferred<Boolean>()
        val created = runCatching { createEngine { ready.complete(it) } }.getOrNull()
            ?: return finish(End.FAILED)
        engine = created
        initializing = scope.launch {
            val ok = withTimeoutOrNull(15_000L) { ready.await() } == true
            initializing = null
            if (ok && runCatching { created.configure(::started, ::ended) }.getOrDefault(false)) {
                enqueue()
            } else {
                release()
                finish(End.FAILED)
            }
        }
    }

    private fun enqueue() {
        val request = current ?: return
        if (!request.session.isActive()) return finish(End.CANCELLED)
        val accepted = runCatching {
            engine?.enqueue(request.id, request.text, request.language) == true
        }.getOrDefault(false)
        if (!accepted) finish(End.REJECTED)
    }

    private fun started(id: String?) {
        scope.launch {
            val request = current ?: return@launch
            if (request.id != id || request.started) return@launch
            if (!request.session.isActive()) return@launch finish(End.CANCELLED)
            request.started = true
            request.onStart()
        }
    }

    private fun ended(id: String?, reason: End) {
        scope.launch {
            if (current?.id == id) finish(reason, fromEngine = true)
        }
    }

    private fun finish(reason: End, fromEngine: Boolean = false) {
        val request = current ?: return
        current = null
        if (!fromEngine && initializing == null && (reason == End.CANCELLED || reason == End.REPLACED)) {
            runCatching { engine?.stop() }
        }
        request.onComplete(reason)
    }

    private fun release() {
        initializing?.cancel()
        initializing = null
        runCatching { engine?.shutdown() }
        engine = null
    }
}

private class AndroidEngine(context: Context, onInit: (Boolean) -> Unit) : LocalTtsFallbackPlayer.Engine {
    private val tts = TextToSpeech(context.applicationContext) { onInit(it == TextToSpeech.SUCCESS) }

    override fun configure(notifyStart: (String?) -> Unit, notifyEnd: (String?, End) -> Unit): Boolean {
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        return tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(id: String?) = notifyStart(id)
                override fun onDone(id: String?) = notifyEnd(id, End.DONE)
                override fun onStop(id: String?, interrupted: Boolean) = notifyEnd(id, End.CANCELLED)
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) = notifyEnd(id, End.FAILED)
                override fun onError(id: String?, errorCode: Int) = notifyEnd(id, End.FAILED)
            },
        ) == TextToSpeech.SUCCESS
    }

    override fun enqueue(id: String, text: String, languageCode: String?): Boolean {
        applyLanguage(tts, languageCode)
        return tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
    }

    override fun stop() {
        tts.stop()
    }

    override fun shutdown() {
        tts.shutdown()
    }

    private fun applyLanguage(engine: TextToSpeech, languageCode: String?) {
        runCatching {
            val preferred = when (languageCode?.trim()?.lowercase().orEmpty()) {
                "ja", "ja-jp", "ja_jp", "jp" -> Locale.JAPANESE
                "en", "en-us", "en_us" -> Locale.US
                "ko", "ko-kr", "ko_kr", "kr" -> Locale.KOREAN
                "zh", "zh-cn", "zh_cn", "cn" -> Locale.SIMPLIFIED_CHINESE
                else -> Locale.SIMPLIFIED_CHINESE
            }
            val res = engine.setLanguage(preferred)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                val zhRes = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                if (zhRes == TextToSpeech.LANG_MISSING_DATA || zhRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setLanguage(Locale.getDefault())
                }
            }
        }
    }
}

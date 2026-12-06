package com.companion.space.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lazy Android [TextToSpeech] fallback player invoked when Together server emits `tts_fallback`.
 * Supports instant barge-in cancellation via [stop] and cleans up safely.
 */
@Singleton
class LocalTtsFallbackPlayer @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    @Volatile
    private var tts: TextToSpeech? = null
    private val ready = AtomicBoolean(false)
    private val initializing = AtomicBoolean(false)

    @Volatile
    private var pendingText: String? = null
    @Volatile
    private var pendingLanguageCode: String? = null
    @Volatile
    private var pendingOnComplete: (() -> Unit)? = null

    fun speak(
        text: String,
        languageCode: String? = null,
        onStart: (() -> Unit)? = null,
        onComplete: (() -> Unit)? = null,
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            onComplete?.invoke()
            return
        }
        val engine = tts
        if (engine != null && ready.get()) {
            applyLanguage(engine, languageCode)
            speakInternal(engine, clean, onStart, onComplete)
            return
        }
        pendingText = clean
        pendingLanguageCode = languageCode
        pendingOnComplete = onComplete
        if (initializing.compareAndSet(false, true)) {
            runCatching {
                tts = TextToSpeech(context.applicationContext) { status ->
                    initializing.set(false)
                    if (status == TextToSpeech.SUCCESS) {
                        val active = tts
                        if (active != null) {
                            runCatching {
                                applyLanguage(active, pendingLanguageCode)
                                active.setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                        .build(),
                                )
                            }
                            ready.set(true)
                            val queued = pendingText
                            val queuedLang = pendingLanguageCode
                            val queuedCb = pendingOnComplete
                            pendingText = null
                            pendingLanguageCode = null
                            pendingOnComplete = null
                            if (!queued.isNullOrBlank()) {
                                applyLanguage(active, queuedLang)
                                speakInternal(active, queued, onStart, queuedCb)
                            }
                        }
                    } else {
                        ready.set(false)
                        val cb = pendingOnComplete
                        pendingText = null
                        pendingLanguageCode = null
                        pendingOnComplete = null
                        cb?.invoke()
                    }
                }
            }.onFailure {
                initializing.set(false)
                ready.set(false)
                pendingText = null
                pendingLanguageCode = null
                val cb = pendingOnComplete
                pendingOnComplete = null
                cb?.invoke()
            }
        }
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

    fun stop() {
        pendingText = null
        pendingLanguageCode = null
        pendingOnComplete = null
        runCatching { tts?.stop() }
    }

    fun shutdown() {
        stop()
        ready.set(false)
        initializing.set(false)
        runCatching { tts?.shutdown() }
        tts = null
    }

    private fun speakInternal(
        engine: TextToSpeech,
        text: String,
        onStart: (() -> Unit)?,
        onComplete: (() -> Unit)?,
    ) {
        val utteranceId = "tts_${UUID.randomUUID().toString().take(8)}"
        engine.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(id: String?) {
                    onStart?.invoke()
                }

                override fun onDone(id: String?) {
                    onComplete?.invoke()
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    onComplete?.invoke()
                }

                override fun onError(id: String?, errorCode: Int) {
                    onComplete?.invoke()
                }
            },
        )
        runCatching {
            val params = Bundle()
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        }.onFailure {
            onComplete?.invoke()
        }
    }
}

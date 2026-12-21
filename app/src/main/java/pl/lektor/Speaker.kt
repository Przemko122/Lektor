package pl.lektor

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/** Jeden wspólny syntezator dla ekranu i usługi w tle. */
object Speaker {
    enum class State { IDLE, PLAYING, PAUSED }
    class Part(val start: Int, val end: Int, val text: String)

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var app: Context? = null

    var ready = false
        private set
    var enginePkg: String? = null
        private set
    var text: String = ""
        private set
    var parts: List<Part> = emptyList()
        private set
    var idx = 0
        private set
    var state = State.IDLE
        private set
    var rate = 1f
        private set
    var pitch = 1f
        private set

    private var voiceName: String? = null
    private var gen = 0
    private var queuedUntil = 0
    private val listeners = mutableSetOf<() -> Unit>()
    private val readyCallbacks = mutableListOf<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    private fun changed() {
        app?.getSharedPreferences("lektor", Context.MODE_PRIVATE)?.edit()?.putInt("idx", idx)?.apply()
        listeners.toList().forEach { it() }
    }

    fun init(ctx: Context, engine: String?, onReady: (() -> Unit)? = null) {
        val c = ctx.applicationContext
        app = c
        if (tts != null && engine == enginePkg) {
            if (onReady != null) { if (ready) onReady() else readyCallbacks.add(onReady) }
            return
        }
        stopInternal()
        state = State.IDLE
        tts?.shutdown()
        ready = false
        enginePkg = engine
        if (onReady != null) readyCallbacks.add(onReady)
        lateinit var t: TextToSpeech
        t = TextToSpeech(c, { status ->
            main.post {
                if (tts !== t) return@post
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    t.setOnUtteranceProgressListener(progress)
                    applyVoice()
                }
                val cbs = readyCallbacks.toList()
                readyCallbacks.clear()
                cbs.forEach { it() }
                changed()
            }
        }, engine)
        tts = t
    }

    fun engines(): List<TextToSpeech.EngineInfo> = try { tts?.engines ?: emptyList() } catch (e: Exception) { emptyList() }
    fun defaultEngine(): String? = try { tts?.defaultEngine } catch (e: Exception) { null }

    fun voices(): List<Voice> = try {
        tts?.voices
            ?.filter { !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            ?.sortedWith(compareBy({ it.locale.toLanguageTag() }, { it.isNetworkConnectionRequired }, { it.name }))
            ?: emptyList()
    } catch (e: Exception) { emptyList() }

    fun currentVoiceName(): String? = voiceName ?: try { tts?.voice?.name } catch (e: Exception) { null }

    fun setVoice(name: String?) {
        voiceName = name
        applyVoice()
        restartIfPlaying()
    }

    private fun applyVoice() {
        val t = tts ?: return
        if (!ready) return
        val v = voiceName?.let { n -> voices().firstOrNull { it.name == n } }
        if (v != null) {
            t.voice = v
        } else {
            val pl = Locale("pl", "PL")
            if (t.isLanguageAvailable(pl) >= TextToSpeech.LANG_AVAILABLE) t.language = pl
        }
    }

    fun setParams(r: Float, p: Float) {
        rate = r; pitch = p
        restartIfPlaying()
    }

    private fun restartIfPlaying() { if (state == State.PLAYING) speakFrom(idx) }

    fun setText(t: String) {
        if (t == text) return
        stopInternal()
        text = t
        parts = split(t)
        idx = 0
        state = State.IDLE
        changed()
    }

    fun setIndex(i: Int) {
        idx = i.coerceIn(0, maxOf(0, parts.size - 1))
        if (state == State.PLAYING) speakFrom(idx) else changed()
    }

    fun indexAt(offset: Int): Int {
        val i = parts.indexOfFirst { offset < it.end }
        return if (i < 0) 0 else i
    }

    fun play(ctx: Context) {
        if (!ready || parts.isEmpty()) return
        if (idx >= parts.size) idx = 0
        state = State.PLAYING
        ReaderService.start(ctx)
        speakFrom(idx)
    }

    fun pause() {
        if (state != State.PLAYING) return
        gen++
        tts?.stop()
        state = State.PAUSED
        changed()
    }

    fun toggle(ctx: Context) { if (state == State.PLAYING) pause() else play(ctx) }

    fun stop() {
        stopInternal()
        idx = 0
        state = State.IDLE
        changed()
    }

    fun next() = setIndex(idx + 1)
    fun prev() = setIndex(idx - 1)

    fun sample(s: String) {
        val t = tts ?: return
        if (!ready) return
        if (state == State.PLAYING) pause()
        t.setSpeechRate(rate); t.setPitch(pitch)
        t.speak(s, TextToSpeech.QUEUE_FLUSH, null, "sample")
    }

    private fun stopInternal() {
        gen++
        tts?.stop()
        app?.let { ReaderService.stop(it) }
    }

    private fun speakFrom(start: Int) {
        val t = tts ?: return
        val g = ++gen
        t.setSpeechRate(rate)
        t.setPitch(pitch)
        idx = start
        queue(t, g, start, true)
        changed()
    }

    private fun queue(t: TextToSpeech, g: Int, from: Int, first: Boolean) {
        val to = minOf(parts.size, from + 40)
        for (i in from until to) {
            val mode = if (first && i == from) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            t.speak(parts[i].text, mode, null, "$g:$i")
        }
        queuedUntil = to
    }

    private fun parse(id: String?): Pair<Int, Int>? {
        val p = id?.split(':') ?: return null
        if (p.size != 2) return null
        val g = p[0].toIntOrNull() ?: return null
        val i = p[1].toIntOrNull() ?: return null
        return Pair(g, i)
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            main.post {
                val p = parse(utteranceId) ?: return@post
                if (p.first != gen) return@post
                idx = p.second
                val t = tts
                if (t != null && idx >= queuedUntil - 5 && queuedUntil < parts.size) queue(t, p.first, queuedUntil, false)
                changed()
            }
        }

        override fun onDone(utteranceId: String?) {
            main.post {
                val p = parse(utteranceId) ?: return@post
                if (p.first != gen) return@post
                if (p.second >= parts.size - 1) {
                    gen++
                    state = State.IDLE
                    idx = 0
                    app?.let { ReaderService.stop(it) }
                    changed()
                }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) { onDone(utteranceId) }

        override fun onError(utteranceId: String?, errorCode: Int) { onDone(utteranceId) }
    }

    fun split(t: String): List<Part> {
        val out = ArrayList<Part>()
        val re = Regex("[^.!?…\\n]+(?:[.!?…]+[\"'”»)]*)?")
        for (m in re.findAll(t)) {
            var s = m.range.first
            var end = m.range.last + 1
            while (s < end && t[s].isWhitespace()) s++
            while (end > s && t[end - 1].isWhitespace()) end--
            if (end <= s) continue
            var a = s
            while (end - a > 250) {
                var c = t.lastIndexOf(',', a + 250)
                if (c < a + 60) c = t.lastIndexOf(' ', a + 250)
                if (c < a + 60) c = a + 249
                out.add(Part(a, c + 1, t.substring(a, c + 1)))
                a = c + 1
                while (a < end && t[a].isWhitespace()) a++
            }
            if (end > a) out.add(Part(a, end, t.substring(a, end)))
        }
        return out
    }
}

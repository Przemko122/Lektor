package pl.lektor

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Zapisuje cały tekst jako plik audio .m4a (AAC). Uruchamiać w osobnym wątku. */
class Exporter(ctx: Context) {
    private val app = ctx.applicationContext
    @Volatile var cancelled = false

    companion object {
        fun chunks(parts: List<Speaker.Part>): List<String> {
            val out = ArrayList<String>()
            val sb = StringBuilder()
            for (p in parts) {
                if (sb.isNotEmpty() && sb.length + p.text.length > 2500) {
                    out.add(sb.toString()); sb.setLength(0)
                }
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(p.text)
            }
            if (sb.isNotEmpty()) out.add(sb.toString())
            return out
        }
    }

    class Pcm(val rate: Int, val ch: Int, val data: ByteArray)

    fun run(chunks: List<String>, engine: String?, voice: String?, rate: Float, pitch: Float, out: Uri, progress: (Int) -> Unit): String? {
        val main = Handler(Looper.getMainLooper())
        val initLatch = CountDownLatch(1)
        var status = TextToSpeech.ERROR
        var tts: TextToSpeech? = null
        main.post { tts = TextToSpeech(app, { s -> status = s; initLatch.countDown() }, engine) }
        if (!initLatch.await(20, TimeUnit.SECONDS) || status != TextToSpeech.SUCCESS) {
            main.post { tts?.shutdown() }
            return "Nie udało się uruchomić syntezatora"
        }
        val t = tts!!
        var latch = CountDownLatch(1)
        var failed = false
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { latch.countDown() }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { failed = true; latch.countDown() }
            override fun onError(utteranceId: String?, errorCode: Int) { failed = true; latch.countDown() }
        })
        val v = voice?.let { n -> try { t.voices?.firstOrNull { it.name == n } } catch (e: Exception) { null } }
        if (v != null) t.voice = v else t.language = Locale("pl", "PL")
        t.setSpeechRate(rate)
        t.setPitch(pitch)

        val tmp = File(app.cacheDir, "lektor_export.m4a")
        val wav = File(app.cacheDir, "lektor_chunk.wav")
        tmp.delete()
        var writer: AacWriter? = null
        try {
            for ((i, c) in chunks.withIndex()) {
                if (cancelled) return "Anulowano"
                wav.delete()
                latch = CountDownLatch(1)
                failed = false
                if (t.synthesizeToFile(c, Bundle(), wav, "x$i") != TextToSpeech.SUCCESS) return "Błąd syntezatora mowy"
                if (!latch.await(10, TimeUnit.MINUTES)) return "Syntezator nie odpowiada"
                if (failed) return "Ten głos nie pozwala zapisywać do pliku — wybierz inny głos"
                val pcm = readWav(wav) ?: return "Nieobsługiwany format dźwięku z syntezatora"
                val w = writer ?: AacWriter(tmp.path, pcm.rate, pcm.ch).also { writer = it }
                w.write(pcm.data)
                w.write(ByteArray((pcm.rate / 4) * pcm.ch * 2))
                progress(i + 1)
            }
            val w = writer ?: return "Brak tekstu do zapisania"
            w.finish()
            writer = null
            val os = app.contentResolver.openOutputStream(out, "wt") ?: return "Nie można zapisać pliku"
            os.use { o -> tmp.inputStream().use { it.copyTo(o) } }
            return null
        } catch (e: Exception) {
            return "Błąd: ${e.message}"
        } finally {
            try { writer?.release() } catch (e: Exception) { }
            wav.delete()
            tmp.delete()
            main.post { t.shutdown() }
        }
    }

    private fun readWav(f: File): Pcm? {
        if (!f.exists()) return null
        val b = f.readBytes()
        if (b.size < 44 || String(b, 0, 4, Charsets.US_ASCII) != "RIFF") return null
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var rate = 0
        var ch = 1
        var bits = 16
        while (pos + 8 <= b.size) {
            val id = String(b, pos, 4, Charsets.US_ASCII)
            val len = bb.getInt(pos + 4)
            val body = pos + 8
            if (id == "fmt ") {
                ch = bb.getShort(body + 2).toInt()
                rate = bb.getInt(body + 4)
                bits = bb.getShort(body + 14).toInt()
            } else if (id == "data") {
                val end = if (len <= 0 || body + len > b.size) b.size else body + len
                val frame = 2 * maxOf(1, ch)
                val size = (end - body) / frame * frame
                return if (bits == 16 && rate > 0) Pcm(rate, maxOf(1, ch), b.copyOfRange(body, body + size)) else null
            }
            if (len < 0) return null
            pos = body + len + (len and 1)
        }
        return null
    }

    private class AacWriter(path: String, private val rate: Int, private val ch: Int) {
        private val codec: MediaCodec
        private val muxer = MediaMuxer(path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private var track = -1
        private var started = false
        private var frames = 0L
        private val info = MediaCodec.BufferInfo()

        init {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, ch)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 64000 * ch)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        }

        fun write(pcm: ByteArray, eos: Boolean = false) {
            val frameBytes = 2 * ch
            var off = 0
            while (off < pcm.size || eos) {
                val inIdx = codec.dequeueInputBuffer(10000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)!!
                    buf.clear()
                    var n = minOf(buf.remaining(), pcm.size - off)
                    n -= n % frameBytes
                    buf.put(pcm, off, n)
                    val pts = frames * 1_000_000L / rate
                    off += n
                    frames += n / frameBytes
                    val last = eos && off >= pcm.size
                    codec.queueInputBuffer(inIdx, 0, n, pts, if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if (last) { drain(true); return }
                }
                drain(false)
            }
        }

        private fun drain(end: Boolean) {
            while (true) {
                val o = codec.dequeueOutputBuffer(info, 10000)
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!end) return
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    started = true
                } else if (o >= 0) {
                    val buf = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buf, info)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }

        fun finish() {
            write(ByteArray(0), true)
            release()
        }

        fun release() {
            try { codec.stop() } catch (e: Exception) { }
            try { codec.release() } catch (e: Exception) { }
            try { if (started) muxer.stop() } catch (e: Exception) { }
            try { muxer.release() } catch (e: Exception) { }
            started = false
        }
    }
}

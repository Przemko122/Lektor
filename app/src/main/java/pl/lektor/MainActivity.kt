package pl.lektor

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.text.Editable
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var edit: EditText
    private lateinit var status: TextView
    private lateinit var play: ImageButton
    private lateinit var engineSp: Spinner
    private lateinit var voiceSp: Spinner
    private lateinit var onlyPl: CheckBox
    private lateinit var rate: SeekBar
    private lateinit var pitch: SeekBar
    private lateinit var rateLabel: TextView
    private lateinit var pitchLabel: TextView

    private val highlight = BackgroundColorSpan(0x88FFCC33.toInt())
    private var suppressWatcher = false
    private var autoPlayWhenReady = false
    private var engines: List<TextToSpeech.EngineInfo> = emptyList()
    private var voices: List<Voice> = emptyList()
    private var lastShownIdx = -1
    private var docId: Long? = null
    private val listener: () -> Unit = { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences("lektor", MODE_PRIVATE)

        edit = findViewById(R.id.edit)
        status = findViewById(R.id.status)
        play = findViewById(R.id.play)
        engineSp = findViewById(R.id.engine)
        voiceSp = findViewById(R.id.voice)
        onlyPl = findViewById(R.id.onlyPl)
        rate = findViewById(R.id.rate)
        pitch = findViewById(R.id.pitch)
        rateLabel = findViewById(R.id.rateLabel)
        pitchLabel = findViewById(R.id.pitchLabel)

        migrateOldText()
        if (Speaker.text.isEmpty()) {
            val id = prefs.getLong("currentDoc", -1L)
            if (id > 0 && Library.exists(this, id)) {
                val i = Library.idx(this, id)
                val t = Library.text(this, id)
                docId = id
                Speaker.docId = id
                setEditText(t)
                Speaker.setText(t)
                Speaker.setIndex(i)
            }
        } else {
            docId = Speaker.docId
            setEditText(Speaker.text)
        }

        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher) return
                val t = s?.toString() ?: ""
                if (t.isBlank()) {
                    docId?.let { Library.remove(this@MainActivity, it) }
                    setDoc(null)
                    Speaker.setText(t)
                    return
                }
                val id = docId ?: System.currentTimeMillis()
                setDoc(id)
                Speaker.setText(t)
                Library.saveText(this@MainActivity, id, t, Speaker.parts.size)
            }
        })

        val r = prefs.getFloat("rate", 1f)
        val p = prefs.getFloat("pitch", 1f)
        rate.progress = ((r - 0.5f) / 0.05f).toInt()
        pitch.progress = ((p - 0.5f) / 0.05f).toInt()
        Speaker.setParams(r, p)
        labels()
        val seek = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) = labels()
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                val nr = rateValue(); val np = pitchValue()
                prefs.edit().putFloat("rate", nr).putFloat("pitch", np).apply()
                Speaker.setParams(nr, np)
            }
        }
        rate.setOnSeekBarChangeListener(seek)
        pitch.setOnSeekBarChangeListener(seek)

        onlyPl.isChecked = prefs.getBoolean("onlyPl", true)
        onlyPl.setOnCheckedChangeListener { _, c ->
            prefs.edit().putBoolean("onlyPl", c).apply()
            fillVoices()
        }

        engineSp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val name = engines.getOrNull(pos)?.name ?: return
                val current = Speaker.enginePkg ?: Speaker.defaultEngine()
                if (name == current) return
                prefs.edit().putString("engine", name).remove("voice").apply()
                status.text = "Uruchamiam silnik mowy…"
                Speaker.init(this@MainActivity, name) {
                    Speaker.setVoice(null)
                    fillEngines(); fillVoices(); refresh()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        voiceSp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val v = voices.getOrNull(pos) ?: return
                if (v.name == Speaker.currentVoiceName()) return
                prefs.edit().putString("voice", v.name).apply()
                Speaker.setVoice(v.name)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val settings = findViewById<View>(R.id.settings)
        val toggle = findViewById<Button>(R.id.settingsToggle)
        toggle.setOnClickListener {
            val show = settings.visibility != View.VISIBLE
            settings.visibility = if (show) View.VISIBLE else View.GONE
            toggle.text = if (show) "Głos ▴" else "Głos ▾"
            if (show) hideKeyboard()
        }

        findViewById<Button>(R.id.test).setOnClickListener {
            Speaker.sample("Cześć! Tak brzmi ten głos. Mogę czytać szybciej albo wolniej.")
        }
        findViewById<Button>(R.id.install).setOnClickListener { openVoiceDownloads() }
        findViewById<Button>(R.id.export).setOnClickListener { startExport() }
        findViewById<Button>(R.id.library).setOnClickListener { showLibrary() }

        findViewById<Button>(R.id.paste).setOnClickListener {
            val cm = getSystemService(ClipboardManager::class.java)
            val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
            if (t.isNullOrBlank()) toast("Schowek jest pusty") else newDoc(t)
        }
        findViewById<Button>(R.id.clear).setOnClickListener {
            Speaker.halt()
            setDoc(null)
            setEditText("")
            Speaker.setText("")
            edit.requestFocus()
        }

        play.setOnClickListener { onPlay() }
        play.setOnLongClickListener {
            Speaker.stop()
            toast("Zatrzymano — następnym razem od początku")
            true
        }
        findViewById<ImageButton>(R.id.prev).setOnClickListener { Speaker.prev() }
        findViewById<ImageButton>(R.id.next).setOnClickListener { Speaker.next() }
        findViewById<Button>(R.id.back30).setOnClickListener { Speaker.skipSeconds(-30) }
        findViewById<Button>(R.id.fwd30).setOnClickListener { Speaker.skipSeconds(30) }

        status.text = "Uruchamiam silnik mowy…"
        Speaker.init(this, prefs.getString("engine", null)) { onTtsReady() }

        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        Speaker.addListener(listener)
        lastShownIdx = -1
        refresh()
    }

    override fun onStop() {
        Speaker.removeListener(listener)
        super.onStop()
    }

    private fun onTtsReady() {
        if (!Speaker.ready) {
            status.text = "Nie udało się uruchomić syntezatora mowy."
            return
        }
        val savedVoice = prefs.getString("voice", null)
        if (savedVoice != null && Speaker.currentVoiceName() != savedVoice) Speaker.setVoice(savedVoice)
        fillEngines()
        fillVoices()
        refresh()
        if (autoPlayWhenReady) {
            autoPlayWhenReady = false
            onPlay()
        }
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val t = when (i.action) {
            Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }
        if (t.isNullOrBlank()) return
        i.action = Intent.ACTION_MAIN
        newDoc(t)
        if (Speaker.ready) onPlay() else autoPlayWhenReady = true
    }

    private fun onPlay() {
        if (Speaker.state == Speaker.State.PLAYING) {
            Speaker.pause()
            return
        }
        if (edit.text.isBlank()) {
            toast("Najpierw wklej tekst")
            return
        }
        if (!Speaker.ready) {
            autoPlayWhenReady = true
            return
        }
        if (Speaker.state == Speaker.State.IDLE) {
            val c = edit.selectionStart
            if (edit.hasFocus() && c > 0 && c < edit.text.length) Speaker.setIndex(Speaker.indexAt(c))
        }
        askNotificationPermission()
        hideKeyboard()
        edit.clearFocus()
        Speaker.play(this)
    }

    private fun refresh() {
        val playing = Speaker.state == Speaker.State.PLAYING
        play.setImageResource(if (playing) R.drawable.ic_pause_dark else R.drawable.ic_play_dark)
        play.contentDescription = if (playing) "Pauza" else "Czytaj"

        val n = Speaker.parts.size
        status.text = when {
            !Speaker.ready -> status.text
            n == 0 -> "Głos: ${voiceLabelShort()}"
            Speaker.state == Speaker.State.IDLE && Speaker.idx == 0 -> "$n zdań · ok. ${minutes()} min · ${voiceLabelShort()}"
            else -> "Zdanie ${Speaker.idx + 1} z $n"
        }

        val txt = edit.text
        val part = Speaker.parts.getOrNull(Speaker.idx)
        val show = part != null && Speaker.state != Speaker.State.IDLE && txt.length == Speaker.text.length && part.end <= txt.length
        if (show && part != null) {
            txt.setSpan(highlight, part.start, part.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (Speaker.idx != lastShownIdx) {
                lastShownIdx = Speaker.idx
                edit.post { edit.bringPointIntoView(part.end); edit.bringPointIntoView(part.start) }
            }
        } else {
            txt.removeSpan(highlight)
            lastShownIdx = -1
        }
    }

    private fun minutes(): Int {
        val words = Speaker.text.split(Regex("\\s+")).count { it.isNotEmpty() }
        return maxOf(1, Math.round(words / 150f / rateValue()))
    }

    private fun voiceLabelShort(): String = Speaker.currentVoiceName() ?: "domyślny"

    private fun fillEngines() {
        engines = Speaker.engines()
        engineSp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, engines.map { it.label })
        val current = Speaker.enginePkg ?: Speaker.defaultEngine()
        val i = engines.indexOfFirst { it.name == current }
        if (i >= 0) engineSp.setSelection(i, false)
    }

    private fun fillVoices() {
        val all = Speaker.voices()
        val pl = all.filter { it.locale.language == "pl" }
        voices = if (onlyPl.isChecked && pl.isNotEmpty()) pl else all
        if (onlyPl.isChecked && pl.isEmpty() && all.isNotEmpty()) {
            toast("Ten silnik nie ma polskich głosów — kliknij „Pobierz głosy”")
        }
        voiceSp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voices.mapIndexed { n, v -> voiceLabel(n, v) })
        val i = voices.indexOfFirst { it.name == Speaker.currentVoiceName() }
        if (i >= 0) voiceSp.setSelection(i, false)
    }

    private fun voiceLabel(n: Int, v: Voice): String {
        val sb = StringBuilder()
        sb.append(v.locale.getDisplayName(java.util.Locale("pl")))
        sb.append(" · ").append(v.name)
        if (v.isNetworkConnectionRequired) sb.append(" · online")
        if (v.quality >= Voice.QUALITY_VERY_HIGH) sb.append(" ★★") else if (v.quality >= Voice.QUALITY_HIGH) sb.append(" ★")
        return sb.toString()
    }

    private fun openVoiceDownloads() {
        val pkg = Speaker.enginePkg ?: Speaker.defaultEngine()
        val tries = listOf(
            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply { if (pkg != null) setPackage(pkg) },
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(android.provider.Settings.ACTION_SETTINGS)
        )
        for (i in tries) {
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                toast("Po pobraniu wróć tutaj — lista głosów się odświeży")
                return
            } catch (e: Exception) { }
        }
    }

    override fun onResume() {
        super.onResume()
        if (Speaker.ready) { fillEngines(); fillVoices() }
    }

    private fun labels() {
        rateLabel.text = String.format("Tempo: %.2f×", rateValue())
        pitchLabel.text = String.format("Wysokość głosu: %.2f", pitchValue())
    }

    private fun rateValue() = 0.5f + rate.progress * 0.05f
    private fun pitchValue() = 0.5f + pitch.progress * 0.05f

    private fun setEditText(t: String) {
        suppressWatcher = true
        edit.setText(t)
        suppressWatcher = false
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(edit.windowToken, 0)
    }

    private fun setDoc(id: Long?) {
        docId = id
        Speaker.docId = id
        prefs.edit().putLong("currentDoc", id ?: -1L).apply()
    }

    private fun newDoc(t: String) {
        Speaker.halt()
        val id = System.currentTimeMillis()
        setDoc(id)
        setEditText(t)
        Speaker.setText(t)
        Library.saveText(this, id, t, Speaker.parts.size)
        edit.setSelection(0)
        refresh()
    }

    private fun openDoc(id: Long) {
        if (id == docId) return
        Speaker.halt()
        val i = Library.idx(this, id)
        val t = Library.text(this, id)
        setDoc(id)
        setEditText(t)
        Speaker.setText(t)
        Speaker.setIndex(i)
        Library.touch(this, id)
        lastShownIdx = -1
        refresh()
        toast("Otwarto — naciśnij ▶, żeby czytać dalej")
    }

    private fun showLibrary() {
        val docs = Library.list(this)
        if (docs.isEmpty()) {
            toast("Biblioteka jest pusta — wklej albo udostępnij tekst")
            return
        }
        val df = java.text.SimpleDateFormat("d.MM HH:mm", java.util.Locale("pl"))
        val labels = docs.map { d ->
            val i = if (d.id == docId) Speaker.idx else Library.idx(this, d.id)
            val pct = if (d.parts > 0) i * 100 / d.parts else 0
            (if (d.id == docId) "▶ " else "") + d.title + "\n" + pct + "% · " + df.format(java.util.Date(d.ts))
        }.toTypedArray()
        val dlg = AlertDialog.Builder(this)
            .setTitle("Biblioteka (przytrzymaj, żeby usunąć)")
            .setItems(labels) { _, w -> openDoc(docs[w].id) }
            .setNegativeButton("Zamknij", null)
            .create()
        dlg.show()
        dlg.listView.setOnItemLongClickListener { _, _, pos, _ ->
            val d = docs[pos]
            AlertDialog.Builder(this)
                .setMessage("Usunąć „${d.title}” z biblioteki?")
                .setPositiveButton("Usuń") { _, _ ->
                    Library.remove(this, d.id)
                    if (d.id == docId) setDoc(null)
                    dlg.dismiss()
                    showLibrary()
                }
                .setNegativeButton("Anuluj", null)
                .show()
            true
        }
    }

    private fun migrateOldText() {
        val old = prefs.getString("text", null) ?: return
        if (old.isNotBlank()) {
            val id = System.currentTimeMillis()
            Library.saveText(this, id, old, Speaker.split(old).size)
            Library.saveIdx(this, id, prefs.getInt("idx", 0))
            prefs.edit().putLong("currentDoc", id).apply()
        }
        prefs.edit().remove("text").remove("idx").apply()
    }

    private fun startExport() {
        if (Speaker.parts.isEmpty()) {
            toast("Najpierw wklej tekst")
            return
        }
        val name = "Lektor - " + Library.titleOf(Speaker.text).take(40).replace(Regex("[\\\\/:*?\"<>|]"), "") + ".m4a"
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("audio/mp4")
            .putExtra(Intent.EXTRA_TITLE, name)
        try {
            startActivityForResult(i, 7)
        } catch (e: Exception) {
            toast("Brak aplikacji do zapisywania plików")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 7 && resultCode == RESULT_OK) data?.data?.let { runExport(it) }
    }

    private fun runExport(uri: Uri) {
        if (Speaker.state == Speaker.State.PLAYING) Speaker.pause()
        val chunks = Exporter.chunks(Speaker.parts)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = chunks.size
        bar.setPadding(60, 30, 60, 0)
        val ex = Exporter(this)
        val dlg = AlertDialog.Builder(this)
            .setTitle("Zapisuję plik audio…")
            .setView(bar)
            .setCancelable(false)
            .setNegativeButton("Anuluj") { _, _ -> ex.cancelled = true }
            .show()
        val engine = Speaker.enginePkg
        val voice = Speaker.currentVoiceName()
        val r = Speaker.rate
        val p = Speaker.pitch
        Thread {
            val err = ex.run(chunks, engine, voice, r, p, uri) { done -> runOnUiThread { bar.progress = done } }
            runOnUiThread {
                try { dlg.dismiss() } catch (e: Exception) { }
                Toast.makeText(this, err ?: "Zapisano plik audio", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("askedNotif", false)
        ) {
            prefs.edit().putBoolean("askedNotif", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

package com.whalesense.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PointF
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.view.*
import android.widget.*
import com.whalesense.data.*
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var motion: Motion
    private lateinit var map: MapView
    private lateinit var rec: WhaleRecorder
    private lateinit var status: TextView
    private val buttons = ArrayList<Button>()
    private val worker = Executors.newSingleThreadExecutor()
    private var cals: List<Calibration> = listOf()
    private var veto: List<Double> = listOf()
    private var session = 1
    private var personal: Personal? = null
    private var liveCal: Calibration? = null
    private var calPings: ArrayList<Profile>? = null
    private var deepCals: List<Calibration> = listOf()
    private var deepVeto: List<Double> = listOf()
    private var offset = 0.0            // cm, learned from a wall at 1 m
    private val d get() = resources.displayMetrics.density

    private lateinit var list: TextView
    private lateinit var stop: Button
    @Volatile private var cancelled = false
    private val optionKeys = arrayOf("large", "contrast", "vibrate", "speak")
    private val optionNames = arrayOf("Larger text", "High contrast", "Vibrate when done", "Speak results aloud")
    private val on = BooleanArray(4)
    private val baseSize = HashMap<TextView, Float>()
    private var voice: android.speech.tts.TextToSpeech? = null
    private lateinit var screen: ScrollView

    private fun apply(v: View) {
        if (v is TextView) {
            val size = baseSize.getOrPut(v) { v.textSize }
            v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, if (on[0]) size * 1.35f else size)
        }
        if (v is Button) (v.tag as? Int)?.let { accent ->
            val shape = (v.background as android.graphics.drawable.LayerDrawable).getDrawable(0) as GradientDrawable
            if (accent == 0) {
                shape.setColor((if (on[1]) 0xFF000000 else 0xFF151C33).toInt())
                shape.setStroke(dp(2), (if (on[1]) 0xFFFFFFFF else 0xFF8B95B0).toInt())
            } else shape.setColor(if (on[1]) 0xFFFFE000.toInt() else accent)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) apply(v.getChildAt(i))
    }

    private fun applyOptions() {
        screen.setBackgroundColor((if (on[1]) 0xFF000000 else 0xFF0B1020).toInt())
        apply(screen)
        if (on[3] && voice == null) voice = android.speech.tts.TextToSpeech(this) { state ->
            if (state == android.speech.tts.TextToSpeech.SUCCESS) {
                val v = voice?.voices.orEmpty().firstOrNull { !it.isNetworkConnectionRequired && it.locale.language == "en" }
                if (v != null) voice?.setVoice(v)
            }
        }
    }

    private fun chooseOptions() {
        android.app.AlertDialog.Builder(this).setTitle("Options")
            .setMultiChoiceItems(optionNames, on.copyOf()) { _, i, checked ->
                on[i] = checked
                getSharedPreferences(if (i < 2) "sonar-ui" else "MainActivity", MODE_PRIVATE).edit().putBoolean(optionKeys[i], checked).apply()
                applyOptions()
            }
            .setPositiveButton("Done", null).show()
    }

    private fun dp(v: Int) = (v * d).toInt()

    private fun label(t: String, size: Float, color: Int) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); setPadding(0, dp(6), 0, dp(6)) }

    private lateinit var bar: ProgressBar
    private val needsCal = ArrayList<Button>()

    /** accent != 0 makes a filled main button in the module's colour. */
    private fun button(parent: LinearLayout, title: String, accent: Int, mic: Boolean = true, act: () -> Unit) = Button(this).apply {
        text = title; setAllCaps(false); textSize = 18f; minHeight = dp(56); minimumHeight = dp(56)
        setTextColor(if (accent != 0) 0xFF0B1020.toInt() else -1)
        val shape = GradientDrawable().apply {
            cornerRadius = 14 * d
            if (accent != 0) setColor(accent) else { setColor(0xFF151C33.toInt()); setStroke(dp(2), 0xFF8B95B0.toInt()) }
        }
        val ring = GradientDrawable().apply { cornerRadius = 14 * d; setColor(0); setStroke(dp(4), -1) }
        background = android.graphics.drawable.LayerDrawable(arrayOf(shape, android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), ring) }))
        tag = accent
        setOnClickListener {
            if (!mic || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) act()
            else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    /** One module: its own colour edge and heading. */
    private fun card(root: LinearLayout, title: String, help: String, color: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(16))
        background = GradientDrawable().apply { cornerRadius = 20 * d; setColor(0xFF151C33.toInt()); setStroke(dp(2), color) }
        addView(label(title, 20f, color))
        addView(label(help, 15f, -1))
        root.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    }

    private fun locks() = needsCal.forEach { it.isEnabled = cals.isNotEmpty(); it.alpha = if (it.isEnabled) 1f else 0.4f }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        title = "WhaleSense"
        motion = Motion(this) { map.path.add(PointF(motion.x, motion.y)); map.invalidate() }
        rec = WhaleRecorder(this).also { it.cancelled = { cancelled } }
        map = MapView(this, motion)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        val section = intent.getStringExtra("panel") ?: "All tools"
        root.addView(label(section, 26f, -1))
        Button(this).apply {
            text = "Back to sonar"; setAllCaps(false); minHeight = dp(48)
            setOnClickListener { finish() }; root.addView(this)
        }
        Button(this).apply {
            text = "Options"; setAllCaps(false); textSize = 16f; minHeight = dp(48)
            setOnClickListener { chooseOptions() }; root.addView(this)
        }
        status = label("Ready. The microphone is off.", 19f, -1).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; minLines = 2 }
        root.addView(status)
        stop = button(root, "Stop", 0xFFFF9D8A.toInt(), false) { cancelled = true; status.text = "Stopping…" }
        stop.visibility = View.GONE

        adapter = Learner(java.io.File(filesDir, "answers2.csv"))
        val teach = card(root, "Teach it", "After an echo, answer if you like. Your answers stay on this phone.", 0xFF2DD4BF.toInt())
        yesButton = button(teach, "Yes, something is there", 0, false) { answer(true) }
        noButton = button(teach, "No, nothing is there", 0, false) { answer(false) }
        learned = label("", 15f, -1); teach.addView(learned)
        button(teach, "Forget my answers", 0, false) { teacher.execute { synchronized(adapter) { adapter.clear() }; runOnUiThread { offer(null) } } }
        offer(null)

        val zero = card(root, "Mapping", "Calibrate once for manual scans. Range starts at 50 cm.", 0xFF2DD4BF.toInt())
        needsCal.add(button(zero, "Start mapping", 0xFF2DD4BF.toInt()) { auto() })
        buttons.add(button(zero, "Test microphone", 0) { job { rec.test() } })

        val one = card(root, "Calibration", "Teach the app your phone. Rest it on something, point at open space " +
            "(3 m clear), keep quiet. A few minutes. Scan from the same kind of surface.", 0xFF2DD4BF.toInt())
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 20; contentDescription = "Calibration progress"
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF2DD4BF.toInt()) }
        one.addView(bar, LinearLayout.LayoutParams(-1, dp(16)))
        buttons.add(button(one, "Calibrate", 0xFF2DD4BF.toInt()) { calibrate() })

        val two = card(root, "Manual scan", "Point at a wall, hold still. Requires calibration.", 0xFF7CB7FF.toInt())
        needsCal.add(button(two, "Scan", 0xFF7CB7FF.toInt()) { scan() })
        needsCal.add(button(two, "Tune with a wall at 1 metre (optional)", 0) { tune() })

        val deep = card(root, "Deep scan", "For weak echoes. Needs its own calibration (about 8 minutes). " +
            "Rest the phone on a stand.", 0xFF7CB7FF.toInt())
        buttons.add(button(deep, "Calibrate deep scan", 0) { calibrateDeep() })
        buttons.add(button(deep, "Deep scan", 0) { deepScan() })

        val three = card(root, "Your map", "Rings show range. The arrow is phone orientation. Echoes can come from any direction.", 0xFFFBBF24.toInt())
        map.contentDescription = "Map. No walls mapped yet."
        three.addView(map, LinearLayout.LayoutParams(-1, dp(300)))
        list = label(map.summary(), 16f, -1); three.addView(list)
        buttons.add(button(three, "Clear map", 0, false) { motion.reset(); map.reset(); refresh() })

        val remember = card(root, "Places", "Save a spot with its map. Later, stand there and ask where you are.", 0xFFF9A8D4.toInt())
        needsCal.add(button(remember, "Save this place", 0xFFF9A8D4.toInt()) { savePlace() })
        needsCal.add(button(remember, "Where am I?", 0) { whereAmI() })

        val five = card(root, "Test recordings", "Saves microphone audio on this phone. Nearby speech may be captured.", 0xFFC4A5FF.toInt())
        lateinit var sb: Button
        sb = button(five, "Session 1 of 3. Press to change", 0, false) { session = session % 3 + 1; sb.text = "Session $session of 3. Press to change" }
        buttons.add(sb)
        buttons.add(button(five, "Record open space", 0) { collect(-1) })
        buttons.add(button(five, "Record wall at 1 metre", 0) { collect(100) })
        buttons.add(button(five, "Record wall at 2 metres", 0) { collect(200) })
        buttons.addAll(needsCal)

        fun showOnly(vararg visible: View) {
            for (v in listOf(teach, zero, one, two, deep, three, remember, five))
                v.visibility = if (v in visible) View.VISIBLE else View.GONE
        }
        when (section) {
            "Signals" -> showOnly(zero, two, deep, three, one)
            "Calibration" -> showOnly(one, two, deep)
            "Places" -> showOnly(remember, one, zero, three)
            "Test recordings" -> showOnly(five)
            "Teach" -> showOnly(teach, one, two)
        }
        screen = ScrollView(this).apply { addView(root) }
        setContentView(screen)
        protectControls(screen)
        optionKeys.forEachIndexed { i, key -> on[i] = getSharedPreferences("sonar-ui", MODE_PRIVATE).getBoolean(key, getSharedPreferences("MainActivity", MODE_PRIVATE).getBoolean(key, false)) }
        applyOptions(); loadCal(); locks()
        if (!motion.hasAccelerometer) status.text = "No accelerometer found. Step counting is off."
    }

    private fun refresh() { list.text = map.summary(); map.contentDescription = "Map. " + map.summary(); map.invalidate() }

    private fun say(t: String) = runOnUiThread { status.text = t; map.invalidate() }

    private fun job(work: () -> String) {
        if (running) return
        running = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buttons.forEach { it.isEnabled = false; it.alpha = 0.4f }
        cancelled = false; stop.visibility = View.VISIBLE
        worker.execute {
            val end = try {
                EchoNet.prepare { assets.open(EchoNet.ASSET).use { it.readBytes() } }
                work()
            }
            catch (e: Exception) { if (cancelled) "Stopped" else "Check signal. "+(e.message ?: "Try again") }
            say(end)
            runOnUiThread {
                buttons.forEach { it.isEnabled = true; it.alpha = 1f }
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                running = false; stop.visibility = View.GONE; locks(); refresh()
                if (on[2]) status.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                if (on[3] && voice?.voice?.isNetworkConnectionRequired == false) voice?.speak(end.replace("✓", "").replace("–", "").replace("?", ""),
                    android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "result")
            }
        }
    }

    /** One capture of all three bands. Rejected if the phone moved during it. */
    private fun listen(label: String): List<Profile> {
        if (cancelled) error("stopped by you")
        val wait = System.currentTimeMillis()
        while (!motion.still) {
            if (cancelled) error("Stopped")
            if (System.currentTimeMillis() - wait > 15000) error("phone never became still, rest it on something")
            say("$label: hold the phone still"); Thread.sleep(200)
        }
        say(label)
        val start = System.currentTimeMillis()
        val raw = rec.captureRaw()
        if (cancelled) error("Stopped")
        if (motion.movedSince(start)) error("phone moved, try again")
        return raw.map { (b, x) -> WhaleCalibrator.profile(x, b.first, b.second,
            perPing = if (b.first == 16000) calPings else null) }
    }

    private fun calibrate() = job {
        val before = rec.locked; rec.locked = -1
        var passed = false
        try {
            val kept = ArrayList<Profile>(); calPings = kept
            val runs = try { (1..20).map { n -> runOnUiThread { bar.progress = n - 1 }; listen("Calibrating $n of 20, stay quiet") } } finally { calPings = null }
            val c = (0..2).map { j -> WhaleCalibrator.calibrate(runs.take(10).map { it[j] }) }
            // the other 10 captures test it: with nothing there, it must not report walls
            val test = runs.drop(10)
            val falseWalls = test.count { WhaleCalibrator.decide(it, c, listOf()).state == "confirmed" }
            val changed = test.count { WhaleCalibrator.drift(it, c) > DRIFT }
            check(falseWalls < 2 && changed < 2) { "calibration rejected: $falseWalls of 10 test captures showed a wall and $changed changed. Clear the space, rest the phone firmly and try again" }
            say("Learning this phone")
            val live = WhaleCalibrator.calibrate(kept)
            val v = WhaleCalibrator.vetoList(test, c)
            personal = Personalizer.train(test, c)
            cals = c; liveCal = live; veto = v; offset = 0.0; passed = true
            saveCal(); runOnUiThread { bar.progress = 20 }
            "Calibrated and checked. Point at a wall 1 m away and tap Scan."
        } finally { if (!passed) rec.locked = before }
    }

    private fun scan() {
        if (cals.isEmpty()) { say("Calibrate first."); return }
        job {
            val yaw = motion.heading
            val r = judge(listen("Scanning, hold still"))
            val cm = (r.distanceCm ?: 0.0) + offset
            if (r.state == "confirmed") runOnUiThread { map.walls.add(Wall(motion.x, motion.y, yaw, (cm / 100).toFloat())); map.invalidate() }
            when (r.state) {
                "confirmed" -> "Echo about %.0f cm away".format(cm)
                "possible" -> "? Possible wall at %.0f cm, not mapped. Scan again".format(cm)
                else -> "No clear echo. Obstacles may be nearby."
            } + if (r.moving) " · movement nearby" else ""
        }
    }

    private fun tune() {
        if (cals.isEmpty()) { say("Calibrate first."); return }
        job {
            val r = judge(listen("Tuning: wall at exactly 1 m, hold still"))
            val cm = r.distanceCm
            if (r.state == "confirmed" && cm != null && kotlin.math.abs(100 - cm) <= 15) {
                offset = 100 - cm; saveCal(); "Tuned. Correction %+.0f cm".format(offset)
            } else "Not tuned: no clear wall near 1 m. Check the distance and try again."
        }
    }

    /** Three captures averaged with phase kept: less random noise, so weaker echoes show. */
    private fun listenDeep(label: String): List<Profile> {
        val runs = (1..3).map { listen("$label, part $it of 3") }
        fun mean(p: List<Profile>, blocks: List<Profile> = emptyList()) = Profile(
            DoubleArray(WhaleCalibrator.L) { l -> p.sumOf { it.re[l] } / p.size },
            DoubleArray(WhaleCalibrator.L) { l -> p.sumOf { it.im[l] } / p.size }, blocks)
        return (0..2).map { b -> mean(runs.map { it[b] }, (0..3).map { t -> mean(runs.map { it[b].blocks[t] }) }) }
    }

    private fun calibrateDeep() = job {
        deepCals = listOf()
        val runs = (1..11).map { listenDeep("Deep calibration $it of 11, open space, do not move") }
        val c = (0..2).map { j -> WhaleCalibrator.calibrate(runs.take(6).map { it[j] }) }
        deepVeto = WhaleCalibrator.vetoList(runs.drop(6), c); deepCals = c
        "Deep scan ready. Point at the wall without moving the phone's stand, then press Deep scan."
    }

    private fun deepScan() {
        if (deepCals.isEmpty()) { say("Run deep calibration first."); return }
        job {
            val yaw = motion.heading
            val run = listenDeep("Deep scan, hold still")
            check(WhaleCalibrator.drift(run, deepCals) <= DRIFT) { "the setup changed. Run deep calibration again" }
            val r = EchoNet.evaluate(run, deepCals, deepVeto)
            val cm = (r.distanceCm ?: 0.0) + offset
            if (r.state == "confirmed") runOnUiThread { map.walls.add(Wall(motion.x, motion.y, yaw, (cm / 100).toFloat())); map.invalidate() }
            when (r.state) {
                "confirmed" -> "Echo about %.0f cm away".format(cm)
                "possible" -> "? Possible wall at %.0f cm, not mapped".format(cm)
                else -> "No clear echo. Obstacles may be nearby."
            }
        }
    }

    private var running = false
    private val DRIFT = 0.35

    private fun auto() {
        if (running) return
        if (cals.isEmpty()) { say("Calibrate first."); return }
        job {
            while (!cancelled) {
                if (!motion.still) { say("Hold still for a moment to measure"); Thread.sleep(300); continue }
                val yaw = motion.heading
                val run = try { listen("Measuring") } catch (e: IllegalStateException) {
                    if (cancelled) break; if (e.message?.startsWith("phone moved") == true) continue else throw e }
                val r = try { judge(run) } catch (e: IllegalStateException) { say(e.message ?: "Calibrate again"); Thread.sleep(2000); continue }
                val here = if (places.all.isEmpty()) null else places.match(printOf(run))?.name
                val cm = (r.distanceCm ?: 0.0) + offset
                java.io.File(rec.dir, "results.csv").appendText("${System.currentTimeMillis()},${r.state},${if(r.distanceCm == null) "" else cm.toInt()},${yaw.toInt()}\n")
                if (r.state == "confirmed") runOnUiThread {
                    val m = (cm / 100).toFloat()
                    if (map.walls.none { kotlin.math.hypot(it.x - motion.x, it.y - motion.y) < 0.3f &&
                            kotlin.math.abs(it.metres - m) < 0.2f && kotlin.math.abs(it.heading - yaw) < 30 })
                        map.walls.add(Wall(motion.x, motion.y, yaw, m))
                    refresh()
                }
                say(when (r.state) {
                    "confirmed" -> "Echo about %.0f cm away".format(cm)
                    "possible" -> "? Possible wall at %.0f cm".format(cm)
                    else -> "No clear echo. Obstacles may be nearby."
                } + (here?.let { " · looks like $it" } ?: ""))
                Thread.sleep(1500)
            }
            "Automatic mapping paused."
        }
    }

    private val places by lazy { Places(this) }
    private val calFile get() = java.io.File(filesDir, "calibration2.bin")

    private fun saveCal() = java.io.DataOutputStream(calFile.outputStream().buffered()).use { o ->
        (cals + (liveCal ?: cals[1])).forEach { c -> listOf(c.refRe, c.refIm, c.sigma).forEach { a -> a.forEach { o.writeDouble(it) } } }
        o.writeDouble(offset); o.writeInt(veto.size); veto.forEach { o.writeDouble(it) }
        o.writeBoolean(liveCal != null); o.writeInt(rec.locked)
    }

    private fun loadCal() {
        if (!calFile.exists()) return
        try {
            java.io.DataInputStream(calFile.inputStream().buffered()).use { i ->
                fun arr() = DoubleArray(WhaleCalibrator.L) { i.readDouble() }
                val c = List(4) { Calibration(arr(), arr(), arr()) }
                offset = i.readDouble(); veto = List(i.readInt().also { require(it in 0..100) }) { i.readDouble() }
                cals = c.take(3)
                liveCal = if (i.readBoolean()) c[3] else null; rec.locked = i.readInt()
            }
            bar.progress = 20
            status.text = "Saved calibration loaded. Calibrate again if the case or volume changed."
        } catch (e: Exception) { status.text = "Profile unreadable. Use Calibrate to replace it." }
    }

    private fun fingerprint() = printOf(listen("Looking around, hold still"))

    private val refFile get() = java.io.File(filesDir, "places_ref.bin")
    private var placeRef: List<Calibration>? = null

    /** Places are always compared against the calibration in use when the first one was saved. */
    private fun reference(): List<Calibration> {
        placeRef?.let { if (places.all.isNotEmpty()) return it }
        if (places.all.isNotEmpty() && refFile.exists()) java.io.DataInputStream(refFile.inputStream().buffered()).use { i ->
            fun arr() = DoubleArray(WhaleCalibrator.L) { i.readDouble() }
            return List(3) { Calibration(arr(), arr(), arr()) }.also { placeRef = it }
        }
        java.io.DataOutputStream(refFile.outputStream().buffered()).use { o ->
            cals.forEach { c -> listOf(c.refRe, c.refIm, c.sigma).forEach { a -> a.forEach { o.writeDouble(it) } } }
        }
        return cals.also { placeRef = it }
    }

    private fun printOf(run: List<Profile>): Print {
        val ref = reference()
        val sound = DoubleArray(3 * 40)
        for (b in 0..2) for (l in WhaleCalibrator.FIRST until WhaleCalibrator.L) {
            val r = kotlin.math.hypot(run[b].re[l] - ref[b].refRe[l], run[b].im[l] - ref[b].refIm[l]) / ref[b].sigma[l]
            val k = b * 40 + (l - WhaleCalibrator.FIRST) * 40 / 781
            sound[k] = maxOf(sound[k], kotlin.math.ln(1 + r))
        }
        val print = Print(motion.magnetic, sound, java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
        return print
    }

    private lateinit var adapter: Learner
    private lateinit var yesButton: Button
    private lateinit var noButton: Button
    private lateinit var learned: TextView
    private class Heard(val f: DoubleArray, val cm: Double, val wall: Boolean)
    private var last: Heard? = null

    private fun offer(h: Heard?) {
        last = h
        for (b in listOf(yesButton, noButton)) { b.isEnabled = h != null; b.alpha = if (h != null) 1f else 0.4f }
        learned.text = "${adapter.answers} answers saved. " + if (adapter.active) "Your model is in use."
            else "It takes over after at least 5 Yes and 5 No, and only if it beats the built-in detector."
    }

    private fun answer(real: Boolean) {
        val h = last ?: return
        offer(null)
        learned.text = "Learning…"
        teacher.execute { synchronized(adapter) { adapter.add(h.f, h.cm, real, h.wall) }; runOnUiThread { offer(last) } }
    }

    /** While mapping, the worker is busy, so answers are handled by their own thread. */
    private val teacher = Executors.newSingleThreadExecutor()

    private fun judge(run: List<Profile>): Result {
        check(WhaleCalibrator.drift(run, cals) <= DRIFT) { "the phone's own sound changed since calibration (surface, case, or something very close). No distance reported. Calibrate again" }
        val fixed = EchoNet.evaluate(run, cals, veto)
        val base = personal?.let { Personalizer.judge(run, cals, veto, it, fixed) } ?: fixed
        val cm = base.distanceCm
        if (cm == null) { runOnUiThread { offer(null) }; return base }
        val f = Personalizer.features(run, cals, kotlin.math.round(cm / WhaleCalibrator.CM).toInt())
        val r = synchronized(adapter) { adapter.adjust(base, f) }
        val heard = Heard(f, cm, base.state == "confirmed")
        runOnUiThread { offer(heard) }
        return r
    }

    private fun wallsFromHere() = map.walls.map { floatArrayOf(it.x - motion.x, it.y - motion.y, it.heading, it.metres) }.toMutableList()

    private fun savePlace() {
        if (cals.isEmpty()) { say("Calibrate first."); return }
        val name = EditText(this).apply { hint = "Place name"; setText("Place ${places.all.size + 1}") }
        android.app.AlertDialog.Builder(this).setTitle("Stand on the spot you want remembered").setView(name)
            .setPositiveButton("Save") { _, _ ->
                val title = name.text.toString()
                job {
                    val print = fingerprint()
                    runOnUiThread {
                        places.all.removeAll { it.name == title }
                        places.all.add(Place(title, mutableListOf(print), wallsFromHere())); places.save()
                    }
                    "Saved $title with ${map.walls.size} walls"
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun whereAmI() {
        if (cals.isEmpty()) { say("Calibrate first."); return }
        job {
            val print = fingerprint()
            val found = places.match(print) ?: return@job "Not sure. This may be a new place. Face another way and try again."
            runOnUiThread {
                android.app.AlertDialog.Builder(this).setTitle("Is this ${found.name}?")
                    .setPositiveButton("Yes") { _, _ ->
                        map.walls.clear()
                        found.walls.forEach { map.walls.add(Wall(motion.x + it[0], motion.y + it[1], it[2], it[3])) }
                        found.prints.add(print); while (found.prints.size > 12) found.prints.removeAt(0)   // learns this visit
                        places.save(); refresh(); status.text = "Map of ${found.name} loaded"
                    }.setNegativeButton("No", null).show()
            }
            "Looks like ${found.name}"
        }
    }

    private fun walk() {
        val cal = liveCal
        if (cal == null) { say("Calibrate first."); return }
        // walking changes the surface under the phone, so no drift check here
        job {
            val beep = android.media.ToneGenerator(AudioManager.STREAM_MUSIC, 30)
            val buzz = getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
            var spoke = 0L
            fun alarm(text: String) {
                say(text); beep.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 250); buzz.vibrate(android.os.VibrationEffect.createOneShot(300, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                if (on[3] && System.currentTimeMillis() - spoke > 3000) {
                    spoke = System.currentTimeMillis()
                    voice?.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "warn")
                }
            }
            try {
                alarm("Walking warning is experimental. Walk slowly and keep looking. It can miss obstacles.")
                Thread.sleep(3000)
                while (!cancelled) {
                    val x = rec.record(16000, 20000, 5, 4800)
                    val pings = ArrayList<Profile>()
                    WhaleCalibrator.profile(DoubleArray(x.size) { x[it].toDouble() }, 16000, 20000, 5, pings)
                    val t = Tracker.track(pings, cal)
                    val pace = motion.pace()
                    val near = t != null && t.cm <= Tracker.warnCm(maxOf(pace, t.closing, 0.0))
                    when {
                        near -> alarm("Nearby echo about %.0f centimetres".format(t.cm + offset))
                        pace > 0.5 -> alarm("Slow down. You are too fast for this sensor")
                        t != null -> say("Echo %.0f cm, closing %.1f m/s, pace %.1f m/s".format(t.cm + offset, t.closing, pace))
                        else -> say("No echo found. This does not mean the path is clear. Pace %.1f m/s".format(pace))
                    }
                }
            } finally { beep.release() }
            "Walking warning stopped."
        }
    }

    private fun collect(cm: Int) = job {
        say("Recording session s$session, hold still")
        val start = System.currentTimeMillis()
        rec.capture(cm, "s$session", "s$session")
        if (motion.movedSince(start)) "Saved, but the phone moved. Record one more." else "Saved in private app storage"
    }

    override fun onDestroy() { cancelled = true; worker.shutdown(); teacher.shutdown(); voice?.shutdown(); super.onDestroy() }
    override fun onResume() { super.onResume(); motion.start() }
    override fun onPause() { super.onPause(); cancelled = true; motion.stop() }
}

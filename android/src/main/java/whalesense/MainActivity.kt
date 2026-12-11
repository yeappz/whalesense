package whalesense

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.FileWriter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class MainActivity : Activity() {
    private val bg = 0xFF0B0F14.toInt()
    private val card = 0xFF151B23.toInt()
    private val txt = 0xFFE8ECF1.toInt()
    private val dim = 0xFF8A95A2.toInt()
    private val accent = 0xFF378ADD.toInt()
    private val red = 0xFFE24B4A.toInt()
    private val green = 0xFF1D9E75.toInt()

    private lateinit var gl: GLView
    private lateinit var compass: CompassView
    private lateinit var mini: MiniMapView
    private lateinit var badge: TextView
    private lateinit var status: TextView
    private lateinit var near: TextView
    private lateinit var dl: TextView
    private lateinit var df: TextView
    private lateinit var dr: TextView
    private lateinit var dh: TextView
    private lateinit var cmpTxt: TextView
    private lateinit var startBtn: Button
    private lateinit var recBtn: Button
    private lateinit var playBtn: Button
    private lateinit var seek: SeekBar
    private lateinit var sbPoint: SeekBar
    private lateinit var sbVis: SeekBar
    private lateinit var sbDs: SeekBar
    private lateinit var cbPath: CheckBox
    private lateinit var cbPhone: CheckBox
    @Volatile private var exportPts = FloatArray(0)
    @Volatile private var exportTrail = FloatArray(0)

    private lateinit var motion: Motion
    private lateinit var recorder: Recorder
    private lateinit var feedback: EchoFeedback
    private val map = VoxelMap()
    private val liveEcho = LiveEcho()
    private val sonar = Sonar { r -> onEchoes(r) }

    @Volatile private var liveOn = false
    @Volatile private var frames: List<Frame>? = null
    @Volatile private var openName = ""
    @Volatile private var targetIdx = 0
    @Volatile private var playing = false
    @Volatile private var minVotes = 7
    @Volatile private var ds = 1
    @Volatile private var showPath = true
    @Volatile private var showPhone = true
    private var rmap = VoxelMap()
    private var built = 0
    private val liveTrail = ArrayList<Float>()
    private var uiThread: Thread? = null
    @Volatile private var uiRun = false
    private var lastHx = 0f
    private var lastHy = 1f

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        motion = Motion(this)
        sonar.diagnostics = EchoDiagnostics(File(noBackupFilesDir, "echo-signals"))
        sonar.net = try { EchoNet(this) } catch (t: Throwable) { null }
        recorder = Recorder(File(filesDir, "recordings"))
        feedback = EchoFeedback(this, { sonar.feedbackQuiet = it }, { toast("Offline voice unavailable. Check system speech settings.") })
        val prefs = getPreferences(MODE_PRIVATE)
        feedback.voice = prefs.getBoolean("voice", true)
        feedback.vibration = prefs.getBoolean("vibration", true)
        buildUi()
        recorder.list().lastOrNull()?.let { openReplay(it); targetIdx = (frames?.size ?: 1) - 1 }
    }

    // ---------- UI building ----------
    private fun rounded(c: Int, r: Int = 12) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }

    private fun tv(s: String, size: Float = 14f, c: Int = txt) = TextView(this).apply { text = s; textSize = size; setTextColor(c) }

    private fun btn(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; setTextColor(txt); background = rounded(0xFF222B36.toInt(), 10)
        setOnClickListener { onClick() }
    }

    private fun lp(w: Int, h: Int, wt: Float = 0f, m: Int = 0) =
        LinearLayout.LayoutParams(w, h, wt).apply { setMargins(dp(m), dp(m), dp(m), dp(m)) }

    private fun row(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        v.forEach { addView(it, lp(0, -2, 1f, 3)) }
    }

    private fun cardBox(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = rounded(card); setPadding(dp(12), dp(10), dp(12), dp(10))
        v.forEach { addView(it) }
    }

    private fun section(s: String) = tv(s, 13f, dim).apply { setPadding(dp(4), dp(14), 0, dp(4)) }

    private fun slider(label: String, min: Int, max: Int, init: Int, ref: (SeekBar) -> Unit = {}, onChange: (Int) -> Unit): View {
        val value = tv("$init", 13f)
        val sb = SeekBar(this).apply {
            this.max = max - min; progress = init - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { value.text = "${p + min}"; onChange(p + min) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        ref(sb)
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(label, 13f, dim), lp(dp(130), -2))
            addView(sb, lp(0, -2, 1f))
            addView(value, lp(dp(32), -2))
        }
    }

    private fun check(label: String, init: Boolean, on: (Boolean) -> Unit) = CheckBox(this).apply {
        text = label; setTextColor(txt); isChecked = init; setOnCheckedChangeListener { _, c -> on(c) }
    }

    private fun buildUi() {
        gl = GLView(this)
        compass = CompassView(this)
        mini = MiniMapView(this)
        badge = tv("IDLE", 12f, Color.WHITE).apply { background = rounded(0xFF555F6B.toInt(), 8); setPadding(dp(10), dp(4), dp(10), dp(4)) }
        status = tv("", 12f, dim)
        near = tv("-", 22f)
        dl = tv("Uncalibrated", 13f, dim); df = tv("Bearing unverified", 13f, dim); dr = tv("Echo candidates", 13f, dim); dh = tv("Height  0.0 m", 13f, dim)
        cmpTxt = tv("0°  pitch 0°", 13f).apply { gravity = Gravity.CENTER }

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(tv("WhaleSense", 20f), lp(0, -2, 1f))
            addView(badge)
        }

        startBtn = btn("Start") { toggleLive() }
        recBtn = btn("Record") { toggleRecord() }
        val clearBtn = btn("Clear") { map.clear(); motion.reset(); synchronized(liveTrail) { liveTrail.clear() } }
        val listBtn = btn("Recordings") { showRecordings() }
        val liveBtn = btn("Live view") { closeReplay() }

        playBtn = btn("Play") { if (frames != null) playing = !playing; playBtn.text = if (playing) "Pause" else "Play" }
        seek = SeekBar(this).apply {
            max = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { if (u && frames != null) targetIdx = p }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        val views = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row(btn("Overview") { gl.setView(20f, 45f) }, btn("Top") { gl.setView(0f, 89f) }, btn("Front") { gl.setView(0f, 5f) }))
            addView(row(btn("Back") { gl.setView(180f, 5f) }, btn("Left") { gl.setView(90f, 5f) }, btn("Right") { gl.setView(-90f, 5f) }))
        }

        val depth = cardBox(tv("Echo estimate", 12f, dim), near, dl, df, dr, dh)
        val orient = cardBox(tv("Orientation", 12f, dim), compass.also { it.minimumHeight = dp(130) }, cmpTxt)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(24)); setBackgroundColor(bg)
            addView(header)
            addView(row(liveBtn, listBtn))
            addView(gl, lp(-1, dp(320), 0f, 3))
            addView(tv("1 m grid · relative height", 12f, dim))
            addView(status)
            addView(LinearLayout(this@MainActivity).apply {
                addView(orient, lp(0, -2, 1f, 3)); addView(depth, lp(0, -2, 1f, 3))
            })
            addView(section("Surroundings"))
            addView(mini, lp(-1, dp(200), 0f, 3))
            addView(row(startBtn, clearBtn))
            addView(section("Feedback"))
            addView(check("Voice", feedback.voice) {
                feedback.voice = it
                getPreferences(MODE_PRIVATE).edit().putBoolean("voice", it).apply()
                if (liveOn) feedback.start()
            })
            addView(check("Vibration", feedback.vibration) {
                feedback.vibration = it
                getPreferences(MODE_PRIVATE).edit().putBoolean("vibration", it).apply()
                if (liveOn) feedback.start()
            })
            addView(section("Playback"))
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(playBtn, lp(dp(90), -2)); addView(seek, lp(0, -2, 1f))
            })
            addView(section("View direction"))
            addView(views)
            addView(section("Display"))
            addView(slider("Point size", 2, 16, 9, ref = { sbPoint = it }) { gl.setPointSize(it.toFloat()) })
            addView(slider("Visibility threshold", 1, 20, 7, ref = { sbVis = it }) { minVotes = it })
            addView(slider("Downsample", 1, 10, 1, ref = { sbDs = it }) { ds = it })
            cbPath = check("Show path", true) { showPath = it }
            addView(cbPath)
            cbPhone = check("Show phone", true) { showPhone = it }
            addView(cbPhone)
            addView(section("Tools"))
            addView(row(btn("Reset defaults") { resetDefaults() }, btn("Screenshot") { saveScreenshot() }, btn("Export .ply") { exportPly() }))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(bg); addView(col, FrameLayout.LayoutParams(-1, -2)) })
    }

    // ---------- live control ----------
    private fun toggleLive() {
        if (liveOn) { stopLive(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        closeReplay()
        startLive()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED) { closeReplay(); startLive() }
    }

    private fun startLive() {
        if (liveOn) return
        val error = recorder.begin()
        if (error != null) { toast(error); return }
        map.clear(); motion.reset(); synchronized(liveTrail) { liveTrail.clear() }
        cbPath.isChecked = true
        liveEcho.clear()
        liveOn = true; startBtn.text = "Stop"
        motion.start(); sonar.start()
        feedback.start()
    }

    private fun stopLive() {
        feedback.stop()
        if (recorder.recording) {
            try { recorder.end() } catch (_: Exception) { toast("Recording backup failed") }
            recBtn.text = "Record"
        }
        liveOn = false; startBtn.text = "Start"
        sonar.stop(); motion.stop()
        liveEcho.clear()
        badge.text = "IDLE"; badge.background = rounded(0xFF555F6B.toInt(), 8)
        near.text = "-"
        mini.setEchoes(FloatArray(0))
    }

    private fun toggleRecord() {
        if (recorder.recording) {
            recorder.end(); recBtn.text = "Record"
            Toast.makeText(this, "Recording saved", Toast.LENGTH_SHORT).show(); return
        }
        if (!liveOn) { Toast.makeText(this, "Tap Start first", Toast.LENGTH_SHORT).show(); return }
        val err = recorder.begin()
        if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show() else recBtn.text = "Stop rec"
    }

    private fun onEchoes(r: FloatArray) {
        if (!liveOn) return
        liveEcho.update(r, android.os.SystemClock.elapsedRealtime())
        feedback.offer(r, android.os.SystemClock.elapsedRealtime())
        val p = motion.pose()
        map.add(p, r)
    }

    // ---------- reset, screenshot, export ----------
    /** Rewrites the 4th float of every trail point to -1 - age, age 0 = oldest, 1 = newest (the shader colours by it). */
    private fun gradient(a: FloatArray): FloatArray {
        val n = a.size / 4
        for (i in 0 until n) a[i * 4 + 3] = -1f - (if (n > 1) i / (n - 1f) else 1f)
        return a
    }

    private fun resetDefaults() {
        gl.resetCamera()
        sbPoint.progress = 9 - 2
        sbVis.progress = 7 - 1
        sbDs.progress = 1 - 1
        cbPath.isChecked = true
        cbPhone.isChecked = true
    }

    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }

    private fun stamp() = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(java.util.Date())

    /** App-private external folder: needs no storage permission. */
    private fun exportDir(name: String): File {
        val d = getExternalFilesDir(name) ?: File(filesDir, name)
        d.mkdirs()
        return d
    }

    private fun saveScreenshot() {
        gl.screenshot { bmp ->
            try {
                val f = File(exportDir("Pictures"), "whalesense_" + stamp() + ".png")
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                toast("Saved " + f.name + " in Android/data/" + packageName + "/files/Pictures")
            } catch (e: Exception) {
                toast("Screenshot failed")
            }
        }
    }

    private fun exportPly() {
        val p = exportPts
        val t = exportTrail
        if (p.isEmpty() && t.isEmpty()) { toast("Nothing to export yet. Tap Start first."); return }
        Thread {
            try {
                val f = File(exportDir("Exports"), "whalesense_" + stamp() + ".ply")
                val np = p.size / 4
                val nt = t.size / 4
                BufferedWriter(FileWriter(f)).use { w ->
                    w.write("ply\nformat ascii 1.0\ncomment WhaleSense sonar map, metres, x east, y north, z up\n")
                    w.write("element vertex " + (np + nt) + "\nproperty float x\nproperty float y\nproperty float z\n")
                    w.write("property uchar red\nproperty uchar green\nproperty uchar blue\nend_header\n")
                    for (i in 0 until np) {
                        val v = p[i * 4 + 3]
                        val r = ((0.2f + 0.8f * v) * 255f).toInt()
                        val g = ((0.5f - 0.15f * v) * 255f).toInt()
                        val b = ((1.0f - 0.8f * v) * 255f).toInt()
                        w.write(String.format(Locale.US, "%.3f %.3f %.3f %d %d %d\n", p[i * 4], -p[i * 4 + 2], p[i * 4 + 1], r, g, b))
                    }
                    for (i in 0 until nt) {
                        val a = (-t[i * 4 + 3] - 1f).coerceIn(0f, 1f)
                        val r = ((0.35f + 0.65f * a) * 255f).toInt()
                        val g = ((0.35f + 0.60f * a) * 255f).toInt()
                        val b = ((0.9f - 0.6f * a) * 255f).toInt()
                        w.write(String.format(Locale.US, "%.3f %.3f %.3f %d %d %d\n", t[i * 4], -t[i * 4 + 2], t[i * 4 + 1], r, g, b))
                    }
                }
                toast("Saved " + f.name + " (" + np + " points, " + nt + " path points) in Android/data/" + packageName + "/files/Exports")
            } catch (e: Exception) {
                toast("Export failed")
            }
        }.start()
    }

    // ---------- recordings ----------
    private fun fileLabel(f: File) = f.name.removeSuffix(".wsr") + "  ·  " + "%.0f KB".format(f.length() / 1024f)

    private fun showRecordings() {
        val files = recorder.list()
        if (files.isEmpty()) { Toast.makeText(this, "No recordings", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this)
            .setTitle("Recordings")
            .setItems(files.map { fileLabel(it) }.toTypedArray()) { _, i -> recordingActions(files[i]) }
            .setNeutralButton("Delete all") { _, _ ->
                AlertDialog.Builder(this).setTitle("Delete all recordings?").setMessage("This can't be undone.")
                    .setPositiveButton("Delete all") { _, _ -> closeReplay(); recorder.wipeAll(); Toast.makeText(this, "All recordings deleted", Toast.LENGTH_SHORT).show() }
                    .setNegativeButton("Cancel", null).show()
            }
            .setNegativeButton("Close", null).show()
    }

    private fun recordingActions(f: File) {
        AlertDialog.Builder(this).setTitle(f.name.removeSuffix(".wsr"))
            .setPositiveButton("Open") { _, _ -> openReplay(f) }
            .setNegativeButton("Delete") { _, _ ->
                AlertDialog.Builder(this).setTitle("Delete ${f.name.removeSuffix(".wsr")}?").setMessage("This can't be undone.")
                    .setPositiveButton("Delete") { _, _ ->
                        if (openName == f.name) closeReplay()
                        recorder.wipe(f); Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null).show()
            }
            .setNeutralButton("Cancel", null).show()
    }

    private fun openReplay(f: File) {
        val fr = recorder.load(f)
        if (fr == null) { Toast.makeText(this, "Can't open this recording", Toast.LENGTH_LONG).show(); return }
        if (liveOn) stopLive()
        rmap = VoxelMap(); built = 0
        playing = false; playBtn.text = "Play"
        targetIdx = 0; seek.max = fr.size - 1; seek.progress = 0
        openName = f.name; frames = fr
    }

    private fun closeReplay() {
        frames = null; openName = ""; playing = false; playBtn.text = "Play"
        runOnUiThread { seek.progress = 0 }
    }

    // ---------- render loop ----------
    private fun heading(p: Pose): Float {
        val hn = hypot(p.fx, p.fy)
        if (hn > 0.2f) { lastHx = p.fx / hn; lastHy = p.fy / hn }
        var h = Math.toDegrees(atan2(lastHx.toDouble(), lastHy.toDouble())).toFloat()
        if (h < 0) h += 360f
        return h
    }

    private fun tick() {
        val fr = frames
        val pose: Pose
        var pts: FloatArray
        val trail: FloatArray
        if (fr != null) {
            if (playing) {
                targetIdx = min(fr.size - 1, targetIdx + 5)
                if (targetIdx >= fr.size - 1) { playing = false; runOnUiThread { playBtn.text = "Play" } }
                val t = targetIdx; runOnUiThread { seek.progress = t }
            }
            val want = targetIdx.coerceIn(0, fr.size - 1)
            if (want < built - 1) { rmap.clear(); built = 0 }
            while (built <= want) { rmap.add(fr[built].pose, fr[built].ranges); built++ }
            pose = fr[want].pose
            pts = rmap.points(minVotes)
            val stride = max(1, (want + 1) / 1500)
            val tl = ArrayList<Float>()
            var k = 0
            while (k <= want) { val q = fr[k].pose; tl.add(q.x); tl.add(q.z); tl.add(-q.y); tl.add(-1f); k += stride }
            trail = gradient(tl.toFloatArray())
        } else if (liveOn) {
            pose = motion.pose()
            recorder.add(pose, liveEcho.ranges(android.os.SystemClock.elapsedRealtime()))
            pts = map.points(minVotes)
            trail = synchronized(liveTrail) {
                liveTrail.add(pose.x); liveTrail.add(pose.z); liveTrail.add(-pose.y); liveTrail.add(-1f)
                if (liveTrail.size > 16000) {
                    val reduced = ArrayList<Float>()
                    var i = 0
                    while (i < liveTrail.size - 4) { for (j in 0..3) reduced.add(liveTrail[i+j]); i += 8 }
                    for (j in liveTrail.size-4 until liveTrail.size) reduced.add(liveTrail[j])
                    liveTrail.clear(); liveTrail.addAll(reduced)
                }
                gradient(liveTrail.toFloatArray())
            }
        } else return

        exportPts = pts
        exportTrail = trail

        if (ds > 1) {
            val n = pts.size / 4
            val keep = (n + ds - 1) / ds
            val o = FloatArray(keep * 4)
            var j = 0
            var i = 0
            while (i < n) { System.arraycopy(pts, i * 4, o, j * 4, 4); j++; i += ds }
            pts = o
        }

        val glTrail = when {
            showPath -> trail
            showPhone && trail.size >= 4 -> trail.copyOfRange(trail.size - 4, trail.size)
            else -> FloatArray(0)
        }
        gl.setData(pts, glTrail, pose.x, pose.z, -pose.y)
        gl.setHeading(pose.fx, pose.fz, -pose.fy)

        val h = heading(pose)
        val pitch = Math.toDegrees(asin(pose.fz.coerceIn(-1f, 1f).toDouble())).toFloat()
        mini.set(pts, trail, pose.x, -pose.y, h)
        compass.set(h)

        val state = if (pose.stairs) "STAIRS" else if (pose.still) "STILL" else "WALKING"
        val badgeTxt: String
        val badgeCol: Int
        if (recorder.recording) { badgeTxt = "REC %d:%02d".format(recorder.elapsedSec / 60, recorder.elapsedSec % 60); badgeCol = red }
        else if (fr != null) { badgeTxt = "REPLAY"; badgeCol = accent }
        else { badgeTxt = "LIVE"; badgeCol = green }
        val echoes = if (fr != null) fr[targetIdx.coerceIn(0, fr.size - 1)].ranges
            else liveEcho.ranges(android.os.SystemClock.elapsedRealtime())
        val nearest = echoes.filter { it.isFinite() && it in 0.25f..3.1f }.minOrNull()
        mini.setEchoes(echoes)
        val statusTxt = "$state   steps ${pose.steps}   ${pts.size / 4} cells" +
            (if (fr != null) "   $openName" else "") + (if (sonar.usingNet) "   echo-net" else "")
        runOnUiThread {
            badge.text = badgeTxt; badge.background = rounded(badgeCol, 8)
            status.text = statusTxt
            near.text = if (nearest != null) "~ %.1f m".format(nearest) else "-"
            dl.text = "Uncalibrated"; df.text = "Bearing unverified"; dr.text = "${echoes.size} echo candidates"
            dh.text = "Height  %.1f m".format(pose.z)
            cmpTxt.text = "%d°  pitch %d°".format(h.toInt(), pitch.toInt())
        }
    }

    /** Nearest mapped cell on the left, front and right of the walking direction; -1 if none. */
    private fun sectors(pts: FloatArray, p: Pose): FloatArray {
        val out = floatArrayOf(-1f, -1f, -1f)
        var i = 0
        while (i < pts.size) {
            if (abs(pts[i + 1] - p.z) < 1.5f) {
                val de = pts[i] - p.x
                val dn = -pts[i + 2] - p.y
                val fwd = de * lastHx + dn * lastHy
                val right = de * lastHy - dn * lastHx
                val d = hypot(de, dn)
                val a = Math.toDegrees(atan2(right.toDouble(), fwd.toDouble()))
                val s = when { abs(a) < 35 -> 1; a in 55.0..125.0 -> 2; a in -125.0..-55.0 -> 0; else -> -1 }
                if (s >= 0 && (out[s] < 0 || d < out[s])) out[s] = d
            }
            i += 4
        }
        return out
    }

    override fun onResume() {
        super.onResume(); gl.onResume()
        uiRun = true
        uiThread = Thread {
            while (uiRun) {
                try { tick(); Thread.sleep(200) } catch (_: InterruptedException) { return@Thread } catch (_: Exception) {}
            }
        }.also { it.start() }
    }

    override fun onPause() {
        uiRun = false; uiThread?.interrupt(); uiThread = null
        if (liveOn) stopLive()
        gl.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        feedback.close()
        super.onDestroy()
    }
}

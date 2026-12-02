package whalesense

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.min

class Frame(val t: Float, val pose: Pose, val ranges: FloatArray)

/**
 * Recordings hold only motion and echo distances. No audio, no names, no location, no device info.
 * Files live in app-private storage and are overwritten with zeros before deletion.
 */
class Recorder(private val dir: File) {
    private val magic = 0x57535231
    private val maxFiles = 50
    private val maxTotalBytes = 50L * 1024 * 1024
    private val maxFileBytes = 20L * 1024 * 1024
    private val maxFrames = 30000

    private var out: DataOutputStream? = null
    private var raw: FileOutputStream? = null
    private var flushedAt = 0f
    private val archive = File(dir.parentFile, "saved-walks")
    private var file: File? = null
    private var t0 = 0L
    @Volatile var recording = false
        private set
    @Volatile var elapsedSec = 0
        private set

    init {
        dir.mkdirs(); archive.mkdirs()
        archive.listFiles()?.filter { it.name.matches(Regex("rec_\\d{3}\\.wsr")) }?.forEach { saved ->
            val target = File(dir, saved.name)
            if (!target.exists() || target.length() < saved.length()) saved.copyTo(target, overwrite = true)
        }
    }

    fun list(): List<File> =
        (dir.listFiles { f -> f.isFile && f.name.matches(Regex("rec_\\d{3}\\.wsr")) } ?: emptyArray())
            .sortedBy { it.name }

    @Synchronized
    fun begin(): String? {
        if (recording) return null
        val files = list()
        if (files.size >= maxFiles || files.sumOf { it.length() } > maxTotalBytes) return "Storage limit reached. Delete a recording first."
        val next = (files.mapNotNull { it.name.substring(4, 7).toIntOrNull() }.maxOrNull() ?: 0) + 1
        if (next > 999) return "Delete some recordings first."
        val f = File(dir, "rec_%03d.wsr".format(next))
        val stream = FileOutputStream(f)
        val o = DataOutputStream(BufferedOutputStream(stream))
        o.writeInt(magic); o.writeInt(1)
        out = o; raw = stream; file = f; t0 = System.nanoTime(); elapsedSec = 0; flushedAt = 0f; recording = true
        return null
    }

    @Synchronized
    fun add(p: Pose, ranges: FloatArray) {
        val o = out ?: return
        val t = (System.nanoTime() - t0) / 1e9f
        elapsedSec = t.toInt()
        if (t > 900f || (file?.length() ?: 0L) > maxFileBytes) { end(); return }
        o.writeFloat(t)
        o.writeFloat(p.x); o.writeFloat(p.y); o.writeFloat(p.z)
        o.writeFloat(p.fx); o.writeFloat(p.fy); o.writeFloat(p.fz)
        o.writeByte((if (p.still) 1 else 0) or (if (p.stairs) 2 else 0) or (if (p.baro) 4 else 0))
        o.writeShort(p.steps.coerceIn(0, 32767))
        val n = min(ranges.size, 8)
        o.writeByte(n)
        for (i in 0 until n) o.writeFloat(ranges[i])
        if (t - flushedAt >= 1f) { o.flush(); flushedAt = t }
    }

    @Synchronized
    fun end() {
        val saved = file
        try {
            out?.flush(); raw?.fd?.sync(); out?.close()
            if (saved != null && saved.length() > 8) {
                val temp = File(archive, saved.name + ".tmp")
                saved.copyTo(temp, overwrite = true)
                FileOutputStream(temp, true).use { it.fd.sync() }
                check(temp.renameTo(File(archive, saved.name))) { "Could not preserve recording" }
            }
        } finally { out = null; raw = null; file = null; recording = false }
    }

    fun load(f: File): List<Frame>? {
        if (!f.isFile || f.length() > maxFileBytes || f.length() < 8) return null
        val res = ArrayList<Frame>()
        try {
            DataInputStream(BufferedInputStream(FileInputStream(f))).use { s ->
                if (s.readInt() != magic || s.readInt() != 1) return null
                while (res.size < maxFrames) {
                    val t = s.readFloat()
                    val x = s.readFloat(); val y = s.readFloat(); val z = s.readFloat()
                    val fx = s.readFloat(); val fy = s.readFloat(); val fz = s.readFloat()
                    val fl = s.readUnsignedByte()
                    val steps = s.readUnsignedShort()
                    val n = s.readUnsignedByte()
                    if (n > 8) return null
                    val r = FloatArray(n) { s.readFloat() }
                    val all = floatArrayOf(t, x, y, z, fx, fy, fz) + r
                    if (all.any { it.isNaN() || it.isInfinite() }) return null
                    res.add(Frame(t, Pose(x, y, z, fx, fy, fz, fl and 1 != 0, fl and 2 != 0, steps, fl and 4 != 0), r))
                }
            }
        } catch (_: EOFException) {
        } catch (_: Exception) { return null }
        return if (res.isEmpty()) null else res
    }

    fun wipe(f: File) {
        File(archive, f.name).delete()
        try {
            RandomAccessFile(f, "rw").use { r ->
                val z = ByteArray(4096)
                var left = r.length()
                while (left > 0) { val n = min(left, 4096L).toInt(); r.write(z, 0, n); left -= n }
                r.fd.sync()
            }
        } catch (_: Exception) {}
        f.delete()
    }

    fun wipeAll() { end(); list().forEach { wipe(it) } }
}

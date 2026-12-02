package whalesense

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class GLView(ctx: Context) : GLSurfaceView(ctx) {
    private val r = Rend()
    private var lx = 0f
    private var ly = 0f
    private var lastTap = 0L
    private var panX = 0f
    private var panY = 0f
    private val sg = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            r.dist = (r.dist / d.scaleFactor).coerceIn(1.5f, 25f); return true
        }
    })

    init {
        setEGLContextClientVersion(2)
        setRenderer(r)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    /** pts and trail: 4 floats per point (x, y, z, intensity). Target is in GL axes. */
    fun setData(pts: FloatArray, trail: FloatArray, tx: Float, ty: Float, tz: Float) {
        r.pts = pts; r.trail = trail; r.tx = tx; r.ty = ty; r.tz = tz; r.dirty = true
    }

    fun setView(yaw: Float, pitch: Float) { r.yaw = yaw; r.pitch = pitch }
    fun setPointSize(px: Float) { r.ps = px }
    fun setHeading(x: Float, y: Float, z: Float) { r.hx = x; r.hy = y; r.hz = z }
    fun resetCamera() { r.yaw = 20f; r.pitch = 45f; r.dist = 6f; r.panX = 0f; r.panY = 0f }

    /** Calls back on the GL thread with the next rendered frame. */
    fun screenshot(cb: (Bitmap) -> Unit) { r.shotReq = cb }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        sg.onTouchEvent(e)
        if (e.pointerCount == 2) {
            val x = (e.getX(0) + e.getX(1)) / 2f
            val y = (e.getY(0) + e.getY(1)) / 2f
            if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                r.panX += (x - panX) * r.dist / width.coerceAtLeast(1)
                r.panY -= (y - panY) * r.dist / height.coerceAtLeast(1)
            }
            panX = x; panY = y
        }
        if (e.pointerCount == 1) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                        if (e.eventTime - lastTap < 300) resetCamera()
                        lastTap = e.eventTime
                    }
                    lx = e.x; ly = e.y
                }
                MotionEvent.ACTION_MOVE -> {
                    r.yaw += (e.x - lx) * 0.4f
                    r.pitch = (r.pitch + (e.y - ly) * 0.4f).coerceIn(-10f, 89f)
                    lx = e.x; ly = e.y
                }
            }
        }
        return true
    }

    private class Rend : Renderer {
        @Volatile var pts = FloatArray(0)
        @Volatile var trail = FloatArray(0)
        @Volatile var tx = 0f
        @Volatile var ty = 0f
        @Volatile var tz = 0f
        @Volatile var dirty = false
        @Volatile var yaw = 20f
        @Volatile var pitch = 45f
        @Volatile var dist = 6f
        @Volatile var ps = 9f
        @Volatile var panX = 0f
        @Volatile var panY = 0f
        @Volatile var hx = 0f
        @Volatile var hy = 0f
        @Volatile var hz = -1f
        private val gridBuf = fb(FloatArray(21 * 16).also { a ->
            var n = 0
            for (i in -10..10) for (p in arrayOf(
                floatArrayOf(i.toFloat(), 0f, -10f, -3f), floatArrayOf(i.toFloat(), 0f, 10f, -3f),
                floatArrayOf(-10f, 0f, i.toFloat(), -3f), floatArrayOf(10f, 0f, i.toFloat(), -3f)))
                for (v in p) a[n++] = v
        })
        private val marker = FloatArray(24)
        private val markerBuf = fb(marker)
        private var prog = 0
        private var ptsBuf: FloatBuffer? = null
        private var trailBuf: FloatBuffer? = null
        private var nPts = 0
        private var nTrail = 0
        private val proj = FloatArray(16)
        private val view = FloatArray(16)
        private val mvp = FloatArray(16)
        @Volatile var shotReq: ((Bitmap) -> Unit)? = null
        private var vw = 1
        private var vh = 1

        private val vs = """
            uniform mat4 uM; uniform float uPS; attribute vec3 aPos; attribute float aI; varying float vI; varying float vD;
            void main(){ gl_Position = uM * vec4(aPos, 1.0); vD = max(0.1, gl_Position.w);
              gl_PointSize = clamp(uPS * 6.0 / vD, 2.0, 24.0); vI = aI; }"""
        private val fs = """
            precision mediump float; varying float vI; varying float vD; uniform float uRound;
            void main(){
              if(uRound > 0.5 && distance(gl_PointCoord, vec2(0.5)) > 0.5) discard;
              if(vI < -2.5) { gl_FragColor=vec4(0.13,0.19,0.25,1.0); return; }
              if (vI < 0.0) {
                float t = clamp(-vI - 1.0, 0.0, 1.0);
                gl_FragColor = vec4(mix(vec3(0.35,0.35,0.9), vec3(1.0,0.95,0.3), t), 1.0);
                return;
              }
              vec3 col = mix(vec3(0.2,0.5,1.0), vec3(1.0,0.35,0.2), clamp(vI,0.0,1.0));
              gl_FragColor = vec4(mix(col,vec3(0.02,0.03,0.06),clamp(vD/25.0,0.0,0.65)), 1.0);
            }"""

        override fun onSurfaceCreated(gl: GL10?, c: EGLConfig?) {
            GLES20.glClearColor(0.02f, 0.03f, 0.06f, 1f)
            prog = link(compile(GLES20.GL_VERTEX_SHADER, vs), compile(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            dirty = true
        }

        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
            GLES20.glViewport(0, 0, w, h)
            vw = w; vh = h
            Matrix.perspectiveM(proj, 0, 60f, w.toFloat() / h, 0.1f, 100f)
        }

        override fun onDrawFrame(gl: GL10?) {
            if (dirty) {
                dirty = false
                ptsBuf = fb(pts); nPts = pts.size / 4
                trailBuf = fb(trail); nTrail = trail.size / 4
            }
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            Matrix.setIdentityM(view, 0)
            Matrix.translateM(view, 0, panX, panY, -dist)
            Matrix.rotateM(view, 0, pitch, 1f, 0f, 0f)
            Matrix.rotateM(view, 0, yaw, 0f, 1f, 0f)
            Matrix.translateM(view, 0, -tx, -ty, -tz)
            Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)
            GLES20.glUseProgram(prog)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "uM"), 1, false, mvp, 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uPS"), ps)
            draw(gridBuf, 84, GLES20.GL_LINES)
            draw(ptsBuf, nPts, GLES20.GL_POINTS)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glLineWidth(4f)
            draw(trailBuf, nTrail, GLES20.GL_LINE_STRIP)
            GLES20.glLineWidth(1f)
            draw(trailBuf, nTrail, GLES20.GL_POINTS)
            val tipX=tx+hx*0.45f; val tipY=ty+hy*0.45f; val tipZ=tz+hz*0.45f
            val values=floatArrayOf(tx,ty,tz,-2f,tipX,tipY,tipZ,-2f,
                tipX,tipY,tipZ,-2f,tx+hx*0.25f-hz*0.12f,ty+hy*0.25f,tz+hz*0.25f+hx*0.12f,-2f,
                tipX,tipY,tipZ,-2f,tx+hx*0.25f+hz*0.12f,ty+hy*0.25f,tz+hz*0.25f-hx*0.12f,-2f)
            markerBuf.position(0); markerBuf.put(values); markerBuf.position(0)
            draw(markerBuf,6,GLES20.GL_LINES)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            val req = shotReq
            if (req != null) { shotReq = null; req(capture()) }
        }

        private fun capture(): Bitmap {
            val w = vw
            val h = vh
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            val px = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val i = ((h - 1 - y) * w + x) * 4
                    val r = buf.get(i).toInt() and 0xFF
                    val g = buf.get(i + 1).toInt() and 0xFF
                    val b = buf.get(i + 2).toInt() and 0xFF
                    px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }

        private fun draw(b: FloatBuffer?, n: Int, mode: Int) {
            if (b == null || n == 0) return
            GLES20.glUniform1f(GLES20.glGetUniformLocation(prog,"uRound"),if(mode == GLES20.GL_POINTS) 1f else 0f)
            val aPos = GLES20.glGetAttribLocation(prog, "aPos")
            val aI = GLES20.glGetAttribLocation(prog, "aI")
            b.position(0)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 16, b)
            GLES20.glEnableVertexAttribArray(aPos)
            b.position(3)
            GLES20.glVertexAttribPointer(aI, 1, GLES20.GL_FLOAT, false, 16, b)
            GLES20.glEnableVertexAttribArray(aI)
            GLES20.glDrawArrays(mode, 0, n)
        }

        private fun fb(a: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                .apply { put(a); position(0) }

        private fun compile(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
            val ok = IntArray(1); GLES20.glGetShaderiv(s,GLES20.GL_COMPILE_STATUS,ok,0)
            check(ok[0] != 0) { GLES20.glGetShaderInfoLog(s) }
            return s
        }

        private fun link(v: Int, f: Int): Int {
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, v); GLES20.glAttachShader(p, f); GLES20.glLinkProgram(p)
            val ok = IntArray(1); GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0)
            check(ok[0] != 0) { GLES20.glGetProgramInfoLog(p) }
            return p
        }
    }
}

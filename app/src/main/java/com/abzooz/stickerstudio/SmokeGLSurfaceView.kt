package com.abzooz.stickerstudio

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class SmokeGLSurfaceView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {
    private val renderer = SmokeRenderer()

    var isPausedCustom: Boolean = false
        set(value) {
            field = value
            // عند الإيقاف يتوقف كرت الشاشة عن الرسم تماماً (0% GPU)
            renderMode = if (value) RENDERMODE_WHEN_DIRTY else RENDERMODE_CONTINUOUSLY
        }

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // [تخفيض 75% من جهد GPU]: رسم الشيدر بنصف دقة الشاشة وتنعيمها تلقائياً
        if (w > 0 && h > 0) {
            holder.setFixedSize(w / 2, h / 2)
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE && !isPausedCustom) onResume() else onPause()
    }

    override fun onDetachedFromWindow() {
        onPause()
        super.onDetachedFromWindow()
    }

    fun updateTouch(x: Float, y: Float, touching: Boolean) {
        if (isPausedCustom) return
        if (touching) { renderer.targetTouchX = x; renderer.targetTouchY = height - y }
        renderer.isTouching = touching
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isPausedCustom) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> updateTouch(event.x, event.y, true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> updateTouch(0f, 0f, false)
        }
        return true
    }

    private class SmokeRenderer : Renderer {
        private var program = 0
        private var positionHandle = 0; private var resolutionHandle = 0
        private var timeHandle = 0; private var sphereTimeHandle = 0
        private var mouseHandle = 0; private var strengthHandle = 0
        private var screenWidth = 1f; private var screenHeight = 1f
        private var lastFrameTime = System.nanoTime()
        private var accumulatedTime = 0f; private var sphereTime = 0f
        @Volatile var targetTouchX = 0f; @Volatile var targetTouchY = 0f; @Volatile var isTouching = false
        private var currentTouchX = 0f; private var currentTouchY = 0f
        private var currentStrength = 0f; private var currentSpeed = 0.45f

        // محدد سرعة الإطارات (30 إطاراً في الثانية لتوفير نصف الطاقة)
        private var lastRenderTimeMs = 0L
        private val frameIntervalMs = 33L // ~30 FPS

        private val vertices = floatArrayOf(-1f,-1f, 1f,-1f, -1f,1f, -1f,1f, 1f,-1f, 1f,1f)
        private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().put(vertices).apply { position(0) }
        private val vs = "attribute vec4 vPosition; void main(){ gl_Position = vPosition; }"
        private val fs = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform vec2 iResolution; uniform float iTime; uniform float iSphereTime; uniform vec2 iMouse; uniform float iStrength;
            float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123); }
            float noise(vec2 p){
                vec2 i = floor(p), f = fract(p); f = f * f * (3.0 - 2.0 * f);
                return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
            }
            float fbm(vec2 p){
                float v = 0.0, a = 0.5; mat2 rot = mat2(0.87758, 0.47942, -0.47942, 0.87758);
                for(int i = 0; i < 4; ++i){ v += a * noise(p); p = rot * p * 2.0 + vec2(100.0); a *= 0.5; }
                return v;
            }
            vec3 evalSmoke(vec2 su){
                vec2 p = su * 2.6;
                vec2 q = vec2(fbm(p + 0.08 * iTime), fbm(p + vec2(5.2, 1.3)));
                vec2 r = vec2(fbm(p + 2.2 * q + vec2(1.7, 9.2) + 0.15 * iTime), fbm(p + 2.2 * q + vec2(8.3, 2.8) - 0.12 * iTime));
                float f = fbm(p + 2.0 * r);
                vec3 col = mix(vec3(0.08, 0.065, 0.015), vec3(0.251, 0.208, 0.047), smoothstep(0.15, 0.55, f));
                col = mix(col, vec3(0.259, 0.243, 0.173), smoothstep(0.22, 0.78, f));
                return mix(col, vec3(0.55, 0.54, 0.48), smoothstep(0.45, 0.95, length(q) * f * 1.8));
            }
            vec3 applyGlassSphere(vec3 col, vec2 uv, float aspect, vec2 nc, float radius, float tintMix, float alpha){
                vec2 d = uv - vec2(nc.x * aspect, nc.y);
                float dist = length(d);
                col *= (1.0 - smoothstep(radius * 1.45, radius * 0.90, length(d - vec2(0.010, -0.014))) * 0.26);
                if (dist < radius + 0.004) {
                    vec2 p2 = d / radius; float z = sqrt(max(0.0, 1.0 - min(dot(p2, p2), 1.0)));
                    vec3 N = normalize(vec3(p2.x, p2.y, z)); vec3 V = vec3(0.0, 0.0, 1.0);
                    vec3 L1 = normalize(vec3(-0.48, 0.58, 0.65)); vec3 H1 = normalize(L1 + V);
                    vec3 L2 = normalize(vec3(0.55, -0.50, 0.52)); vec3 H2 = normalize(L2 + V);
                    vec3 behind = (tintMix < 0.90) ? evalSmoke(uv - N.xy * radius * 0.45) : vec3(0.0);
                    vec3 solidGrey = mix(vec3(0.18, 0.19, 0.21), vec3(0.58, 0.60, 0.64), max(dot(N, L1), 0.0) * 0.85 + 0.15);
                    vec3 glass = mix(behind, solidGrey, tintMix);
                    glass = mix(glass, vec3(0.88, 0.90, 0.94), pow(max(0.0, 1.0 - z), 2.4) * 0.68);
                    glass += vec3(1.0) * (pow(max(dot(N, H1), 0.0), 90.0) * 1.25 + pow(max(dot(N, H1), 0.0), 14.0) * 0.28);
                    glass += vec3(0.90, 0.92, 0.96) * (pow(max(dot(N, H2), 0.0), 36.0) * 0.40);
                    col = mix(col, glass, (1.0 - smoothstep(radius - 0.0035, radius + 0.0025, dist)) * alpha);
                }
                return col;
            }
            void main(){
                vec2 uv = gl_FragCoord.xy / iResolution.xy; float aspect = iResolution.x / iResolution.y; uv.x *= aspect;
                vec2 m = iMouse / iResolution.xy; m.x *= aspect; vec2 diff = uv - m;
                vec2 su = uv - diff * exp(-length(diff) * 3.5) * iStrength * 0.40;
                vec3 color = evalSmoke(su); float t = iSphereTime;
                color = applyGlassSphere(color, su, aspect, vec2(0.5+0.26*sin(t*0.17+0.4)+0.12*cos(t*0.27+2.1), 0.5+0.27*cos(t*0.15+0.9)+0.11*sin(t*0.25+1.4)), 0.056, 0.20, 0.88);
                color = applyGlassSphere(color, su, aspect, vec2(0.5+0.25*cos(t*0.14+2.3)+0.13*sin(t*0.23+0.5), 0.5+0.28*sin(t*0.19+3.1)+0.10*cos(t*0.29+4.2)), 0.082, 0.95, 1.00);
                color = applyGlassSphere(color, su, aspect, vec2(0.5+0.27*sin(t*0.21+4.1)+0.11*cos(t*0.13+1.7), 0.5+0.25*cos(t*0.16+5.0)+0.13*sin(t*0.31+0.3)), 0.066, 0.30, 0.90);
                color = applyGlassSphere(color, su, aspect, vec2(0.5+0.24*cos(t*0.12+5.4)+0.14*sin(t*0.22+3.6), 0.5+0.26*sin(t*0.14+4.4)+0.12*cos(t*0.26+2.9)), 0.092, 0.96, 1.00);
                color = applyGlassSphere(color, su, aspect, vec2(0.5+0.28*sin(t*0.16+3.9)+0.10*cos(t*0.28+4.8), 0.5+0.27*cos(t*0.20+3.7)+0.11*sin(t*0.15+5.5)), 0.050, 0.22, 0.88);
                gl_FragColor = vec4(color, 1.0);
            }
        """.trimIndent()

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            program = GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, loadShader(GLES20.GL_VERTEX_SHADER, vs))
                GLES20.glAttachShader(it, loadShader(GLES20.GL_FRAGMENT_SHADER, fs))
                GLES20.glLinkProgram(it)
            }
            positionHandle = GLES20.glGetAttribLocation(program, "vPosition")
            resolutionHandle = GLES20.glGetUniformLocation(program, "iResolution")
            timeHandle = GLES20.glGetUniformLocation(program, "iTime")
            sphereTimeHandle = GLES20.glGetUniformLocation(program, "iSphereTime")
            mouseHandle = GLES20.glGetUniformLocation(program, "iMouse")
            strengthHandle = GLES20.glGetUniformLocation(program, "iStrength")
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            GLES20.glViewport(0, 0, width, height)
            screenWidth = width.toFloat(); screenHeight = height.toFloat(); lastFrameTime = System.nanoTime()
        }

        override fun onDrawFrame(gl: GL10?) {
            val nowMs = System.currentTimeMillis()
            val elapsed = nowMs - lastRenderTimeMs
            if (elapsed < frameIntervalMs) {
                try { Thread.sleep(frameIntervalMs - elapsed) } catch (_: Exception) {}
            }
            lastRenderTimeMs = System.currentTimeMillis()

            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT); GLES20.glUseProgram(program)
            val now = System.nanoTime(); val dt = ((now - lastFrameTime) / 1e9f).coerceAtMost(0.1f); lastFrameTime = now
            currentSpeed += ((if (isTouching) 0.85f else 0.45f) - currentSpeed) * 0.06f
            accumulatedTime += dt * currentSpeed; sphereTime += dt
            currentStrength += ((if (isTouching) 1f else 0f) - currentStrength) * 0.06f
            currentTouchX += (targetTouchX - currentTouchX) * 0.10f
            currentTouchY += (targetTouchY - currentTouchY) * 0.10f
            GLES20.glUniform2f(resolutionHandle, screenWidth, screenHeight)
            GLES20.glUniform1f(timeHandle, accumulatedTime); GLES20.glUniform1f(sphereTimeHandle, sphereTime)
            GLES20.glUniform2f(mouseHandle, currentTouchX, currentTouchY); GLES20.glUniform1f(strengthHandle, currentStrength)
            GLES20.glEnableVertexAttribArray(positionHandle)
            GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
            GLES20.glDisableVertexAttribArray(positionHandle)
        }

        private fun loadShader(t: Int, code: String) = GLES20.glCreateShader(t).also {
            GLES20.glShaderSource(it, code); GLES20.glCompileShader(it)
        }
    }
}

@Composable
fun SmokeBackground(
    isPaused: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    var smokeView by remember { mutableStateOf<SmokeGLSurfaceView?>(null) }
    LaunchedEffect(isPaused) {
        smokeView?.isPausedCustom = isPaused
    }
    Box(
        modifier = modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val active = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.pressed }
                    if (active != null) smokeView?.updateTouch(active.position.x, active.position.y, true)
                    else smokeView?.updateTouch(0f, 0f, false)
                }
            }
        }
    ) {
        AndroidView(
            factory = { ctx -> SmokeGLSurfaceView(ctx).also { smokeView = it } },
            update = { it.isPausedCustom = isPaused },
            modifier = Modifier.fillMaxSize()
        )
        content()
    }
}

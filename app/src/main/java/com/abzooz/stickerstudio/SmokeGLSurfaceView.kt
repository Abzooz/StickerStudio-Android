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

    private val renderer: SmokeRenderer

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        renderer = SmokeRenderer()
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) onResume() else onPause()
    }

    override fun onDetachedFromWindow() {
        onPause()
        super.onDetachedFromWindow()
    }

    fun updateTouch(x: Float, y: Float, touching: Boolean) {
        if (touching) {
            renderer.targetTouchX = x
            renderer.targetTouchY = height - y
        }
        renderer.isTouching = touching
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> updateTouch(event.x, event.y, true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> updateTouch(0f, 0f, false)
        }
        return true
    }

    private class SmokeRenderer : Renderer {
        private var program = 0
        private var positionHandle = 0
        private var resolutionHandle = 0
        private var timeHandle = 0
        private var sphereTimeHandle = 0
        private var mouseHandle = 0
        private var strengthHandle = 0

        private var screenWidth = 1f
        private var screenHeight = 1f
        private var lastFrameTime = System.nanoTime()
        private var accumulatedTime = 0f
        private var sphereTime = 0f

        @Volatile var targetTouchX = 0f
        @Volatile var targetTouchY = 0f
        @Volatile var isTouching = false

        private var currentTouchX = 0f
        private var currentTouchY = 0f
        private var currentStrength = 0f
        private var currentSpeed = 0.45f

        private val vertices = floatArrayOf(
            -1f, -1f,  1f, -1f, -1f,  1f,
            -1f,  1f,  1f, -1f,  1f,  1f
        )

        private val vertexBuffer: FloatBuffer = ByteBuffer
            .allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(vertices)
            .apply { position(0) }

        private val vertexShaderCode = """
            attribute vec4 vPosition;
            void main() { gl_Position = vPosition; }
        """.trimIndent()

        private val fragmentShaderCode = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform vec2 iResolution;
            uniform float iTime;
            uniform float iSphereTime;
            uniform vec2 iMouse;
            uniform float iStrength;

            float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123); }

            float noise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                f = f * f * (3.0 - 2.0 * f);
                return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x),
                           mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
            }

            float fbm(vec2 p) {
                float v = 0.0; float a = 0.5;
                mat2 rot = mat2(0.87758, 0.47942, -0.47942, 0.87758);
                for (int i = 0; i < 5; ++i) {
                    v += a * noise(p);
                    p = rot * p * 2.0 + vec2(100.0);
                    a *= 0.5;
                }
                return v;
            }

            vec3 evalSmoke(vec2 su) {
                vec2 p = su * 2.6;
                vec2 q = vec2(fbm(p + 0.08 * iTime), fbm(p + vec2(5.2, 1.3)));
                vec2 r = vec2(fbm(p + 2.2 * q + vec2(1.7, 9.2) + 0.15 * iTime),
                              fbm(p + 2.2 * q + vec2(8.3, 2.8) - 0.12 * iTime));
                float f = fbm(p + 2.0 * r);
                vec3 darkBg    = vec3(0.08, 0.065, 0.015);
                vec3 baseColor = vec3(0.251, 0.208, 0.047);
                vec3 midSmoke  = vec3(0.259, 0.243, 0.173);
                vec3 lightMist = vec3(0.55, 0.54, 0.48);
                float density = smoothstep(0.22, 0.78, f);
                vec3 col = mix(darkBg, baseColor, smoothstep(0.15, 0.55, f));
                col = mix(col, midSmoke, density);
                float mist = smoothstep(0.45, 0.95, length(q) * f * 1.8);
                return mix(col, lightMist, mist);
            }

            vec3 applyGlassSphere(vec3 col, vec2 uv, float aspect, vec2 normCenter, float radius, float tintMix, float sphereAlpha) {
                vec2 center = vec2(normCenter.x * aspect, normCenter.y);
                vec2 d = uv - center;
                float dist = length(d);
                float shadow = smoothstep(radius * 1.45, radius * 0.90, length(d - vec2(0.010, -0.014)));
                col *= (1.0 - shadow * 0.26);
                if (dist < radius + 0.004) {
                    vec2 p2 = d / radius;
                    float r2 = dot(p2, p2);
                    float z = sqrt(max(0.0, 1.0 - min(r2, 1.0)));
                    vec3 N = normalize(vec3(p2.x, p2.y, z));
                    vec3 V = vec3(0.0, 0.0, 1.0);
                    vec3 L1 = normalize(vec3(-0.48, 0.58, 0.65));
                    vec3 H1 = normalize(L1 + V);
                    vec3 L2 = normalize(vec3(0.55, -0.50, 0.52));
                    vec3 H2 = normalize(L2 + V);
                    vec2 refrUV = uv - N.xy * radius * 0.45;
                    vec3 behind = (tintMix < 0.90) ? evalSmoke(refrUV) : vec3(0.0);
                    float diff = max(dot(N, L1), 0.0);
                    vec3 solidGrey = mix(vec3(0.18, 0.19, 0.21), vec3(0.58, 0.60, 0.64), diff * 0.85 + 0.15);
                    vec3 glass = mix(behind, solidGrey, tintMix);
                    float fresnel = pow(max(0.0, 1.0 - z), 2.4);
                    glass = mix(glass, vec3(0.88, 0.90, 0.94), fresnel * 0.68);
                    float specSharp = pow(max(dot(N, H1), 0.0), 90.0);
                    float specSoft  = pow(max(dot(N, H1), 0.0), 14.0);
                    float specRim   = pow(max(dot(N, H2), 0.0), 36.0);
                    glass += vec3(1.0) * (specSharp * 1.25 + specSoft * 0.28);
                    glass += vec3(0.90, 0.92, 0.96) * (specRim * 0.40);
                    float edge = 1.0 - smoothstep(radius - 0.0035, radius + 0.0025, dist);
                    col = mix(col, glass, edge * sphereAlpha);
                }
                return col;
            }

            void main() {
                vec2 uv = gl_FragCoord.xy / iResolution.xy;
                float aspect = iResolution.x / iResolution.y;
                uv.x *= aspect;
                vec2 mouseUV = iMouse / iResolution.xy;
                mouseUV.x *= aspect;
                vec2 diff = uv - mouseUV;
                float dist = length(diff);
                float influence = exp(-dist * 3.5) * iStrength;
                vec2 smokeUV = uv - diff * influence * 0.40;

                vec3 color = evalSmoke(smokeUV);
                float t = iSphereTime;
                vec2 c0 = vec2(0.5 + 0.26 * sin(t * 0.17 + 0.4) + 0.12 * cos(t * 0.27 + 2.1),
                               0.5 + 0.27 * cos(t * 0.15 + 0.9) + 0.11 * sin(t * 0.25 + 1.4));
                vec2 c1 = vec2(0.5 + 0.25 * cos(t * 0.14 + 2.3) + 0.13 * sin(t * 0.23 + 0.5),
                               0.5 + 0.28 * sin(t * 0.19 + 3.1) + 0.10 * cos(t * 0.29 + 4.2));
                vec2 c2 = vec2(0.5 + 0.27 * sin(t * 0.21 + 4.1) + 0.11 * cos(t * 0.13 + 1.7),
                               0.5 + 0.25 * cos(t * 0.16 + 5.0) + 0.13 * sin(t * 0.31 + 0.3));
                vec2 c3 = vec2(0.5 + 0.24 * cos(t * 0.12 + 5.4) + 0.14 * sin(t * 0.22 + 3.6),
                               0.5 + 0.26 * sin(t * 0.14 + 4.4) + 0.12 * cos(t * 0.26 + 2.9));
                vec2 c4 = vec2(0.5 + 0.28 * sin(t * 0.16 + 3.9) + 0.10 * cos(t * 0.28 + 4.8),
                               0.5 + 0.27 * cos(t * 0.20 + 3.7) + 0.11 * sin(t * 0.15 + 5.5));

                color = applyGlassSphere(color, smokeUV, aspect, c0, 0.056, 0.20, 0.88);
                color = applyGlassSphere(color, smokeUV, aspect, c1, 0.082, 0.95, 1.00);
                color = applyGlassSphere(color, smokeUV, aspect, c2, 0.066, 0.30, 0.90);
                color = applyGlassSphere(color, smokeUV, aspect, c3, 0.092, 0.96, 1.00);
                color = applyGlassSphere(color, smokeUV, aspect, c4, 0.050, 0.22, 0.88);

                gl_FragColor = vec4(color, 1.0);
            }
        """.trimIndent()

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            val vShader = loadShader(GLES20.GL_VERTEX_SHADER, vertexShaderCode)
            val fShader = loadShader(GLES20.GL_FRAGMENT_SHADER, fragmentShaderCode)
            program = GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, vShader)
                GLES20.glAttachShader(it, fShader)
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
            screenWidth = width.toFloat()
            screenHeight = height.toFloat()
            lastFrameTime = System.nanoTime()
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)

            val now = System.nanoTime()
            val dt = ((now - lastFrameTime) / 1_000_000_000f).coerceAtMost(0.1f)
            lastFrameTime = now

            val targetSpeed = if (isTouching) 0.85f else 0.45f
            currentSpeed += (targetSpeed - currentSpeed) * 0.06f
            accumulatedTime += dt * currentSpeed
            sphereTime += dt

            val targetStrength = if (isTouching) 1.0f else 0.0f
            currentStrength += (targetStrength - currentStrength) * 0.06f
            currentTouchX += (targetTouchX - currentTouchX) * 0.10f
            currentTouchY += (targetTouchY - currentTouchY) * 0.10f

            GLES20.glUniform2f(resolutionHandle, screenWidth, screenHeight)
            GLES20.glUniform1f(timeHandle, accumulatedTime)
            GLES20.glUniform1f(sphereTimeHandle, sphereTime)
            GLES20.glUniform2f(mouseHandle, currentTouchX, currentTouchY)
            GLES20.glUniform1f(strengthHandle, currentStrength)

            GLES20.glEnableVertexAttribArray(positionHandle)
            GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
            GLES20.glDisableVertexAttribArray(positionHandle)
        }

        private fun loadShader(type: Int, shaderCode: String): Int {
            return GLES20.glCreateShader(type).also { shader ->
                GLES20.glShaderSource(shader, shaderCode)
                GLES20.glCompileShader(shader)
            }
        }
    }
}

@Composable
fun SmokeBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    var smokeView by remember { mutableStateOf<SmokeGLSurfaceView?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val active = event.changes.firstOrNull { it.pressed }
                        if (active != null) {
                            smokeView?.updateTouch(active.position.x, active.position.y, true)
                        } else {
                            smokeView?.updateTouch(0f, 0f, false)
                        }
                    }
                }
            }
    ) {
        AndroidView(
            factory = { ctx -> SmokeGLSurfaceView(ctx).also { smokeView = it } },
            modifier = Modifier.fillMaxSize()
        )
        content()
    }
}

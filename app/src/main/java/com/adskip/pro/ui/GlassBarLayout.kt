package com.adskip.pro.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout

/**
 * 液态玻璃底栏，按 rdev/liquid-glass-react 的算法重写。
 *
 * 和那个项目同一套思路：
 * 1. 截一层背景，缩小后做方框模糊，饱和度提上去
 * 2. 用圆角矩形的 SDF 算「离边缘多近」，越靠边越往里折，做出玻璃厚度
 * 3. R / G / B 三个通道沿法线方向错开采样，做出边缘色散
 * 4. 中心保持清晰，只有边缘折射，最后叠渐变亮边和内高光
 *
 * Android 13+ 用 AGSL（RuntimeShader）真算；低版本退化成磨砂半透明，不会闪退。
 */
class GlassBarLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(context, attrs, defStyle) {

    private val radius = dp(26f)
    private val rect = RectF()
    private val path = Path()

    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }
    private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var root: View? = null
    private var snapshot: Bitmap? = null
    private var shader: RuntimeShader? = null
    private var bitmapShader: BitmapShader? = null

    private var downX = 0f
    private var downY = 0f
    private var sheen = 0f

    private val captureTask = Runnable { capture() }

    // 实时渲染：跟着屏幕刷新跑，最多每 55ms 重拍一次背景
    private var lastCaptureAt = 0L
    private var loopRunning = false
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!loopRunning) return
            val now = frameTimeNanos / 1_000_000
            if (now - lastCaptureAt >= 55) {
                lastCaptureAt = now
                capture()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        setWillNotDraw(false)
        clipToOutline = true
        elevation = dp(10f)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
    }

    private fun agslReady() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** 传入整页的根布局，玻璃才有东西可以透。 */
    fun bindRoot(view: View) {
        root = view
        refresh()
    }

    /** 内容变了（切页、滚动、弹窗关掉）之后叫一下，重新拍快照。 */
    fun refresh(delay: Long = 80) {
        if (!agslReady()) return
        removeCallbacks(captureTask)
        postDelayed(captureTask, delay)
    }

    private fun capture() {
        val r = root ?: return
        if (width == 0 || height == 0 || r.width == 0 || r.height == 0) return
        runCatching {
            val scale = 0.22f
            val w = (r.width * scale).toInt().coerceAtLeast(1)
            val h = (r.height * scale).toInt().coerceAtLeast(1)
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(raw)
            canvas.scale(scale, scale)
            drawWithoutSelf(r, canvas)

            val blurred = boxBlur(raw, 2)
            raw.recycle()

            val old = snapshot
            snapshot = blurred
            if (old != null && old !== blurred) old.recycle()

            bitmapShader = BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                .apply { setLocalMatrix(backdropMatrix(r)) }
            buildShader()
            invalidate()
        }
    }

    /** 只画根布局里除自己以外的子控件，避免玻璃把自己也拍进去。 */
    private fun drawWithoutSelf(rootView: View, canvas: Canvas) {
        if (rootView !is ViewGroup) {
            rootView.draw(canvas)
            return
        }
        for (i in 0 until rootView.childCount) {
            val child = rootView.getChildAt(i)
                if (child === this || child.visibility != View.VISIBLE) continue
            canvas.save()
            canvas.translate((child.left - rootView.scrollX).toFloat(), (child.top - rootView.scrollY).toFloat())
            child.draw(canvas)
            canvas.restore()
        }
    }

    /** 快照是整页的，把它的坐标系移到本控件左上角。 */
    private fun backdropMatrix(rootView: View): Matrix = Matrix().apply {
        val scale = 1f / 0.22f
        postScale(scale, scale)
        postTranslate(-offsetX(rootView), -offsetY(rootView))
    }

    private fun buildShader() {
        if (!agslReady()) return
        val content = bitmapShader ?: return
        val s = runCatching {
            RuntimeShader(AGSL).apply {
                setInputShader("content", content)
                setFloatUniform("size", width.toFloat(), height.toFloat())
                setFloatUniform("radius", radius)
                setFloatUniform("touch", 0f, 0f)
                setFloatUniform("touchAmt", 0f)
            }
        }.getOrNull() ?: return
        shader = s
        glassPaint.shader = s
    }

    private fun offsetX(rootView: View): Float = offsetIn(rootView, true)

    private fun offsetY(rootView: View): Float = offsetIn(rootView, false)

    private fun offsetIn(rootView: View, horizontal: Boolean): Float {
        var x = 0f
        var y = 0f
        var v: View = this
        while (v !== rootView) {
            x += v.left - v.scrollX
            y += v.top - v.scrollY
            val parent = v.parent as? View ?: break
            v = parent
        }
        return if (horizontal) x else y
    }

    /** 缩小图上做两遍方框模糊，够糊又不卡。 */
    private fun boxBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= 1 || h <= 1) return src
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)

        fun pass(input: IntArray, output: IntArray, horizontal: Boolean) {
            val len = if (horizontal) w else h
            val lines = if (horizontal) h else w
            for (line in 0 until lines) {
                var sumR = 0
                var sumG = 0
                var sumB = 0
                var count = 0
                for (i in -radius..radius) {
                    val idx = i.coerceIn(0, len - 1)
                    val p = if (horizontal) input[line * w + idx] else input[idx * w + line]
                    sumR += (p shr 16) and 0xFF
                    sumG += (p shr 8) and 0xFF
                    sumB += p and 0xFF
                    count++
                }
                for (i in 0 until len) {
                    val o = if (horizontal) line * w + i else i * w + line
                    output[o] = (0xFF shl 24) or
                        ((sumR / count) shl 16) or ((sumG / count) shl 8) or (sumB / count)
                    val addIdx = (i + radius + 1).coerceAtMost(len - 1)
                    val subIdx = (i - radius).coerceAtLeast(0)
                    val addP = if (horizontal) input[line * w + addIdx] else input[addIdx * w + line]
                    val subP = if (horizontal) input[line * w + subIdx] else input[subIdx * w + line]
                    sumR += ((addP shr 16) and 0xFF) - ((subP shr 16) and 0xFF)
                    sumG += ((addP shr 8) and 0xFF) - ((subP shr 8) and 0xFF)
                    sumB += (addP and 0xFF) - (subP and 0xFF)
                }
            }
        }

        pass(pixels, tmp, true)
        pass(tmp, pixels, false)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        path.reset()
        path.addRoundRect(rect, radius, radius, Path.Direction.CW)

        // 边框：135° 渐变，左上亮、右下暗，对应原项目那两条 border 层
        edgePaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(
                Color.argb(0xE6, 0xFF, 0xFF, 0xFF),
                Color.argb(0x2E, 0xFF, 0xFF, 0xFF),
                Color.argb(0x8C, 0xFF, 0xFF, 0xFF)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        buildShader()
        refresh(0)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                animateSheen(1f)
            }
            MotionEvent.ACTION_MOVE -> {
                downX = ev.x
                downY = ev.y
                pushTouchUniform()
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animateSheen(0f)
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun pushTouchUniform() {
        shader?.let {
            runCatching {
                it.setFloatUniform("touch", downX, downY)
                it.setFloatUniform("touchAmt", sheen)
            }
        }
    }

    private fun animateSheen(target: Float) {
        android.animation.ValueAnimator.ofFloat(sheen, target).apply {
            duration = if (target > sheen) 90 else 420
            addUpdateListener {
                sheen = it.animatedValue as Float
                pushTouchUniform()
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (agslReady() && shader != null) {
            canvas.drawPath(path, glassPaint)
        } else {
            // 低版本：半透明磨砂，不做折射
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, height.toFloat(),
                    intArrayOf(
                        Color.argb(0x54, 0xFF, 0xFF, 0xFF),
                        Color.argb(0x2E, 0xFF, 0xFF, 0xFF),
                        Color.argb(0x3A, 0xFF, 0xFF, 0xFF)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawPath(path, p)
        }

        // 顶部内高光
        innerPaint.shader = LinearGradient(
            0f, 0f, 0f, dp(16f),
            Color.argb(0x4C, 0xFF, 0xFF, 0xFF), Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(
            RectF(dp(1.5f), dp(1.5f), width - dp(1.5f), dp(16f)), radius, radius, innerPaint
        )
        innerPaint.shader = null

        canvas.drawPath(path, edgePaint)

        if (sheen > 0.01f) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    downX, downY, dp(100f) * (0.6f + sheen * 0.4f),
                    intArrayOf(
                        Color.argb((0x2E * sheen).toInt(), 0xFF, 0xFF, 0xFF),
                        Color.TRANSPARENT
                    ),
                    null, Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(rect, radius, radius, p)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (root == null) root = parent as? View
        post { refresh(120) }
        startLoop()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == View.VISIBLE) startLoop() else stopLoop()
    }

    private val isTest = Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    private fun startLoop() {
        // 测试环境里没有真实屏幕，逐帧循环会一直排队，直接不跑
        if (loopRunning || !agslReady() || isTest || isInEditMode) return
        loopRunning = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        loopRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    companion object {
        /**
         * 对应 liquid-glass-react 里 ShaderDisplacementGenerator 的那段：
         * roundedRectSDF → smoothStep → 向中心收缩，再按法线方向把 R / B 错开。
         */
        private const val AGSL = """
            uniform shader content;
            uniform float2 size;
            uniform float radius;
            uniform float2 touch;
            uniform float touchAmt;

            float sdRoundRect(float2 p, float2 halfSize, float r) {
                float2 q = abs(p) - halfSize + r;
                return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0, 0.0))) - r;
            }

            half4 main(float2 coord) {
                float2 halfSize = size * 0.5;
                float2 p = coord - halfSize;

                float d = sdRoundRect(p, halfSize, radius);
                float near = 1.0 - smoothstep(0.0, 30.0, -d);
                near = near * near * (3.0 - 2.0 * near);

                float2 dir = p / max(length(p), 0.001);

                // 越靠边越往里折，玻璃的厚度感
                float2 uv = halfSize + p * (1.0 - 0.13 * near);

                // 手指按下的地方轻微流动
                float2 t = (coord - touch) / max(size.x, 1.0);
                float glow = exp(-dot(t, t) * 9.0) * touchAmt;
                uv += dir * glow * 5.0;

                // 色散：R 往外、B 往里
                float ab = 1.6 + near * 2.4;
                half4 cr = content.eval(uv + dir * ab);
                half4 cg = content.eval(uv);
                half4 cb = content.eval(uv - dir * ab);
                float3 col = float3(float(cr.r), float(cg.g), float(cb.b));

                // 饱和度拉满，对齐 CSS 的 saturate(140%)
                float lum = dot(col, float3(0.299, 0.587, 0.114));
                col = mix(float3(lum, lum, lum), col, 1.42);

                // 玻璃自带的白，靠边更亮
                col = mix(col, float3(1.0, 1.0, 1.0), 0.10 + 0.10 * near);

                // 内亮边
                float rim = 1.0 - smoothstep(0.0, 2.2, abs(d));
                float top = clamp(0.5 - p.y / max(size.y, 1.0), 0.0, 1.0);
                col = col + float3(1.0, 1.0, 1.0) * rim * (0.28 + 0.30 * top);

                return half4(col.r, col.g, col.b, 1.0);
            }
        """
    }
}

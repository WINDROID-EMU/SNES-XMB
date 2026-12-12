package com.supernesdroid.xmb

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * PS3 XMB (XrossMediaBar) toolkit. Colors, fonts, icons, sounds and layout metrics are taken from
 * the es-theme-xmb-fcamod EmulationStation theme (_inc/colors/dark.xml, _inc/fonts, _inc/icons,
 * _inc/sounds) and from the theme's background wallpaper (bg_1.png), so the app matches the real
 * XMB look: free floating white line-art icons with soft shadows, FOT-NewRodin type, silk waves in
 * an indigo blue field, the clock in the top right corner and the PSP line under the selected row.
 */
object Xmb {
    // Sampled from the reference wallpaper (bg_1.png): deep indigo at the top, bright blue at the bottom.
    const val BG_TOP = 0xFF23319C.toInt()
    const val BG_MID = 0xFF2E49CB.toInt()
    const val BG_BOT = 0xFF3554E0.toInt()

    const val ACCENT = 0xFF9DB7FF.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val TEXT_CC = 0xCCFFFFFF.toInt()
    const val TEXT_88 = 0x88FFFFFF.toInt()
    const val TEXT_77 = 0x77FFFFFF.toInt()
    const val TEXT_DIM = TEXT_88

    const val PS1_TRIANGLE = 0xFF00B89C.toInt()
    const val PS1_CIRCLE = 0xFFF04747.toInt()
    const val PS1_CROSS = 0xFF4A90E2.toInt()
    const val PS1_SQUARE = 0xFFE26AA5.toInt()
    const val PS1_YELLOW = 0xFFFACC15.toInt()

    // XMB menu icons shipped from the theme, used by the horizontal and vertical axes.
    const val ICON_GAMES = "xmb/menu/games.png"
    const val ICON_SYSTEM = "xmb/menu/system.png"
    const val ICON_ACHIEVEMENTS = "xmb/menu/achievements.png"
    const val ICON_ACHIEVEMENTS_INGAME = "xmb/menu/achievements_ingame.png"
    const val ICON_SAVESTATE_INGAME = "xmb/menu/savestate_ingame.png"
    const val ICON_CONTROLLER_INGAME = "xmb/menu/controller_ingame.png"
    const val ICON_DISC_INGAME = "xmb/menu/disc_ingame.png"
    const val ICON_GRAPHICS_INGAME = "xmb/menu/graphics_ingame.png"
    const val ICON_FASTFORWARD_INGAME = "xmb/menu/fastforward_ingame.png"
    const val ICON_CHEATS_INGAME = "xmb/menu/cheats_ingame.png"
    const val ICON_EXIT_INGAME = "xmb/menu/exit_ingame.png"
    const val ICON_RESET_INGAME = "xmb/menu/reset_ingame.png"
    const val ICON_UI = "xmb/menu/ui.png"
    const val ICON_ADVANCED = "xmb/menu/advanced.png"
    const val ICON_SOUND = "xmb/menu/sound.png"
    const val ICON_CONTROLLERS = "xmb/menu/controllers.png"
    const val ICON_SCRAPER = "xmb/menu/scraper.png"
    const val ICON_UPDATES = "xmb/menu/updates.png"
    const val ICON_UPDATE_CHECK = "xmb/menu/update_check.png"
    const val ICON_ABOUT = "xmb/menu/about.png"
    const val ICON_GITHUB = "xmb/menu/github.png"
    const val ICON_YOUTUBE = "xmb/menu/youtube.png"
    const val ICON_LIVEPIX = "xmb/menu/livepix.png"
    const val ICON_CONSOLE = "xmb/menu/console.png"
    const val ICON_NETWORK = "xmb/menu/network.png"
    const val ICON_QUIT = "xmb/menu/quit.png"
    const val ICON_RESTART = "xmb/menu/restart.png"
    const val ICON_GAME = "xmb/placeholders/game.png"
    const val ICON_FOLDER = "xmb/placeholders/folder.png"
    const val LINE = "xmb/line.png"
    const val BUTTON_A = "xmb/buttons/a.png"
    const val BUTTON_B = "xmb/buttons/b.png"
    const val BUTTON_START = "xmb/buttons/start.png"

    private var regularTypeface: Typeface? = null
    private var boldTypeface: Typeface? = null

    private val clockFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault())

    fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    /** FOT-NewRodin Pro DB, the XMB regular font (theme: fontRegular). */
    fun regular(context: Context): Typeface {
        val cached = regularTypeface
        if (cached != null)
            return cached
        val font = try {
            Typeface.createFromAsset(context.applicationContext.assets, "xmb/fonts/NewRodinDB.otf")
        } catch (e: Exception) {
            Typeface.create("sans-serif", Typeface.NORMAL)
        }
        regularTypeface = font
        return font
    }

    /** FOT-NewRodin Pro B, the XMB bold font used by names and the active entries (fontBold). */
    fun bold(context: Context): Typeface {
        val cached = boldTypeface
        if (cached != null)
            return cached
        val font = try {
            Typeface.createFromAsset(context.applicationContext.assets, "xmb/fonts/NewRodinB.otf")
        } catch (e: Exception) {
            Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        boldTypeface = font
        return font
    }

    /** XMB text glow: a dark soft shadow (theme: textGlowColor 0a103010, size 3, offset 2 3). */
    fun shadow(view: TextView) {
        val context = view.context
        view.setShadowLayer(dp(context, 3f).toFloat(), dp(context, 0.5f).toFloat(), dp(context, 1.5f).toFloat(), 0xB308122E.toInt())
    }

    /** PS3 clock (top right corner). */
    fun clockTime(): String = LocalTime.now().format(clockFormatter)

    /** PS3 date under the clock. */
    fun clockDate(): String = LocalDate.now().format(dateFormatter)

    /** Square icon background used by the app's value badges. */
    fun squareBackground(context: Context, active: Boolean, fillAlpha: Int = 0x1A): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = max(2f, dp(context, 1f).toFloat())
            setColor(if (active) 0x40FFFFFF.toInt() else (fillAlpha shl 24) or 0xFFFFFF)
            setStroke(max(1, dp(context, 1f)), if (active) Color.WHITE else 0x66FFFFFF.toInt())
        }
    }

    /** Small square badge with glyph/value text (setting values, search, discs...). */
    fun squareIcon(
        context: Context,
        glyph: String,
        sizeDp: Int,
        active: Boolean,
        glyphColor: Int = Color.WHITE,
        textSizeSp: Float = if (sizeDp >= 56) 22f else 15f
    ): TextView {
        val size = dp(context, sizeDp.toFloat())
        return TextView(context).apply {
            text = glyph
            textSize = textSizeSp
            gravity = Gravity.CENTER
            typeface = regular(context)
            letterSpacing = 0f
            setTextColor(glyphColor)
            background = squareBackground(context, active)
            if (active) {
                scaleX = 1.12f
                scaleY = 1.12f
                elevation = dp(context, 10f).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
    }

    /** Deterministic black-label PS1 cover colors, picked from the title like the reference artwork. */
    fun coverColorsFor(title: String): Pair<Int, Int> {
        val palette = arrayOf(
            0xFFD97706.toInt() to 0xFFFACC15.toInt(),
            0xFF1E293B.toInt() to 0xFF38BDF8.toInt(),
            0xFF4C1D95.toInt() to 0xFFF43F5E.toInt(),
            0xFF991B1B.toInt() to 0xFFF8FAFC.toInt(),
            0xFF065F46.toInt() to 0xFF34D399.toInt(),
            0xFF7F1D1D.toInt() to 0xFFFCA5A5.toInt(),
            0xFF1D4ED8.toInt() to 0xFFEF4444.toInt(),
            0xFF312E81.toInt() to 0xFFA78BFA.toInt()
        )
        var hash = 0
        for (ch in title) hash = (hash * 31 + ch.code) and 0x7FFFFFFF
        return palette[hash % palette.size]
    }

    /** True when the display is wide enough to behave like the desktop layout. */
    fun isWide(context: Context): Boolean =
        context.resources.configuration.screenWidthDp >= 720

    /** Screen width used by the XMB axes (the category icons sit near the left edge at 8% of it). */
    fun axisWidth(context: Context): Int = context.resources.displayMetrics.widthPixels

    /** Horizontal focal point shared by the category bar and item list. */
    fun axisFocalX(context: Context): Int = max(dp(context, 46f), (axisWidth(context) * 0.08f).toInt())

    /** Left edge shared by both axes so the vertical column lines up under the active category. */
    fun axisStart(context: Context): Int {
        val iconSize = dp(context, 78f)
        return max(dp(context, 10f), axisFocalX(context) - iconSize / 2)
    }

    /** XMB footer legend entry: PlayStation button icon (when given) plus its label. */
    fun legendItem(context: Context, asset: String?, key: String?, label: String): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(context, 18f), 0)
        }
        val bitmap = asset?.let { XmbGlyphs.bitmap(context, it) }
        if (bitmap != null) {
            row.addView(ImageView(context).apply {
                setImageBitmap(bitmap)
                layoutParams = LinearLayout.LayoutParams(dp(context, 16f), dp(context, 16f)).apply {
                    rightMargin = dp(context, 5f)
                }
            })
        }
        val text = (key ?: "") + (if (key.isNullOrEmpty()) "" else "  ") + label
        row.addView(TextView(context).apply {
            this.text = text
            textSize = 11f
            typeface = regular(context)
            letterSpacing = 0.01f
            setTextColor(TEXT_CC)
            shadow(this)
        })
        return row
    }
}

/** Bitmap cache for the XMB asset icons/line (the theme ships 358x358 RGBA PNGs). */
object XmbGlyphs {
    private val cache = LruCache<String, Bitmap>(16 * 1024)

    fun bitmap(context: Context, assetPath: String): Bitmap? {
        cache.get(assetPath)?.let { return it }
        return try {
            context.applicationContext.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream)?.also { cache.put(assetPath, it) }
            }
        } catch (e: Exception) {
            null
        }
    }
}

/** XMB UI sounds, played from the theme's wav set (scroll, select, back, launch, systembrowse, favorite). */
object XmbSound {
    private var pool: SoundPool? = null
    private val ids = HashMap<String, Int>()

    private fun ensure(context: Context): SoundPool? {
        pool?.let { return it }
        val app = context.applicationContext
        val created = try {
            SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .build()
        } catch (e: Exception) {
            return null
        }
        for (name in arrayOf("scroll", "select", "back", "launch", "systembrowse", "favorite", "quicksysselect", "trophy")) {
            try {
                ids[name] = app.assets.openFd("xmb/sounds/$name.wav").use { descriptor ->
                    created.load(descriptor, 1)
                }
            } catch (e: Exception) {
                // A missing sample just stays silent.
            }
        }
        pool = created
        return created
    }

    fun play(context: Context, name: String) {
        if (context.getSharedPreferences("xmb_prefs", Context.MODE_PRIVATE).getBoolean("audio_muted", false))
            return
        val soundPool = ensure(context) ?: return
        val id = ids[name] ?: return
        try {
            soundPool.play(id, 1f, 1f, 1, 0, 1f)
        } catch (e: Exception) {
            // Never let a cue break navigation.
        }
    }

    fun preload(context: Context) {
        ensure(context)
    }

    fun scroll(context: Context) = play(context, "scroll")
    fun select(context: Context) = play(context, "select")
    fun back(context: Context) = play(context, "back")
    fun launch(context: Context) = play(context, "launch")
    fun systemBrowse(context: Context) = play(context, "systembrowse")
    fun favorite(context: Context) = play(context, "favorite")
    fun trophy(context: Context) = play(context, "trophy")
}

/**
 * Free floating XMB icon (theme PSP style): the PNG already carries its soft shadow, the active one
 * gets the PS3 white bloom behind it.
 */
class XmbIconView(context: Context, assetPath: String) : View(context) {

    private val bitmap: Bitmap? = XmbGlyphs.bitmap(context, assetPath)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val destination = RectF()

    var glow: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            haloPaint.shader = RadialGradient(
                w / 2f, h / 2f, w * 0.78f,
                intArrayOf(0x77FFFFFF, 0x33FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f)
            return

        if (glow > 0f) {
            haloPaint.alpha = (glow * 160f).toInt().coerceIn(0, 255)
            canvas.drawCircle(w / 2f, h / 2f, w * 0.78f, haloPaint)
        }

        val picture = bitmap ?: return
        destination.set(0f, 0f, w, h)
        canvas.drawBitmap(picture, null, destination, paint)
    }
}

/** PS3 top-right clock: time in FOT-NewRodin DB, date under it. */
class XmbClockPanel(context: Context) : LinearLayout(context) {

    private val timeView: TextView
    private val dateView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 20000)
        }
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.END
        timeView = TextView(context).apply {
            textSize = 21f
            gravity = Gravity.END
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Xmb.regular(context)
            letterSpacing = 0.03f
            Xmb.shadow(this)
        }
        dateView = TextView(context).apply {
            textSize = 10.5f
            gravity = Gravity.END
            setTextColor(0xCCFFFFFF.toInt())
            typeface = Xmb.regular(context)
            letterSpacing = 0.02f
            Xmb.shadow(this)
        }
        addView(timeView)
        addView(dateView)
        refresh()
    }

    private fun refresh() {
        timeView.text = Xmb.clockTime()
        dateView.text = Xmb.clockDate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        handler.removeCallbacks(refresher)
        handler.post(refresher)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(refresher)
        super.onDetachedFromWindow()
    }
}

/** Animated XMB background: the wallpaper gradient, horizon glow, silk waves with bright crests, particles. */
class XmbWaveBackground(context: Context) : View(context) {

    private class Particle {
        var x = Random.nextFloat()
        var y = Random.nextFloat()
        val size = 1.2f + Random.nextFloat() * 2.2f
        val vx = 0.00022f + Random.nextFloat() * 0.00045f
        val vy = -0.00018f + Random.nextFloat() * 0.00036f
        val alpha = 0.25f + Random.nextFloat() * 0.65f
    }

    private val backgroundPaint = Paint()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val crestGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFFADC8FF.toInt()
    }
    private val crestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFFE6F0FF.toInt()
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val crestPath = Path()
    private val startTime = SystemClock.uptimeMillis()
    private var lastFrame = startTime
    private val particles = Array(46) { Particle() }
    private val waveLayerCount = 4
    private val waveShaders = arrayOfNulls<LinearGradient>(waveLayerCount)

    init {
        setBackgroundColor(Xmb.BG_BOT)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0)
            return

        backgroundPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(Xmb.BG_TOP, Xmb.BG_MID, Xmb.BG_BOT), floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        glowPaint.shader = RadialGradient(
            w * 0.5f, h * 0.64f, max(w, h) * 0.66f,
            intArrayOf(0x556E8DFF, Color.TRANSPARENT), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        vignettePaint.shader = RadialGradient(
            w / 2f, h / 2f, max(w, h) * 0.8f,
            intArrayOf(Color.TRANSPARENT, 0x80030A28.toInt()), floatArrayOf(0.5f, 1f), Shader.TileMode.CLAMP
        )

        val hf = h.toFloat()
        for (layer in 0 until waveLayerCount) {
            val baseY = hf * (0.46f + layer * 0.065f)
            val amplitude = min(hf * 0.085f, Xmb.dp(context, 64f).toFloat()) * (1f - layer * 0.1f)
            val topAlpha = (0x6E - layer * 0x12).coerceAtLeast(0x28)
            val midAlpha = (0x34 - layer * 0x08).coerceAtLeast(0x12)
            val topColor = (topAlpha shl 24) or 0xB8D0FF
            val midColor = (midAlpha shl 24) or 0x6C92FF
            val botColor = 0x082946C0
            waveShaders[layer] = LinearGradient(
                0f, baseY - amplitude * 1.4f, 0f, hf,
                intArrayOf(topColor, midColor, botColor),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrame).coerceAtMost(64L) / 1000f)
        lastFrame = now

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f)
            return

        canvas.drawRect(0f, 0f, w, h, backgroundPaint)
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        val crestStroke = Xmb.dp(context, 1.5f).toFloat()
        val glowStroke = Xmb.dp(context, 6f).toFloat()
        val time = (now - startTime) * 0.00075f

        for (layer in 0 until waveLayerCount) {
            val baseY = h * (0.46f + layer * 0.065f)
            val amplitude = min(h * 0.085f, Xmb.dp(context, 64f).toFloat()) * (1f - layer * 0.1f)
            val frequency = 0.0017f + layer * 0.00042f
            val phase = time * (1f + layer * 0.18f) + layer * 1.7f

            path.reset()
            crestPath.reset()
            var x = -24f
            var first = true
            while (x <= w + 24f) {
                val y = baseY + sin(x * frequency + phase) * amplitude +
                    cos(x * frequency * 0.52f - phase * 0.68f) * (amplitude * 0.48f)
                if (first) {
                    path.moveTo(x, y)
                    crestPath.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                    crestPath.lineTo(x, y)
                }
                x += 8f
            }
            path.lineTo(w + 24f, h + 24f)
            path.lineTo(-24f, h + 24f)
            path.close()

            wavePaint.shader = waveShaders[layer]
            canvas.drawPath(path, wavePaint)

            // Soft luminous halo along the wave crest, then a crisp silk edge and inner fold.
            crestGlowPaint.strokeWidth = glowStroke
            crestGlowPaint.alpha = (56 - layer * 10).coerceAtLeast(18)
            canvas.drawPath(crestPath, crestGlowPaint)

            crestPaint.strokeWidth = crestStroke
            crestPaint.alpha = (155 - layer * 24).coerceAtLeast(64)
            canvas.drawPath(crestPath, crestPaint)

            canvas.save()
            canvas.translate(0f, amplitude * 0.28f)
            crestPaint.strokeWidth = crestStroke * 0.75f
            crestPaint.alpha = (72 - layer * 12).coerceAtLeast(24)
            canvas.drawPath(crestPath, crestPaint)
            canvas.restore()
        }

        particlePaint.color = Color.WHITE
        for (particle in particles) {
            particle.x += particle.vx * dt * 60f
            particle.y += particle.vy * dt * 60f
            if (particle.x > 1f) particle.x -= 1f
            if (particle.x < 0f) particle.x += 1f
            if (particle.y > 1f) particle.y -= 1f
            if (particle.y < 0f) particle.y += 1f
            particlePaint.alpha = (particle.alpha * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(particle.x * w, particle.y * h, particle.size, particlePaint)
        }

        canvas.drawRect(0f, 0f, w, h, vignettePaint)
        postInvalidateOnAnimation()
    }
}

/** Horizontal XMB category axis: free floating icon + caption, active icon pulses with the PS3 bloom. */
class XmbCategoryBar(context: Context) : HorizontalScrollView(context) {

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
    }
    private val cells = mutableListOf<LinearLayout>()
    private val icons = mutableListOf<XmbIconView>()
    private val captions = mutableListOf<TextView>()
    private var pulse: ValueAnimator? = null

    var selectedIndex: Int = 0
        private set

    val categoryCount: Int
        get() = cells.size

    var onCategorySelected: ((Int) -> Unit)? = null

    init {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        addView(row, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun setCategories(labels: List<String>, iconAssets: List<String>) {
        row.removeAllViews()
        cells.clear()
        icons.clear()
        captions.clear()

        labels.forEachIndexed { index, label ->
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(Xmb.dp(context, 14f), Xmb.dp(context, 4f), Xmb.dp(context, 14f), Xmb.dp(context, 4f))
                setOnClickListener { select(index, notify = true) }
            }

            val iconSize = Xmb.dp(context, 78f)
            val icon = XmbIconView(context, iconAssets.getOrElse(index) { Xmb.ICON_GAMES })
            cell.addView(icon, LinearLayout.LayoutParams(iconSize, iconSize))

            val caption = TextView(context).apply {
                text = label
                textSize = if (label.length > 8) 10.5f else 12.5f
                gravity = Gravity.CENTER
                typeface = Xmb.regular(context)
                letterSpacing = 0.01f
                setTextColor(Color.WHITE)
                isSingleLine = true
                Xmb.shadow(this)
                setPadding(0, Xmb.dp(context, 8f), 0, 0)
            }
            cell.addView(caption)

            cells.add(cell)
            icons.add(icon)
            captions.add(caption)
            row.addView(cell)
        }

        // Empty space on both sides lets any category sit on the focal point, like the PS3 carousel.
        val focal = Xmb.axisFocalX(context)
        val cellWidth = Xmb.dp(context, 106f)
        val side = max(0, focal - cellWidth / 2)
        row.setPadding(side, 0, side, 0)

        updateSelection(scroll = false)
    }

    fun select(index: Int, notify: Boolean) {
        if (index == selectedIndex)
            return
        selectedIndex = index.coerceIn(0, max(0, cells.size - 1))
        updateSelection(scroll = true)
        if (notify)
            onCategorySelected?.invoke(selectedIndex)
    }

    private fun updateSelection(scroll: Boolean) {
        pulse?.cancel()
        pulse = null

        cells.forEachIndexed { index, cell ->
            val active = index == selectedIndex
            cell.alpha = if (active) 1f else 0.62f

            val icon = icons.getOrNull(index) ?: return@forEachIndexed
            icon.scaleX = if (active) 1.06f else 0.86f
            icon.scaleY = icon.scaleX
            if (!active)
                icon.glow = 0f

            captions.getOrNull(index)?.apply {
                typeface = if (active) Xmb.bold(context) else Xmb.regular(context)
                setTextColor(if (active) Color.WHITE else Xmb.TEXT_88)
            }
        }

        // The active icon breathes with the XMB bloom.
        icons.getOrNull(selectedIndex)?.let { activeIcon ->
            pulse = ValueAnimator.ofFloat(0.35f, 1f).apply {
                duration = 1600
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { activeIcon.glow = it.animatedValue as Float }
                start()
            }
        }

        if (!scroll)
            return

        post {
            val cell = cells.getOrNull(selectedIndex) ?: return@post
            val focal = Xmb.axisFocalX(context)
            smoothScrollTo((cell.left + cell.width / 2 - focal).coerceAtLeast(0), 0)
        }
    }

    override fun onDetachedFromWindow() {
        pulse?.cancel()
        pulse = null
        super.onDetachedFromWindow()
    }
}

/** One row of the vertical XMB item column. */
class XmbItem(
    val title: String,
    val subtitle: String,
    val badge: String,
    val badgeColor: Int = Color.WHITE,
    val cover: Ps1CoverData? = null,
    val coverPath: String? = null,
    val iconAsset: String? = null,
    val progress: Float? = null,
    val action: () -> Unit
)

/** Native PS3/PSP XMB-style glowing progress/seekbar. Negative progress renders an indeterminate sweep. */
class XmbProgressBar(context: Context) : View(context) {
    var progress: Float = 0f
        set(value) {
            val clamped = if (value < 0f) -1f else value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x38000000
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = Xmb.dp(context, 1f).toFloat()
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val rect = RectF()
    private val fillRect = RectF()
    private val startMs = System.currentTimeMillis()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val barH = min(h, Xmb.dp(context, 5f).toFloat())
        val top = (h - barH) * 0.5f
        val radius = barH * 0.5f
        rect.set(0f, top, w, top + barH)

        canvas.drawRoundRect(rect, radius, radius, trackPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        if (progress < 0f) {
            val t = ((System.currentTimeMillis() - startMs) % 1400L) / 1400f
            val sweepW = w * 0.28f
            val left = -sweepW + (w + sweepW * 2f) * t
            fillRect.set(max(0f, left), top, min(w, left + sweepW), top + barH)
            if (fillRect.width() > 1f) {
                fillPaint.shader = LinearGradient(
                    fillRect.left, 0f, fillRect.right, 0f,
                    intArrayOf(0x2278D2FF, 0xFF78D2FF.toInt(), 0x2278D2FF),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(fillRect, radius, radius, fillPaint)
            }
            postInvalidateOnAnimation()
        } else if (progress > 0.002f) {
            val fillW = max(barH, w * progress)
            fillRect.set(0f, top, fillW, top + barH)
            fillPaint.shader = LinearGradient(
                0f, 0f, fillW, 0f,
                intArrayOf(0xFF2E86DE.toInt(), Xmb.ACCENT, 0xFFE6F7FF.toInt()),
                floatArrayOf(0f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(fillRect, radius, radius, fillPaint)

            // Subtle glowing XMB seekbar tip
            val tipX = fillW.coerceIn(radius, w - radius)
            val tipY = h * 0.5f
            glowPaint.color = 0x5578D2FF
            canvas.drawCircle(tipX, tipY, barH * 0.95f, glowPaint)
            glowPaint.color = Color.WHITE
            canvas.drawCircle(tipX, tipY, barH * 0.55f, glowPaint)
        }
    }
}

/** Black-label PS1 square cover data (title, serial, region and colors). */
class Ps1CoverData(
    val title: String,
    val serial: String,
    val region: String,
    val color1: Int,
    val color2: Int
)

/** Vertical XMB item axis: icon + title + subtitle, active row bright with the PSP line under it. */
class XmbItemList(context: Context) : ScrollView(context) {

    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, Xmb.dp(context, 8f), 0, Xmb.dp(context, 24f))
    }
    private val rows = mutableListOf<LinearLayout>()
    private val rowTitles = mutableListOf<TextView>()
    private val rowSubtitles = mutableListOf<TextView>()
    private val rowProgressBars = mutableListOf<XmbProgressBar>()
    private val rowIcons = mutableListOf<View>()
    private val rowLines = mutableListOf<View>()

    private var items: List<XmbItem> = emptyList()

    var selectedIndex: Int = 0
        private set

    val itemCount: Int
        get() = items.size

    var onItemActivated: ((Int) -> Unit)? = null
    var onItemLongClick: ((Int) -> Unit)? = null
    var onSelectionChanged: ((Int) -> Unit)? = null

    init {
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        addView(column, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0)
            return
        // Keep the vertical icons centered under the active category icon (the XMB axis).
        val axis = Xmb.axisStart(context) + Xmb.dp(context, 8f)
        if (paddingLeft != axis)
            setPadding(axis, 0, Xmb.dp(context, 10f), 0)
    }

    fun setItems(newItems: List<XmbItem>, selection: Int) {
        val sameStructure = items.size == newItems.size &&
            rows.size == newItems.size &&
            items.indices.all { items[it].title == newItems[it].title }
        items = newItems
        if (sameStructure) {
            newItems.forEachIndexed { index, item ->
                rowSubtitles.getOrNull(index)?.text = item.subtitle
                // Value badges (ON/OFF, 1/4, RA...) are plain TextViews built by Xmb.squareIcon(). They must be
                // refreshed here too, otherwise toggling a switch keeps showing the old value even though the
                // preference changed (and tapping again silently flips it back).
                if (item.cover == null && item.iconAsset == null) {
                    (rowIcons.getOrNull(index) as? TextView)?.apply {
                        if (text != item.badge) {
                            text = item.badge
                            textSize = badgeTextSize(item.badge)
                        }
                        setTextColor(item.badgeColor)
                    }
                }
                rowProgressBars.getOrNull(index)?.apply {
                    if (item.progress != null) {
                        visibility = View.VISIBLE
                        progress = item.progress
                    } else {
                        visibility = View.GONE
                    }
                }
            }
            if (selection in newItems.indices && selection != selectedIndex) {
                selectedIndex = selection
                updateSelection(scroll = false)
            }
            return
        }
        selectedIndex = selection.coerceIn(0, max(0, newItems.size - 1))
        rebuild()
    }

    fun setSelected(index: Int, notify: Boolean) {
        if (index == selectedIndex)
            return
        selectedIndex = index.coerceIn(0, max(0, items.size - 1))
        updateSelection(scroll = true)
        if (notify)
            onSelectionChanged?.invoke(selectedIndex)
    }

    fun activateSelected(): Boolean {
        if (items.isEmpty())
            return false
        val idx = selectedIndex.coerceIn(0, items.lastIndex)
        onItemActivated?.invoke(idx)
        return true
    }

    fun longClickSelected(): Boolean {
        if (items.isEmpty() || onItemLongClick == null)
            return false
        val idx = selectedIndex.coerceIn(0, items.lastIndex)
        onItemLongClick?.invoke(idx)
        return true
    }

    private fun rebuild() {
        column.removeAllViews()
        rows.clear()
        rowTitles.clear()
        rowSubtitles.clear()
        rowProgressBars.clear()
        rowIcons.clear()
        rowLines.clear()

        items.forEachIndexed { index, item ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(Xmb.dp(context, 4f), Xmb.dp(context, 4f), Xmb.dp(context, 4f), Xmb.dp(context, 4f))
                isClickable = true
                setOnClickListener {
                    selectedIndex = index
                    updateSelection(scroll = true)
                    onSelectionChanged?.invoke(index)
                    onItemActivated?.invoke(index)
                }
                setOnLongClickListener {
                    selectedIndex = index
                    updateSelection(scroll = true)
                    onSelectionChanged?.invoke(index)
                    onItemLongClick?.invoke(index)
                    onItemLongClick != null
                }
            }

            val metrics = resources.displayMetrics
            val landscape = metrics.widthPixels > metrics.heightPixels
            val rowPx = (metrics.heightPixels * if (landscape) 0.15f else 0.115f).toInt()
                .coerceIn(Xmb.dp(context, 46f), Xmb.dp(context, 116f))
            val iconSize = max(Xmb.dp(context, 40f), rowPx - Xmb.dp(context, 26f))
            val isCover = item.coverPath != null
            val iconW = if (isCover) (iconSize * 1.35f).toInt() else iconSize
            val icon: View = when {
                item.cover != null -> Ps1CoverView(context).apply {
                    setCover(item.cover)
                }
                item.coverPath != null -> ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    val radiusPx = Xmb.dp(context, 6f).toFloat()
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
                        }
                    }
                    clipToOutline = true
                    XmbCovers.loadInto(this, item.coverPath, item.iconAsset ?: "xmb/placeholders/game.png")
                }
                item.iconAsset != null -> XmbIconView(context, item.iconAsset)
                else -> Xmb.squareIcon(context, item.badge, 56, false, item.badgeColor, badgeTextSize(item.badge))
            }
            row.addView(icon, LinearLayout.LayoutParams(iconW, iconSize).apply {
                rightMargin = Xmb.dp(context, 16f)
            })

            val textColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val title = TextView(context).apply {
                text = item.title
                textSize = if (landscape) 14.5f else 16f
                typeface = Xmb.regular(context)
                letterSpacing = 0.01f
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                Xmb.shadow(this)
            }
            textColumn.addView(title)
            val subtitleView = TextView(context).apply {
                text = item.subtitle
                textSize = if (landscape) 10.5f else 11.5f
                typeface = Xmb.regular(context)
                letterSpacing = 0.01f
                setTextColor(Xmb.TEXT_CC)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, Xmb.dp(context, 2f), 0, 0)
                Xmb.shadow(this)
            }
            textColumn.addView(subtitleView)

            val progressBar = XmbProgressBar(context).apply {
                if (item.progress != null) {
                    visibility = View.VISIBLE
                    progress = item.progress
                } else {
                    visibility = View.GONE
                }
            }
            textColumn.addView(progressBar, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Xmb.dp(context, 10f)
            ).apply { topMargin = Xmb.dp(context, 3f) })

            // The PSP XMB line under the selected entry (theme: _inc/icons/psp-style/line.png).
            val line = ImageView(context).apply {
                val bitmap = XmbGlyphs.bitmap(context, Xmb.LINE)
                if (bitmap != null)
                    setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.FIT_XY
                alpha = 0.9f
                visibility = View.INVISIBLE
            }
            textColumn.addView(line, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Xmb.dp(context, 8f)
            ).apply { topMargin = Xmb.dp(context, 4f) })

            row.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowPx)

            rows.add(row)
            rowTitles.add(title)
            rowSubtitles.add(subtitleView)
            rowProgressBars.add(progressBar)
            rowIcons.add(icon)
            rowLines.add(line)
            column.addView(row)
        }

        updateSelection(scroll = false)
    }

    private fun badgeTextSize(badge: String): Float = when {
        badge.length >= 6 -> 9f
        badge.length >= 4 -> 11f
        else -> 14f
    }

    private fun updateSelection(scroll: Boolean) {
        rows.forEachIndexed { index, row ->
            val distance = abs(index - selectedIndex)
            row.alpha = when (distance) {
                0 -> 1f
                1 -> 0.90f
                2 -> 0.84f
                else -> 0.78f
            }
            row.translationX = if (distance == 0) Xmb.dp(context, 6f).toFloat() else 0f

            when (val icon = rowIcons.getOrNull(index)) {
                is XmbIconView -> icon.glow = if (distance == 0) 0.8f else 0f
                is Ps1CoverView -> icon.alpha = if (distance == 0) 1f else 0.95f
                else -> {}
            }

            rowTitles.getOrNull(index)?.apply {
                typeface = if (distance == 0) Xmb.bold(context) else Xmb.regular(context)
                setTextColor(if (distance == 0) Color.WHITE else 0xE6FFFFFF.toInt())
            }
            rowLines.getOrNull(index)?.visibility = if (distance == 0) View.VISIBLE else View.INVISIBLE
        }

        if (!scroll)
            return

        post {
            val row = rows.getOrNull(selectedIndex) ?: return@post
            val target = (row.top - Xmb.dp(context, 8f)).coerceAtLeast(0)
            smoothScrollTo(0, target)
        }
    }
}

/** Square black-label PS1 box art: dark spine, gradient face, region chip and title plate. */
class Ps1CoverView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }

    private var coverTitle: String = ""
    private var region: String = ""
    private var color1: Int = 0xFF1E293B.toInt()
    private var color2: Int = 0xFF38BDF8.toInt()
    private var coverBitmap: Bitmap? = null

    fun setCover(data: Ps1CoverData?) {
        if (data == null)
            return
        coverTitle = data.title
        region = data.region
        color1 = data.color1
        color2 = data.color2
        invalidate()
    }

    /** Paints a real cover image (from the covers folder) instead of the generated artwork. */
    fun setCoverBitmap(bitmap: Bitmap?) {
        if (coverBitmap === bitmap)
            return
        coverBitmap = bitmap
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f)
            return

        val bitmap = coverBitmap
        if (bitmap != null) {
            drawCoverBitmap(canvas, bitmap, w, h)
            return
        }

        val spine = w * 0.22f

        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0xFF111317.toInt()
        canvas.drawRect(0f, 0f, spine, h, paint)

        paint.shader = LinearGradient(spine, 0f, w, h, color1, color2, Shader.TileMode.CLAMP)
        canvas.drawRect(spine, 0f, w, h, paint)
        paint.shader = null

        // Spine label, rotated like the PAL/NTSC black-label covers.
        canvas.save()
        canvas.rotate(90f, spine / 2f, h / 2f)
        textPaint.color = 0xE6FFFFFF.toInt()
        textPaint.textSize = max(5f, h * 0.055f)
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("PLAYSTATION", spine / 2f, h / 2f + textPaint.textSize / 3f, textPaint)
        canvas.restore()
        paint.color = 0xBFFFFFFF.toInt()
        canvas.drawRect(spine / 2f - h * 0.02f, h * 0.85f, spine / 2f + h * 0.02f, h * 0.85f + h * 0.02f, paint)

        // Region chip.
        if (region.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = max(5f, h * 0.075f)
            val chipWidth = textPaint.measureText(region) + h * 0.06f
            val chipHeight = textPaint.textSize + h * 0.04f
            paint.color = 0xB3000000.toInt()
            canvas.drawRect(spine + h * 0.06f, h * 0.06f, spine + h * 0.06f + chipWidth, h * 0.06f + chipHeight, paint)
            textPaint.color = Color.WHITE
            canvas.drawText(region, spine + h * 0.09f, h * 0.06f + textPaint.textSize, textPaint)
        }

        // Title plate with the left white border, like the reference art.
        textPaint.textSize = max(6f, h * 0.085f)
        val maxTextWidth = w - spine - h * 0.12f
        var title = coverTitle
        if (textPaint.measureText(title) > maxTextWidth) {
            while (title.isNotEmpty() && textPaint.measureText("$title…") > maxTextWidth)
                title = title.dropLast(1)
            title = "$title…"
        }
        val plateTop = h * 0.62f
        val plateBottom = min(h, plateTop + textPaint.textSize + h * 0.06f)
        paint.color = 0xA6000000.toInt()
        canvas.drawRect(spine + h * 0.06f, plateTop, w - h * 0.06f, plateBottom, paint)
        paint.color = Color.WHITE
        canvas.drawRect(spine + h * 0.06f, plateTop, spine + h * 0.06f + h * 0.02f, plateBottom, paint)
        textPaint.color = Color.WHITE
        canvas.drawText(title, spine + h * 0.11f, plateTop + textPaint.textSize + h * 0.01f, textPaint)

        // Outer border.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, h * 0.012f)
        paint.color = 0xCCFFFFFF.toInt()
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawCoverBitmap(canvas: Canvas, bitmap: Bitmap, w: Float, h: Float) {
        val radius = h * 0.045f
        val rounded = Path().apply {
            addRoundRect(RectF(0f, 0f, w, h), radius, radius, Path.Direction.CW)
        }

        // Center-crop the image into the square tile, like the reference box art.
        val scale = max(w / bitmap.width.toFloat(), h / bitmap.height.toFloat())
        val drawWidth = bitmap.width * scale
        val drawHeight = bitmap.height * scale
        val dst = RectF((w - drawWidth) / 2f, (h - drawHeight) / 2f, (w + drawWidth) / 2f, (h + drawHeight) / 2f)

        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.isFilterBitmap = true
        canvas.save()
        canvas.clipPath(rounded)
        canvas.drawBitmap(bitmap, null, dst, paint)
        canvas.restore()
        paint.isFilterBitmap = false

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, h * 0.012f)
        paint.color = 0x99FFFFFF.toInt()
        canvas.drawPath(rounded, paint)
        paint.style = Paint.Style.FILL
    }
}

/**
 * Native PS3 XMB-styled translucent glass dialog used across the frontend and in-game pause menu.
 */
object XmbDialog {

    fun styleInput(context: Context, editText: EditText): EditText = editText.apply {
        val d = context.resources.displayMetrics.density
        typeface = Xmb.regular(context)
        textSize = 14f
        setTextColor(Color.WHITE)
        setHintTextColor(0x88FFFFFF.toInt())
        background = GradientDrawable().apply {
            cornerRadius = 6f * d
            setColor(0x22FFFFFF)
            setStroke((1f * d).toInt().coerceAtLeast(1), 0x55FFFFFF)
        }
        setPadding((12f * d).toInt(), (9f * d).toInt(), (12f * d).toInt(), (9f * d).toInt())
        XmbKeyboard.attach(this)
    }

    fun styleCheckBox(context: Context, checkBox: CheckBox): CheckBox = checkBox.apply {
        typeface = Xmb.regular(context)
        textSize = 13.5f
        setTextColor(0xE6FFFFFF.toInt())
        Xmb.shadow(this)
    }

    fun show(
        activity: Activity,
        title: String,
        iconAsset: String? = null,
        message: String? = null,
        linkify: Boolean = false,
        customContent: View? = null,
        cancelable: Boolean = true,
        primaryLabel: String? = null,
        dismissOnPrimary: Boolean = true,
        onPrimary: ((Dialog) -> Unit)? = null,
        neutralLabel: String? = null,
        onNeutral: (() -> Unit)? = null,
        secondaryLabel: String? = null,
        onSecondary: (() -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        widthFraction: Float = 0.62f
    ): Dialog {
        val dialog = object : Dialog(activity) {
            private var lastHatX = 0
            private var lastHatY = 0

            override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
                val isJoy = (ev.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                    (ev.source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
                if (isJoy && ev.action == MotionEvent.ACTION_MOVE) {
                    val x = ev.getAxisValue(MotionEvent.AXIS_HAT_X).let { if (abs(it) > 0.2f) it else ev.getAxisValue(MotionEvent.AXIS_X) }
                    val y = ev.getAxisValue(MotionEvent.AXIS_HAT_Y).let { if (abs(it) > 0.2f) it else ev.getAxisValue(MotionEvent.AXIS_Y) }
                    val dirX = when { x < -0.55f -> -1; x > 0.55f -> 1; else -> 0 }
                    val dirY = when { y < -0.55f -> -1; y > 0.55f -> 1; else -> 0 }
                    var handled = false
                    if (dirX != lastHatX) {
                        lastHatX = dirX
                        if (dirX != 0) {
                            val code = if (dirX < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                            handled = true
                        }
                    }
                    if (dirY != lastHatY) {
                        lastHatY = dirY
                        if (dirY != 0) {
                            val code = if (dirY < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                            handled = true
                        }
                    }
                    if (handled) return true
                }
                return super.dispatchGenericMotionEvent(ev)
            }
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(cancelable)
        dialog.setCanceledOnTouchOutside(cancelable)
        if (onCancel != null) {
            dialog.setOnCancelListener { onCancel() }
        }

        val d = activity.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * d).toInt()

        val cardBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xEB0E2244.toInt(), 0xEB060F22.toInt())
        ).apply {
            cornerRadius = dp(10f).toFloat()
            setStroke(dp(1f).coerceAtLeast(1), 0x80FFFFFF.toInt())
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(20f), dp(16f), dp(20f), dp(16f))
            elevation = dp(16f).toFloat()
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        iconAsset?.let { asset ->
            XmbGlyphs.bitmap(activity, asset)?.let { bmp ->
                header.addView(ImageView(activity).apply {
                    setImageBitmap(bmp)
                    layoutParams = LinearLayout.LayoutParams(dp(28f), dp(28f)).apply {
                        rightMargin = dp(10f)
                    }
                })
            }
        }
        header.addView(TextView(activity).apply {
            text = title
            textSize = 17f
            typeface = Xmb.bold(activity)
            setTextColor(Color.WHITE)
            Xmb.shadow(this)
        })
        card.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        card.addView(View(activity).apply {
            setBackgroundColor(0x38FFFFFF)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f).coerceAtLeast(1)).apply {
            topMargin = dp(10f)
            bottomMargin = dp(12f)
        })

        if (message != null) {
            val scroll = ScrollView(activity)
            val msgView = TextView(activity).apply {
                text = message
                textSize = 13.5f
                lineHeight = dp(19f)
                typeface = Xmb.regular(activity)
                setTextColor(0xE6FFFFFF.toInt())
                Xmb.shadow(this)
                if (linkify) {
                    setLinkTextColor(0xFF74B9FF.toInt())
                    Linkify.addLinks(this, Linkify.WEB_URLS)
                    movementMethod = LinkMovementMethod.getInstance()
                }
            }
            scroll.addView(msgView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val maxBodyH = (activity.resources.displayMetrics.heightPixels * 0.48f).toInt()
            card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (message.length > 260) height = maxBodyH
                if (customContent != null) bottomMargin = dp(10f)
            })
        }

        if (customContent != null) {
            val maxCustomH = (activity.resources.displayMetrics.heightPixels * 0.56f).toInt()
            val wrapper = if (customContent is ScrollView) {
                customContent
            } else {
                ScrollView(activity).apply {
                    addView(customContent, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
            card.addView(wrapper, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                // Constrain tall custom views (cheats, achievements, save states) so buttons stay visible on landscape phones.
                if (customContent is ScrollView) height = maxCustomH
            })
        }

        val hasAnyButton = primaryLabel != null || neutralLabel != null || secondaryLabel != null
        if (hasAnyButton) {
            val buttonsRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setPadding(0, dp(16f), 0, 0)
            }

            fun addButton(label: String, primary: Boolean, dismissOnClick: Boolean, action: (() -> Unit)?) {
                val normalBg = GradientDrawable().apply {
                    cornerRadius = dp(6f).toFloat()
                    setColor(if (primary) 0x38FFFFFF else 0x16FFFFFF)
                    setStroke(dp(1f).coerceAtLeast(1), if (primary) Color.WHITE else 0x55FFFFFF)
                }
                val focusedBg = GradientDrawable().apply {
                    cornerRadius = dp(6f).toFloat()
                    setColor(0x55FFFFFF)
                    setStroke(dp(2f).coerceAtLeast(2), Color.WHITE)
                }
                val btnBg = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), focusedBg)
                    addState(intArrayOf(), normalBg)
                }
                val btn = TextView(activity).apply {
                    text = label
                    textSize = 13f
                    typeface = if (primary) Xmb.bold(activity) else Xmb.regular(activity)
                    setTextColor(if (primary) Color.WHITE else 0xDDFFFFFF.toInt())
                    Xmb.shadow(this)
                    background = btnBg
                    gravity = Gravity.CENTER
                    setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        XmbSound.select(activity)
                        if (dismissOnClick)
                            dialog.dismiss()
                        action?.invoke()
                    }
                }
                buttonsRow.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(10f)
                })
            }

            if (neutralLabel != null)
                addButton(neutralLabel, primary = false, dismissOnClick = true, action = onNeutral)
            if (secondaryLabel != null)
                addButton(secondaryLabel, primary = false, dismissOnClick = true, action = onSecondary)
            if (primaryLabel != null)
                addButton(primaryLabel, primary = true, dismissOnClick = dismissOnPrimary, action = { onPrimary?.invoke(dialog) })

            card.addView(buttonsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val width = (activity.resources.displayMetrics.widthPixels * widthFraction).toInt()
            .coerceIn(dp(320f), dp(580f))
        dialog.setContentView(card, LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.62f)
            setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_BUTTON_B -> {
                        if (cancelable) {
                            XmbSound.back(activity)
                            dialog.cancel()
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_BUTTON_A -> {
                        val focused = dialog.currentFocus
                        if (focused != null && focused !is EditText) {
                            focused.performClick()
                            return@setOnKeyListener true
                        }
                    }
                }
            }
            false
        }
        dialog.show()
        return dialog
    }

    fun showItems(
        activity: Activity,
        title: String,
        iconAsset: String? = null,
        items: Array<String>,
        selectedIndex: Int = -1,
        cancelLabel: String? = "Cancelar",
        onCancel: (() -> Unit)? = null,
        onSelected: (Int) -> Unit
    ): Dialog {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * d).toInt()

        lateinit var dialog: Dialog
        val listLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        var initialFocusView: View? = null

        items.forEachIndexed { idx, label ->
            val active = idx == selectedIndex
            val normalBg = GradientDrawable().apply {
                cornerRadius = dp(6f).toFloat()
                setColor(if (active) 0x36FFFFFF else 0x12FFFFFF)
                setStroke(dp(1f).coerceAtLeast(1), if (active) Color.WHITE else 0x33FFFFFF)
            }
            val focusedBg = GradientDrawable().apply {
                cornerRadius = dp(6f).toFloat()
                setColor(0x4DFFFFFF)
                setStroke(dp(2f).coerceAtLeast(2), Color.WHITE)
            }
            val rowBg = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), focusedBg)
                addState(intArrayOf(), normalBg)
            }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    XmbSound.select(activity)
                    dialog.dismiss()
                    onSelected(idx)
                }
            }
            if (active || (selectedIndex < 0 && idx == 0))
                initialFocusView = row
            row.addView(TextView(activity).apply {
                text = label
                textSize = 14f
                typeface = if (active) Xmb.bold(activity) else Xmb.regular(activity)
                setTextColor(if (active) Color.WHITE else 0xDDFFFFFF.toInt())
                Xmb.shadow(this)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (active) {
                row.addView(TextView(activity).apply {
                    text = "●"
                    textSize = 12f
                    setTextColor(Xmb.ACCENT)
                    Xmb.shadow(this)
                })
            }

            listLayout.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) topMargin = dp(6f)
            })
        }

        val scroll = ScrollView(activity).apply {
            addView(listLayout, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        dialog = show(
            activity = activity,
            title = title,
            iconAsset = iconAsset,
            customContent = scroll,
            secondaryLabel = cancelLabel,
            onSecondary = onCancel,
            onCancel = onCancel
        )
        initialFocusView?.post { initialFocusView?.requestFocus() }
        return dialog
    }

    /**
     * Like [showItems], but keeps the dialog open when an item is clicked and updates row labels
     * in place via the provided refresh callback instead of closing and reopening the dialog.
     */
    fun showLiveItems(
        activity: Activity,
        title: String,
        iconAsset: String? = null,
        itemsProvider: () -> Array<String>,
        selectedIndex: Int = 0,
        cancelLabel: String? = "Voltar",
        onCancel: (() -> Unit)? = null,
        onSelected: (index: Int, refresh: () -> Unit) -> Unit
    ): Dialog {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * d).toInt()

        val listLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val labelViews = ArrayList<TextView>()
        var initialFocusView: View? = null

        val refresh: () -> Unit = {
            val latest = itemsProvider()
            for (i in labelViews.indices) {
                if (i < latest.size) {
                    labelViews[i].text = latest[i]
                }
            }
        }

        val initialItems = itemsProvider()
        initialItems.forEachIndexed { idx, label ->
            val normalBg = GradientDrawable().apply {
                cornerRadius = dp(6f).toFloat()
                setColor(0x12FFFFFF)
                setStroke(dp(1f).coerceAtLeast(1), 0x33FFFFFF)
            }
            val focusedBg = GradientDrawable().apply {
                cornerRadius = dp(6f).toFloat()
                setColor(0x4DFFFFFF)
                setStroke(dp(2f).coerceAtLeast(2), Color.WHITE)
            }
            val rowBg = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), focusedBg)
                addState(intArrayOf(), normalBg)
            }
            val tv = TextView(activity).apply {
                text = label
                textSize = 14f
                typeface = Xmb.regular(activity)
                setTextColor(0xDDFFFFFF.toInt())
                Xmb.shadow(this)
            }
            labelViews.add(tv)
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    XmbSound.select(activity)
                    onSelected(idx, refresh)
                }
            }
            if (idx == selectedIndex.coerceIn(0, (initialItems.size - 1).coerceAtLeast(0)))
                initialFocusView = row
            row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            listLayout.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) topMargin = dp(6f)
            })
        }

        val scroll = ScrollView(activity).apply {
            addView(listLayout, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val dialog = show(
            activity = activity,
            title = title,
            iconAsset = iconAsset,
            customContent = scroll,
            secondaryLabel = cancelLabel,
            onSecondary = onCancel,
            onCancel = onCancel
        )
        initialFocusView?.post { initialFocusView?.requestFocus() }
        return dialog
    }
}

/**
 * Native PS3 XMB-styled non-intrusive notification pill (replaces Android system Toast).
 */
object XmbToast {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activePopup: PopupWindow? = null
    private var dismissRunnable: Runnable? = null

    fun show(
        activity: Activity,
        message: String,
        iconAsset: String? = null,
        longDuration: Boolean = false
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val runOnUi = Runnable {
            if (activity.isFinishing || activity.isDestroyed) return@Runnable
            val anchor = activity.window?.decorView ?: return@Runnable
            if (anchor.windowToken == null) return@Runnable

            dismissCurrent()

            val d = activity.resources.displayMetrics.density
            fun dp(v: Float): Int = (v * d).toInt()

            val pill = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(8f), dp(16f), dp(8f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(6f).toFloat()
                    setColor(Color.argb(0xEA, 0x10, 0x16, 0x24))
                    setStroke(dp(1f).coerceAtLeast(1), Color.argb(0xAA, 0x9D, 0xB7, 0xFF))
                }
                alpha = 0f
                translationX = dp(24f).toFloat()
            }

            val bmp = iconAsset?.let { XmbGlyphs.bitmap(activity, it) }
            if (bmp != null) {
                pill.addView(ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageBitmap(bmp)
                }, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply {
                    rightMargin = dp(9f)
                })
            } else {
                pill.addView(View(activity).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Xmb.ACCENT)
                    }
                }, LinearLayout.LayoutParams(dp(7f), dp(7f)).apply {
                    rightMargin = dp(9f)
                })
            }

            pill.addView(TextView(activity).apply {
                text = message
                textSize = 13f
                typeface = Xmb.bold(activity)
                setTextColor(Color.WHITE)
                maxWidth = dp(340f)
                Xmb.shadow(this)
            })

            val popup = PopupWindow(
                pill,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                false
            ).apply {
                isTouchable = false
                isFocusable = false
                isOutsideTouchable = false
                elevation = dp(8f).toFloat()
            }

            try {
                popup.showAtLocation(anchor, Gravity.TOP or Gravity.END, dp(20f), dp(20f))
            } catch (_: Throwable) {
                return@Runnable
            }
            activePopup = popup

            pill.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(180L)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()

            val holdMs = if (longDuration) 3200L else 2000L
            val r = Runnable {
                pill.animate()
                    .alpha(0f)
                    .translationX(dp(16f).toFloat())
                    .setDuration(180L)
                    .withEndAction {
                        if (activePopup === popup) {
                            try { popup.dismiss() } catch (_: Throwable) {}
                            activePopup = null
                        }
                    }
                    .start()
            }
            dismissRunnable = r
            mainHandler.postDelayed(r, holdMs)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runOnUi.run()
        } else {
            mainHandler.post(runOnUi)
        }
    }

    private fun dismissCurrent() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        activePopup?.let {
            try { it.dismiss() } catch (_: Throwable) {}
        }
        activePopup = null
    }
}

/**
 * Native PS3 XMB-styled On-Screen Keyboard (OSK) supporting touch, D-pad/gamepad, and clipboard paste.
 */
object XmbKeyboard {

    private val ROWS_LOWER = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "@"),
        listOf("⇧", "z", "x", "c", "v", "b", "n", "m", ".", "⌫")
    )

    private val ROWS_UPPER = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
        listOf("A", "S", "D", "F", "G", "H", "J", "K", "L", "_"),
        listOf("⇩", "Z", "X", "C", "V", "B", "N", "M", "-", "⌫")
    )

    private val ROWS_SYMBOLS = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("!", "@", "#", "$", "%", "^", "&", "*", "(", ")"),
        listOf("-", "_", "=", "+", "[", "]", "{", "}", "\\", "|"),
        listOf(";", ":", "'", "\"", ",", ".", "<", ">", "?", "⌫")
    )

    private tailrec fun findActivity(context: Context?): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }

    fun attach(editText: EditText, title: String? = null) {
        editText.showSoftInputOnFocus = false
        editText.isFocusable = true
        editText.isFocusableInTouchMode = true
        editText.isClickable = true

        fun openKeyboard() {
            val activity = findActivity(editText.context) ?: return
            val isPassword = (editText.inputType and InputType.TYPE_TEXT_VARIATION_PASSWORD) == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                (editText.inputType and InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            val resolvedTitle = title?.takeIf { it.isNotEmpty() }
                ?: editText.hint?.toString()?.takeIf { it.isNotEmpty() }
                ?: "Digitar Texto"
            show(
                activity = activity,
                title = resolvedTitle,
                initialText = editText.text?.toString() ?: "",
                hint = editText.hint?.toString() ?: "",
                isPassword = isPassword
            ) { result ->
                editText.setText(result)
                editText.setSelection(result.length)
            }
        }

        editText.setOnClickListener {
            XmbSound.select(editText.context)
            openKeyboard()
        }
        editText.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                (keyCode == KeyEvent.KEYCODE_BUTTON_A ||
                    keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    keyCode == KeyEvent.KEYCODE_ENTER ||
                    keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
            ) {
                XmbSound.select(editText.context)
                openKeyboard()
                true
            } else {
                false
            }
        }
    }

    fun show(
        activity: Activity,
        title: String,
        initialText: String = "",
        hint: String = "",
        isPassword: Boolean = false,
        onConfirm: (String) -> Unit
    ): Dialog {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * d).toInt()

        var page = 0 // 0 = abc, 1 = ABC, 2 = 123
        var revealPassword = false
        val buffer = StringBuilder(initialText)

        val dialog = object : Dialog(activity) {
            private var lastHatX = 0
            private var lastHatY = 0

            override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
                val isJoy = (ev.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                    (ev.source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
                if (isJoy && ev.action == MotionEvent.ACTION_MOVE) {
                    val x = ev.getAxisValue(MotionEvent.AXIS_HAT_X).let { if (abs(it) > 0.2f) it else ev.getAxisValue(MotionEvent.AXIS_X) }
                    val y = ev.getAxisValue(MotionEvent.AXIS_HAT_Y).let { if (abs(it) > 0.2f) it else ev.getAxisValue(MotionEvent.AXIS_Y) }
                    val dirX = when { x < -0.55f -> -1; x > 0.55f -> 1; else -> 0 }
                    val dirY = when { y < -0.55f -> -1; y > 0.55f -> 1; else -> 0 }
                    var handled = false
                    if (dirX != lastHatX) {
                        lastHatX = dirX
                        if (dirX != 0) {
                            val code = if (dirX < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                            handled = true
                        }
                    }
                    if (dirY != lastHatY) {
                        lastHatY = dirY
                        if (dirY != 0) {
                            val code = if (dirY < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                            handled = true
                        }
                    }
                    if (handled) return true
                }
                return super.dispatchGenericMotionEvent(ev)
            }
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        val cardBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xF20E2244.toInt(), 0xF2060F22.toInt())
        ).apply {
            cornerRadius = dp(10f).toFloat()
            setStroke(dp(1f).coerceAtLeast(1), 0x88FFFFFF.toInt())
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(16f), dp(12f), dp(16f), dp(14f))
            elevation = dp(18f).toFloat()
        }

        val modeLabel = TextView(activity).apply {
            text = "abc"
            textSize = 11.5f
            typeface = Xmb.bold(activity)
            setTextColor(Xmb.ACCENT)
            Xmb.shadow(this)
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(activity).apply {
            text = title
            textSize = 15.5f
            typeface = Xmb.bold(activity)
            setTextColor(Color.WHITE)
            Xmb.shadow(this)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(modeLabel)
        card.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val previewText = TextView(activity).apply {
            textSize = 14.5f
            typeface = Xmb.regular(activity)
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            setSingleLine(false)
            maxLines = 2
            Xmb.shadow(this)
        }
        val previewBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(6f).toFloat()
                setColor(0x28FFFFFF)
                setStroke(dp(1f).coerceAtLeast(1), 0x66FFFFFF)
            }
        }
        previewBox.addView(previewText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        fun updatePreview() {
            if (buffer.isEmpty()) {
                previewText.text = if (hint.isNotEmpty()) hint else " "
                previewText.setTextColor(0x77FFFFFF)
            } else {
                val shown = if (isPassword && !revealPassword) {
                    "•".repeat(buffer.length)
                } else {
                    buffer.toString()
                }
                previewText.text = "${shown}_"
                previewText.setTextColor(Color.WHITE)
            }
        }

        if (isPassword) {
            val eyeBtn = TextView(activity).apply {
                text = "Mostrar"
                textSize = 11.5f
                typeface = Xmb.bold(activity)
                setTextColor(Xmb.ACCENT)
                setPadding(dp(10f), dp(6f), dp(12f), dp(6f))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    XmbSound.select(activity)
                    revealPassword = !revealPassword
                    text = if (revealPassword) "Ocultar" else "Mostrar"
                    updatePreview()
                }
            }
            previewBox.addView(eyeBtn)
        }

        card.addView(previewBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
            bottomMargin = dp(10f)
        })

        val keysContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        card.addView(keysContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        fun makeKeyView(
            label: String,
            accent: Boolean = false,
            special: Boolean = false,
            onPress: () -> Unit
        ): TextView {
            val normalBg = GradientDrawable().apply {
                cornerRadius = dp(5f).toFloat()
                setColor(
                    when {
                        accent -> 0xD938B6FF.toInt()
                        special -> 0x2EFFFFFF
                        else -> 0x1EFFFFFF
                    }
                )
                setStroke(dp(1f).coerceAtLeast(1), if (accent) Color.WHITE else 0x44FFFFFF)
            }
            val focusedBg = GradientDrawable().apply {
                cornerRadius = dp(5f).toFloat()
                setColor(if (accent) 0xFF56C4FF.toInt() else 0x52FFFFFF)
                setStroke(dp(2f).coerceAtLeast(2), Color.WHITE)
            }
            val bg = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), focusedBg)
                addState(intArrayOf(android.R.attr.state_pressed), focusedBg)
                addState(intArrayOf(), normalBg)
            }
            return TextView(activity).apply {
                text = label
                textSize = if (label.length > 2) 12f else 14f
                typeface = if (accent || special) Xmb.bold(activity) else Xmb.regular(activity)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = bg
                setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
                isClickable = true
                isFocusable = true
                Xmb.shadow(this)
                setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) XmbSound.scroll(activity)
                }
                setOnClickListener {
                    onPress()
                }
            }
        }

        fun rebuildKeys(focusKeyLabel: String? = null) {
            keysContainer.removeAllViews()
            modeLabel.text = when (page) {
                1 -> "ABC"
                2 -> "123 / !@#"
                else -> "abc"
            }
            val rows = when (page) {
                1 -> ROWS_UPPER
                2 -> ROWS_SYMBOLS
                else -> ROWS_LOWER
            }

            var focusTarget: View? = null

            rows.forEachIndexed { rIdx, rowKeys ->
                val rowLayout = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                rowKeys.forEachIndexed { cIdx, key ->
                    val isSpecial = key == "⇧" || key == "⇩" || key == "⌫"
                    val keyView = makeKeyView(key, special = isSpecial) {
                        when (key) {
                            "⇧" -> {
                                XmbSound.select(activity)
                                page = 1
                                rebuildKeys("⇩")
                            }
                            "⇩" -> {
                                XmbSound.select(activity)
                                page = 0
                                rebuildKeys("⇧")
                            }
                            "⌫" -> {
                                XmbSound.back(activity)
                                if (buffer.isNotEmpty()) {
                                    buffer.deleteCharAt(buffer.length - 1)
                                    updatePreview()
                                }
                            }
                            else -> {
                                XmbSound.select(activity)
                                buffer.append(key)
                                updatePreview()
                            }
                        }
                    }
                    if (focusKeyLabel != null && key == focusKeyLabel) {
                        focusTarget = keyView
                    } else if (focusKeyLabel == null && rIdx == 1 && cIdx == 0) {
                        focusTarget = keyView
                    }
                    rowLayout.addView(keyView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (cIdx > 0) leftMargin = dp(4f)
                    })
                }
                keysContainer.addView(rowLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (rIdx > 0) topMargin = dp(4f)
                })
            }

            // Bottom action bar: mode switch, space, /, :, Paste, Clear, Cancel, Done
            val actionRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val modeBtnLabel = if (page == 2) "abc" else "123"
            val slashOrTilde = if (page == 2) "~" else "/"
            val colonOrDot = if (page == 2) ".com" else ":"

            val actions: List<Triple<String, Float, Pair<Boolean, () -> Unit>>> = listOf(
                Triple(modeBtnLabel, 1.1f, false to {
                    XmbSound.select(activity)
                    page = if (page == 2) 0 else 2
                    rebuildKeys(if (page == 2) "abc" else "123")
                }),
                Triple("Espaço", 2.4f, false to {
                    XmbSound.select(activity)
                    buffer.append(' ')
                    updatePreview()
                }),
                Triple(slashOrTilde, 0.8f, false to {
                    XmbSound.select(activity)
                    buffer.append(slashOrTilde)
                    updatePreview()
                }),
                Triple(colonOrDot, 0.9f, false to {
                    XmbSound.select(activity)
                    buffer.append(colonOrDot)
                    updatePreview()
                }),
                Triple("Colar", 1.1f, false to {
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString()
                    if (!clip.isNullOrEmpty()) {
                        XmbSound.select(activity)
                        buffer.append(clip)
                        updatePreview()
                    } else {
                        XmbSound.back(activity)
                    }
                }),
                Triple("Limpar", 1.1f, false to {
                    XmbSound.back(activity)
                    buffer.clear()
                    updatePreview()
                }),
                Triple("Cancelar", 1.2f, false to {
                    XmbSound.back(activity)
                    dialog.dismiss()
                }),
                Triple("Concluir", 1.3f, true to {
                    XmbSound.select(activity)
                    val result = buffer.toString()
                    dialog.dismiss()
                    onConfirm(result)
                })
            )

            actions.forEachIndexed { idx, (label, weight, spec) ->
                val (isAccent, action) = spec
                val btn = makeKeyView(label, accent = isAccent, special = !isAccent, onPress = action)
                if (focusKeyLabel == label) {
                    focusTarget = btn
                }
                actionRow.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
                    if (idx > 0) leftMargin = dp(4f)
                })
            }
            keysContainer.addView(actionRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6f)
            })

            focusTarget?.post { focusTarget?.requestFocus() }
        }

        updatePreview()
        rebuildKeys()

        val width = (activity.resources.displayMetrics.widthPixels * 0.90f).toInt()
            .coerceIn(dp(420f), dp(800f))
        dialog.setContentView(card, LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.68f)
            setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_BUTTON_B -> {
                        XmbSound.back(activity)
                        dialog.dismiss()
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_BUTTON_A -> {
                        dialog.currentFocus?.performClick()
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_BUTTON_X -> {
                        XmbSound.select(activity)
                        buffer.append(' ')
                        updatePreview()
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_BUTTON_Y -> {
                        XmbSound.back(activity)
                        if (buffer.isNotEmpty()) {
                            buffer.deleteCharAt(buffer.length - 1)
                            updatePreview()
                        }
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> {
                        XmbSound.select(activity)
                        page = (page + 1) % 3
                        rebuildKeys()
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_BUTTON_START -> {
                        XmbSound.select(activity)
                        val result = buffer.toString()
                        dialog.dismiss()
                        onConfirm(result)
                        return@setOnKeyListener true
                    }
                    else -> {
                        val ch = event.unicodeChar
                        if (ch >= 32 && ch != 127) {
                            buffer.append(ch.toChar())
                            updatePreview()
                            return@setOnKeyListener true
                        }
                    }
                }
            }
            false
        }
        dialog.show()
        return dialog
    }
}

/** Gamepad/D-pad navigation helper for XMB category/item screens and overlay menus. */
class XmbGamepadNavigator(
    private val context: Context,
    private val categoryBar: XmbCategoryBar? = null,
    private val itemList: XmbItemList,
    private val onCancel: (() -> Unit)? = null
) {
    private var lastAxisX = 0
    private var lastAxisY = 0

    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN)
            return false

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> moveItem(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> moveItem(1)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> moveCategory(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> moveCategory(1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                event.repeatCount == 0 && itemList.activateSelected()
            }
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y -> {
                event.repeatCount == 0 && itemList.longClickSelected()
            }
            KeyEvent.KEYCODE_BUTTON_B -> {
                if (event.repeatCount == 0 && onCancel != null) {
                    XmbSound.back(context)
                    onCancel.invoke()
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    fun isNavKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_BUTTON_L1,
        KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_A,
        KeyEvent.KEYCODE_BUTTON_B,
        KeyEvent.KEYCODE_BUTTON_X,
        KeyEvent.KEYCODE_BUTTON_Y,
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER -> true
        else -> false
    }

    fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val isJoystick = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (event.source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
        if (!isJoystick || event.action != MotionEvent.ACTION_MOVE)
            return false

        val threshold = 0.55f
        val xVal = nonZeroAxis(event, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_X)
        val yVal = nonZeroAxis(event, MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_Y)

        val dirX = when {
            xVal < -threshold -> -1
            xVal > threshold -> 1
            else -> 0
        }
        val dirY = when {
            yVal < -threshold -> -1
            yVal > threshold -> 1
            else -> 0
        }

        var handled = false
        if (dirX != lastAxisX) {
            lastAxisX = dirX
            if (dirX != 0)
                handled = moveCategory(dirX) || handled
        }
        if (dirY != lastAxisY) {
            lastAxisY = dirY
            if (dirY != 0)
                handled = moveItem(dirY) || handled
        }
        return handled
    }

    private fun nonZeroAxis(event: MotionEvent, primary: Int, secondary: Int): Float {
        val v1 = event.getAxisValue(primary)
        return if (abs(v1) > 0.2f) v1 else event.getAxisValue(secondary)
    }

    private fun moveCategory(delta: Int): Boolean {
        val bar = categoryBar ?: return false
        if (bar.visibility != View.VISIBLE || bar.categoryCount <= 1)
            return false
        val target = (bar.selectedIndex + delta).coerceIn(0, bar.categoryCount - 1)
        if (target != bar.selectedIndex) {
            bar.select(target, notify = true)
        }
        return true
    }

    private fun moveItem(delta: Int): Boolean {
        if (itemList.itemCount <= 0)
            return false
        val target = (itemList.selectedIndex + delta).coerceIn(0, itemList.itemCount - 1)
        if (target != itemList.selectedIndex) {
            itemList.setSelected(target, notify = true)
        }
        return true
    }
}

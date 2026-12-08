package com.example.chessassist

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class AssistService : Service() {
    private lateinit var wm: WindowManager
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vd: VirtualDisplay? = null
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var bg: Handler
    private var engine: Engine? = null
    private val rec = BoardRecognizer()

    private var frame: Rect? = null
    private var flipped = false
    private var whiteToMove = true
    @Volatile private var auto = false
    private var lastFen = ""
    private var lastShot: Bitmap? = null
    private var sw = 0
    private var sh = 0

    private lateinit var status: TextView
    private lateinit var arrow: ArrowView
    private lateinit var panel: View
    private var selectView: View? = null

    override fun onBind(i: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (projection != null || intent == null) return START_NOT_STICKY

        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("a", "Assist", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "a")
            .setContentTitle("Chess Assist работает")
            .setSmallIcon(android.R.drawable.ic_menu_view).build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)

        val t = HandlerThread("bg"); t.start(); bg = Handler(t.looper)

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(dm)
        sw = dm.widthPixels; sh = dm.heightPixels

        val code = intent.getIntExtra("code", 0)
        val data = intent.getParcelableExtra<Intent>("data") ?: return START_NOT_STICKY
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projection = mpm.getMediaProjection(code, data).also {
            it.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, ui)
        }
        reader = ImageReader.newInstance(sw, sh, PixelFormat.RGBA_8888, 2)
        vd = projection!!.createVirtualDisplay(
            "cap", sw, sh, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, bg
        )

        buildUi()
        bg.post {
            try { engine = Engine(applicationInfo.nativeLibraryDir); say("Готов. Задайте рамку.") }
            catch (e: Exception) { say("Нет libstockfish.so в jniLibs: ${e.message}") }
        }
        return START_NOT_STICKY
    }

    private fun overlayParams(touchable: Boolean, w: Int, h: Int): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun btn(t: String, f: (Button) -> Unit) = Button(this).apply {
        text = t; textSize = 11f; minWidth = 0; minimumWidth = 0; setPadding(10, 0, 10, 0)
        setOnClickListener { f(this) }
    }

    private fun buildUi() {
        arrow = ArrowView(this)
        wm.addView(arrow, overlayParams(false, sw, sh))

        status = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; text = "Запуск..." }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btn("Рамка") { pickFrame() })
            addView(btn("Учить") { learn() })
            addView(btn("Анализ") { bg.post { analyze(true) } })
            addView(btn("Авто") { b ->
                auto = !auto
                b.text = if (auto) "Авто ✓" else "Авто"
                if (auto) bg.post(loop)
            })
            addView(btn("Флип") { flipped = !flipped; lastFen = "" })
            addView(btn("Ход:Б") { b ->
                whiteToMove = !whiteToMove; lastFen = ""
                b.text = if (whiteToMove) "Ход:Б" else "Ход:Ч"
            })
            addView(btn("✕") { stopSelf() })
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            setPadding(12, 8, 12, 8)
            addView(row); addView(status)
        }
        wm.addView(panel, overlayParams(true, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT))
    }

    private fun say(t: String) { ui.post { status.text = t } }

    private fun pickFrame() {
        val v = SelectView(this) { r ->
            r.intersect(0, 0, sw, sh)
            frame = r
            lastFen = ""
            selectView?.let { wm.removeView(it) }
            selectView = null
            say("Рамка задана. Теперь «Учить» на начальной позиции.")
        }
        selectView = v
        wm.addView(v, overlayParams(true, sw, sh))
    }

    private fun learn() {
        val f = frame ?: return say("Сначала «Рамка»")
        bg.post {
            val b = captureBoard(f)
            val ok = b != null && try { rec.learn(b, flipped) } catch (e: Exception) { false }
            say(if (ok) "Выучено ✓" else "Не вышло: нужна начальная позиция и точная рамка")
        }
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!auto) return
            analyze(false)
            bg.postDelayed(this, 700)
        }
    }

    private fun analyze(force: Boolean) {
        val f = frame ?: return say("Сначала «Рамка»")
        val eng = engine ?: return say("Движок не запущен")
        val board = captureBoard(f) ?: return say("Нет кадра")
        val rows = try { rec.recognize(board, flipped) } catch (e: Exception) { null }
            ?: return say("Нажмите «Учить» на начальной позиции")
        val fen = Fen.build(rows, whiteToMove) ?: return say("Не вижу двух королей, проверьте рамку")
        if (fen == lastFen && !force) return
        lastFen = fen
        say("Думаю...")
        val r = eng.best(fen, 1000) ?: return say("Нет хода (мат/пат?)")
        ui.post { arrow.set(r.move, f, flipped); status.text = "${r.move}   ${r.eval}" }
    }

    /** Скрываем стрелку, чтобы она не попала в кадр, и вырезаем доску. */
    private fun captureBoard(f: Rect): Bitmap? {
        ui.post { arrow.visibility = View.INVISIBLE }
        Thread.sleep(250)
        val shot = grab() ?: lastShot
        ui.post { arrow.visibility = View.VISIBLE }
        lastShot = shot
        shot ?: return null
        val l = f.left.coerceIn(0, shot.width - 1)
        val t = f.top.coerceIn(0, shot.height - 1)
        val w = f.width().coerceAtMost(shot.width - l)
        val h = f.height().coerceAtMost(shot.height - t)
        if (w < 80 || h < 80) return null
        return Bitmap.createBitmap(shot, l, t, w, h)
    }

    private fun grab(): Bitmap? {
        val img = reader?.acquireLatestImage() ?: return null
        try {
            val p = img.planes[0]
            val bmp = Bitmap.createBitmap(p.rowStride / p.pixelStride, img.height, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(p.buffer)
            return bmp
        } finally { img.close() }
    }

    override fun onDestroy() {
        auto = false
        listOf<View?>(arrow, panel, selectView).forEach { v ->
            try { if (v != null) wm.removeView(v) } catch (_: Exception) {}
        }
        vd?.release(); reader?.close(); projection?.stop()
        engine?.close()
        super.onDestroy()
    }
}

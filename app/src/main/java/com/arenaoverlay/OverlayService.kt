package com.arenaoverlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/**
 * Foreground service that
 *  1. captures the screen about once a second (MediaProjection),
 *  2. reads the text on it (ML Kit) and matches it against the tier list,
 *  3. shows the HearthArena value of the three offered cards in a floating panel,
 *  4. counts the cards you pick (tap the value chip of the card you take).
 */
class OverlayService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "com.arenaoverlay.STOP"
        private const val TAG = "ArenaOverlay"
        private const val CHANNEL = "overlay"
        private const val SCAN_MS = 1000L

        /** Left part of the screen that holds the three draft cards (the rest is the deck list). */
        private const val DRAFT_AREA = 0.76f

        @Volatile
        var running = false
    }

    private lateinit var wm: WindowManager
    private lateinit var themed: Context
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    // capture
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var capW = 0
    private var capH = 0
    private var busy = false
    private var scanning = true

    // draft state
    private var scores: Map<String, CardScore> = emptyMap()
    @Volatile
    private var matcher = CardMatcher(emptyList())

    @Volatile
    private var textMatcher: TextMatcher? = null
    private var offer: List<String> = emptyList()
    private var pickedName: String? = null
    private var lastPartial: List<String> = emptyList()

    // views
    private var panel: LinearLayout? = null
    private lateinit var panelParams: WindowManager.LayoutParams
    private lateinit var summary: TextView
    private lateinit var pauseBtn: TextView
    private lateinit var chipRow: LinearLayout
    private lateinit var deckScroll: ScrollView
    private lateinit var deckList: LinearLayout
    private var searchView: View? = null
    private lateinit var debugView: TextView

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        themed = ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        if (projection != null) return START_NOT_STICKY // already running

        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = intent.getParcelableExtra(EXTRA_DATA)
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = if (data != null) mpm.getMediaProjection(code, data) else null
        if (mp == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, ui)
        projection = mp

        if (TierList.count() == 0) TierList.load(this)
        val prefs = getSharedPreferences(DeckStore.PREFS, Context.MODE_PRIVATE)
        val slug = prefs.getString("class", null) ?: TierList.CLASSES.keys.first()
        scores = TierList.forClass(slug)
        matcher = CardMatcher(scores.keys)
        val names = scores.keys.toSet()
        worker.execute { // rules texts for recognising cards by their description
            val texts = CardTexts.load(applicationContext, names)
            if (texts.isNotEmpty()) textMatcher = TextMatcher(texts)
        }

        DeckStore.load(this)
        buildPanel()
        DeckStore.onChange = { renderDeck() }
        renderChips()
        renderDeck()

        running = true
        ui.post(scanTick)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        DeckStore.onChange = null
        ui.removeCallbacksAndMessages(null)
        closeSearch()
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        runCatching { recognizer.close() }
        worker.shutdown()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Arena overlay", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Arena overlay is running")
            .setContentText("Tap to stop")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(stop)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    // ------------------------------------------------------------------ capture

    private fun screenSize(): Point {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            return Point(b.width(), b.height())
        }
        val p = Point()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealSize(p)
        return p
    }

    /** (Re)creates the capture surface; called every tick so rotation is followed. */
    private fun ensureCapture() {
        val mp = projection ?: return
        val s = screenSize()
        if (reader != null && s.x == capW && s.y == capH) return
        capW = s.x
        capH = s.y
        val dpi = resources.displayMetrics.densityDpi
        val fresh = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        val d = display
        if (d == null) {
            display = mp.createVirtualDisplay(
                "arena-overlay", capW, capH, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, fresh.surface, null, ui
            )
        } else {
            d.resize(capW, capH, dpi)
            d.surface = fresh.surface
        }
        reader?.close()
        reader = fresh
    }

    private val scanTick = object : Runnable {
        override fun run() {
            try {
                scanOnce()
            } catch (e: Exception) {
                Log.w(TAG, "scan failed", e)
            }
            if (running) ui.postDelayed(this, SCAN_MS)
        }
    }

    private fun scanOnce() {
        ensureCapture()
        val p = panel ?: return
        // No new frame means the screen has not changed since the last scan.
        val image = reader?.acquireLatestImage() ?: return
        val landscape = image.width > image.height // Hearthstone only runs in landscape
        if (!scanning || busy || searchView != null || !landscape) {
            image.close()
            return
        }
        val bmp = try {
            val plane = image.planes[0]
            val rowWidth = plane.rowStride / plane.pixelStride // may include padding
            val full = Bitmap.createBitmap(rowWidth, image.height, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(plane.buffer)
            val w = (image.width * DRAFT_AREA).toInt()
            val crop = Bitmap.createBitmap(full, 0, 0, w, image.height)
            if (crop !== full) full.recycle()
            crop
        } finally {
            image.close()
        }

        // Our own panel is on the screenshot too - ignore any text inside it.
        val loc = IntArray(2)
        p.getLocationOnScreen(loc)
        val m = dp(6)
        val exclude = Rect(loc[0] - m, loc[1] - m, loc[0] + p.width + m, loc[1] + p.height + m)
        val width = bmp.width

        busy = true
        worker.execute {
            try {
                val log = StringBuilder()
                var hits = read(bmp, exclude, log)
                if (groupByCard(hits, width).size < 3) {
                    // Second try on a black-and-white copy that keeps only the white
                    // lettering of the card names.
                    val sharp = whiteTextOnly(bmp)
                    try {
                        log.append("-- 2nd pass --\n")
                        hits = hits + read(sharp, exclude, log)
                    } finally {
                        sharp.recycle()
                    }
                }
                val names = groupByCard(hits, width)
                log.insert(0, "cards: $names\n")
                ui.post {
                    if (panel != null) debugView.text = log
                    onCardsSeen(names)
                }
            } catch (e: Exception) {
                Log.w(TAG, "text recognition failed", e)
            } finally {
                bmp.recycle()
                ui.post { busy = false }
            }
        }
    }

    /** Runs text recognition on [b] and returns every card it can identify. Worker thread. */
    private fun read(b: Bitmap, exclude: Rect, log: StringBuilder): List<Hit> {
        val text = Tasks.await(recognizer.process(InputImage.fromBitmap(b, 0)))
        val hits = ArrayList<Hit>()
        val tm = textMatcher
        for (block in text.textBlocks) {
            val bb = block.boundingBox ?: continue
            if (Rect.intersects(bb, exclude)) continue
            // 1. the rules text of the card (whole block)
            val byText = tm?.match(block.text)
            if (byText != null) {
                hits.add(Hit(byText.first, bb.centerX(), byText.second))
                log.append("T ").append(byText.first).append('\n')
            }
            // 2. the card name (line by line)
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val m = matcher.match(line.text)
                if (m != null) hits.add(Hit(m.first, box.centerX(), m.second))
                if (log.length < 1500) {
                    log.append(if (m != null) "N " else "  ").append(line.text.take(28))
                    if (m != null) log.append(" > ").append(m.first)
                    log.append('\n')
                }
            }
        }
        return hits
    }

    /** Copy of [b] where near-white pixels become black and everything else white. */
    private fun whiteTextOnly(b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val p = px[i]
            val bright = ((p shr 16) and 0xFF) > 185 && ((p shr 8) and 0xFF) > 185 &&
                (p and 0xFF) > 185
            px[i] = if (bright) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun onCardsSeen(names: List<String>) {
        if (panel == null || names.isEmpty() || names.size > 5) return
        if (names.size >= 3) {
            lastPartial = emptyList()
            showOffer(names.take(3))
            return
        }
        // One or two cards read: only trust it when two scans in a row agree and it is
        // not simply the current offer with a card hidden by an animation.
        if (names == lastPartial && !offer.containsAll(names)) showOffer(names)
        lastPartial = names
    }

    private fun showOffer(names: List<String>) {
        if (names == offer) return
        offer = names
        pickedName = null
        renderChips()
    }

    // ------------------------------------------------------------------ panel UI

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun label(s: String, size: Float, color: Int = Color.WHITE) = TextView(themed).apply {
        text = s
        textSize = size
        setTextColor(color)
    }

    private fun buildPanel() {
        val root = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xE6101418.toInt(), dp(10))
            setPadding(dp(6), dp(4), dp(6), dp(6))
        }

        // header: drag handle | deck counter | + | pause | close
        val header = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val handle = label("::  Arena", 13f, 0xFFB0BEC5.toInt()).apply {
            setPadding(dp(4), dp(6), dp(10), dp(6))
        }
        summary = label("", 13f).apply {
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener { toggleDeck() }
        }
        val add = headerButton("+") { openSearch() }
        pauseBtn = headerButton("||") {
            scanning = !scanning
            pauseBtn.text = if (scanning) "||" else ">"
        }
        val debug = headerButton("?") {
            debugView.visibility =
                if (debugView.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        val close = headerButton("x") { stopSelf() }
        header.addView(handle)
        header.addView(summary, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(add)
        header.addView(pauseBtn)
        header.addView(debug)
        header.addView(close)
        root.addView(header)

        chipRow = LinearLayout(themed).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(chipRow)

        // "?" shows what the text recognition read on the last scan
        debugView = label("", 9f, 0xFFB0BEC5.toInt()).apply {
            maxLines = 22
            visibility = View.GONE
        }
        root.addView(debugView)

        deckList = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL }
        deckScroll = ScrollView(themed).apply {
            addView(deckList)
            visibility = View.GONE
        }
        root.addView(
            deckScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190))
        )

        panelParams = WindowManager.LayoutParams(
            dp(340), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(40)
            y = dp(4)
        }

        handle.setOnTouchListener(object : View.OnTouchListener {
            var startX = 0
            var startY = 0
            var touchX = 0f
            var touchY = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = panelParams.x
                        startY = panelParams.y
                        touchX = e.rawX
                        touchY = e.rawY
                    }
                    MotionEvent.ACTION_MOVE -> {
                        panelParams.x = startX + (e.rawX - touchX).toInt()
                        panelParams.y = startY + (e.rawY - touchY).toInt()
                        panel?.let { wm.updateViewLayout(it, panelParams) }
                    }
                }
                return true
            }
        })

        wm.addView(root, panelParams)
        panel = root
    }

    private fun headerButton(s: String, onClick: () -> Unit) = label(s, 16f).apply {
        gravity = Gravity.CENTER
        minWidth = dp(36)
        setPadding(dp(8), dp(4), dp(8), dp(4))
        setOnClickListener { onClick() }
    }

    private fun toggleDeck() {
        deckScroll.visibility = if (deckScroll.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    /** The three value chips. Tapping one records that card as your pick. */
    private fun renderChips() {
        chipRow.removeAllViews()
        if (offer.isEmpty()) {
            chipRow.addView(
                label("Waiting for the draft screen...", 12f, 0xFF90A4AE.toInt()).apply {
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                }
            )
            return
        }
        val best = offer.mapNotNull { scores[it]?.score }.maxOrNull()
        val picked = pickedName
        for (name in offer) {
            val cs = scores[name]
            val isBest = cs != null && cs.score == best
            val chip = LinearLayout(themed).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = rounded(if (isBest) 0xFF2E7D32.toInt() else 0xFF37474F.toInt(), dp(8))
                setPadding(dp(4), dp(3), dp(4), dp(3))
                alpha = if (picked != null && picked != name) 0.4f else 1f
            }
            val value = (cs?.score?.toString() ?: "?") +
                (if (cs?.drops == true) " ↓" else "") +
                (if (picked == name) " ✓" else "")
            chip.addView(label(value, 18f).apply { gravity = Gravity.CENTER })
            chip.addView(label(name, 10f, 0xFFECEFF1.toInt()).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            chip.setOnClickListener {
                if (pickedName == null) {
                    pickedName = name
                    DeckStore.add(name) // triggers renderDeck through onChange
                    renderChips()
                }
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            chipRow.addView(chip, lp)
        }
    }

    /** Deck counter in the header plus the expandable card list. */
    private fun renderDeck() {
        if (panel == null) return
        val entries = DeckStore.entries()
        val total = DeckStore.total()
        var sum = 0
        var scored = 0
        for ((name, n) in entries) {
            val s = scores[name]?.score ?: continue
            sum += s * n
            scored += n
        }
        val avg = if (scored > 0) "  avg ${sum / scored}" else ""
        summary.text = "Deck $total/${DeckStore.SIZE}$avg  v"

        deckList.removeAllViews()
        for ((name, n) in entries) {
            val row = LinearLayout(themed).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                label("$n x  $name", 13f).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(label(scores[name]?.score?.toString() ?: "?", 13f, 0xFFA5D6A7.toInt()))
            row.addView(headerButton("-") { DeckStore.remove(name) })
            row.addView(headerButton("+") { DeckStore.add(name) })
            deckList.addView(row)
        }
        deckList.addView(
            label("Hold here to clear the deck (new draft)", 12f, 0xFFEF9A9A.toInt()).apply {
                setPadding(dp(4), dp(10), dp(4), dp(10))
                setOnLongClickListener {
                    DeckStore.clear()
                    true
                }
            }
        )
    }

    // ------------------------------------------------------------------ add a card by name

    private fun openSearch() {
        if (searchView != null) return
        val box = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xF2101418.toInt(), dp(10))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val input = EditText(themed).apply {
            hint = "Card name"
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF90A4AE.toInt())
        }
        val results = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL }
        box.addView(input)
        box.addView(results)
        box.addView(label("Close", 14f, 0xFFEF9A9A.toInt()).apply {
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnClickListener { closeSearch() }
        })

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                results.removeAllViews()
                val q = CardMatcher.norm(s?.toString() ?: "")
                if (q.length < 2) return
                val found = scores.keys
                    .filter { CardMatcher.norm(it).contains(q) }
                    .sortedBy { it.length }
                    .take(5)
                for (name in found) {
                    results.addView(
                        label("$name   ${scores[name]?.score ?: "?"}", 15f).apply {
                            setPadding(dp(4), dp(8), dp(4), dp(8))
                            setOnClickListener {
                                DeckStore.add(name)
                                closeSearch()
                            }
                        }
                    )
                }
            }
        })

        val lp = WindowManager.LayoutParams(
            dp(300), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, // focusable, so the keyboard works
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        }
        wm.addView(box, lp)
        searchView = box
        input.requestFocus()
        input.postDelayed({
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(input, 0)
        }, 150)
    }

    private fun closeSearch() {
        searchView?.let { runCatching { wm.removeView(it) } }
        searchView = null
    }
}

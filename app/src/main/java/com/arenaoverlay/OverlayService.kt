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
import android.graphics.drawable.Icon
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
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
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
    private var scanCount = 0
    private var quitting = false
    private var pixels: IntArray? = null // reused by whiteTextOnly (worker thread only)
    private var scanning = true

    // draft state
    private var scores: Map<String, CardScore> = emptyMap()
    @Volatile
    private var matcher = CardMatcher(emptyList())

    @Volatile
    private var textMatcher: TextMatcher? = null
    private var slots: List<String?> = listOf(null, null, null) // left, middle, right
    private var lastDetected: List<String> = emptyList()
    private var allNames: Set<String> = emptySet()
    private var slug = "" // class being drafted
    private var guess = ClassGuess(emptyMap())
    private var pickedSlot = -1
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
    private lateinit var classLabel: TextView

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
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
                if (!quitting) captureEndedBySystem()
                stopSelf()
            }
        }, ui)
        projection = mp

        if (TierList.count() == 0) TierList.load(this)
        val prefs = getSharedPreferences(DeckStore.PREFS, Context.MODE_PRIVATE)
        slug = prefs.getString("class", null) ?: TierList.CLASSES.keys.first()
        scores = TierList.forClass(slug)
        // Cards of every class are recognised; the class is then worked out from them.
        guess = ClassGuess(TierList.classSections())
        val names = TierList.allNames()
        allNames = names
        matcher = CardMatcher(names)
        worker.execute { // rules texts for recognising cards by their description
            val texts = CardTexts.load(applicationContext, names)
            if (texts.isNotEmpty()) textMatcher = TextMatcher(texts)
        }

        DeckStore.load(this)
        buildPanel()
        DeckStore.onChange = {
            if (DeckStore.total() == 0) guess.reset() // new draft
            renderDeck()
        }
        renderChips()
        renderDeck()

        running = true
        ui.post(scanTick)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        quitting = true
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

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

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
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(openAppIntent())
            .addAction(Notification.Action.Builder(null as Icon?, "Stop", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    /** Android ends screen capture when the phone is locked or sharing is stopped. */
    private fun captureEndedBySystem() {
        CrashLog.note(
            this,
            "Android ended the screen capture (phone locked, or sharing stopped from the " +
                "status bar). Press Start overlay again."
        )
        try {
            val n = Notification.Builder(this, CHANNEL)
                .setContentTitle("Arena overlay stopped")
                .setContentText("Screen capture ended. Tap to start it again.")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentIntent(openAppIntent())
                .setAutoCancel(true)
                .build()
            getSystemService(NotificationManager::class.java).notify(2, n)
        } catch (e: Exception) {
            Log.w(TAG, "could not post notification", e)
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
            val crop = Bitmap.createBitmap(full, 0, 0, image.width, image.height)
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
        val extraPasses = scanCount++ % 3 == 0
        worker.execute {
            try {
                val log = StringBuilder()
                var hits = read(bmp, exclude, width, true, log)
                var found = groupByCard(hits, width).size
                // Cards are missing: retry on black-and-white copies that keep only the
                // white lettering of the card names. Done when this looks like a draft
                // screen (something was found), otherwise only every third scan.
                if (found < 3 && (found > 0 || extraPasses)) {
                    for (threshold in intArrayOf(185, 140)) {
                        val sharp = whiteTextOnly(bmp, threshold)
                        try {
                            log.append("-- names only, white > ").append(threshold).append('\n')
                            hits = hits + read(sharp, exclude, width, false, log)
                        } finally {
                            sharp.recycle()
                        }
                        found = groupByCard(hits, width).size
                        if (found >= 3) break
                    }
                }
                val cards = groupHits(hits, width)
                log.insert(0, "cards: ${cards.map { it.name }}\n")
                ui.post {
                    if (panel != null) {
                        debugView.text = log
                        onCardsSeen(cards, width)
                    }
                }
            } catch (e: Throwable) { // includes OutOfMemoryError: skip this scan, keep running
                Log.w(TAG, "text recognition failed", e)
            } finally {
                bmp.recycle()
                ui.post { busy = false }
            }
        }
    }

    /**
     * Runs text recognition on [b] and returns every card it can identify. Worker thread.
     * [useText]: also identify cards by their rules text (not possible on the b/w copies).
     */
    private fun read(
        b: Bitmap, exclude: Rect, width: Int, useText: Boolean, log: StringBuilder
    ): List<Hit> {
        val text = Tasks.await(recognizer.process(InputImage.fromBitmap(b, 0)))
        val hits = ArrayList<Hit>()
        val tm = if (useText) textMatcher else null
        val all = ArrayList<Pair<Int, String>>() // every usable line: (centre x, text)
        for (block in text.textBlocks) {
            val blockLines = ArrayList<Pair<Int, String>>()
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                if (Rect.intersects(box, exclude)) continue // text of our own panel
                blockLines.add(box.centerX() to line.text)
                // the card name
                val m = matcher.match(line.text)
                if (m != null) hits.add(Hit(m.first, box.centerX(), m.second))
                if (log.length < 1800) {
                    log.append(if (m != null) "N " else "  ").append(line.text.take(26))
                    if (m != null) log.append(" > ").append(m.first)
                    log.append('\n')
                }
            }
            all.addAll(blockLines)
            // the rules text, block by block
            if (tm != null && blockLines.isNotEmpty()) {
                val m = tm.match(blockLines.joinToString("\n") { it.second })
                if (m != null) {
                    hits.add(Hit(m.first, blockLines.map { it.first }.average().toInt(), m.second))
                    log.append("T ").append(m.first).append('\n')
                }
            }
        }
        // the rules text again, this time everything that sits above each other pooled,
        // for descriptions that were split into several blocks
        if (tm != null) {
            for ((cx, pooled) in poolByColumn(all, width)) {
                val m = tm.match(pooled) ?: continue
                hits.add(Hit(m.first, cx, m.second))
                log.append("C ").append(m.first).append('\n')
            }
        }
        return hits
    }

    /** Copy of [b] where pixels brighter than [threshold] become black, the rest white. */
    private fun whiteTextOnly(b: Bitmap, threshold: Int): Bitmap {
        val w = b.width
        val h = b.height
        var px = pixels
        if (px == null || px.size != w * h) {
            px = IntArray(w * h)
            pixels = px
        }
        b.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val p = px[i]
            val bright = ((p shr 16) and 0xFF) > threshold && ((p shr 8) and 0xFF) > threshold &&
                (p and 0xFF) > threshold
            px[i] = if (bright) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun onCardsSeen(cards: List<Hit>, width: Int) {
        if (panel == null || cards.isEmpty() || cards.size > 5) return
        val names = cards.take(3).map { it.name }
        if (cards.size >= 3) {
            lastPartial = emptyList()
            applyDetected(names, slotsFor(cards, width))
            return
        }
        // One or two cards read: only trust it when two scans in a row agree and it is
        // not simply the current offer with a card hidden by an animation.
        if (names == lastPartial && !slots.filterNotNull().containsAll(names)) {
            applyDetected(names, slotsFor(cards, width))
        }
        lastPartial = names
    }

    /** New cards were read from the screen. Manual corrections of the same offer are kept. */
    private fun applyDetected(names: List<String>, fresh: List<String?>) {
        if (names == lastDetected) return
        lastDetected = names
        if (fresh.filterNotNull().toSet() == slots.filterNotNull().toSet()) return
        slots = fresh
        pickedSlot = -1
        updateClass(names)
        renderChips()
    }

    /** A slot was set by hand. */
    private fun setSlot(i: Int, name: String) {
        slots = slots.toMutableList().also { it[i] = name }
        updateClass(listOf(name))
        renderChips()
    }

    /** Switch to the class these cards belong to, if it is not the current one. */
    private fun updateClass(names: List<String>) {
        guess.see(names)
        val detected = guess.best() ?: return
        if (detected == slug) return
        slug = detected
        scores = TierList.forClass(slug)
        getSharedPreferences(DeckStore.PREFS, Context.MODE_PRIVATE)
            .edit().putString("class", slug).apply()
        renderDeck()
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

        // row 1: drag handle | deck counter (tap = open list)
        val header = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val handle = label("::", 15f, 0xFFB0BEC5.toInt()).apply {
            setPadding(dp(6), dp(6), dp(10), dp(6))
        }
        summary = label("", 13f).apply {
            setPadding(dp(4), dp(6), dp(4), dp(6))
            setOnClickListener { toggleDeck() }
        }
        header.addView(handle)
        header.addView(summary, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        // row 2: add card | pause | what was read | stop (tap twice)
        val buttons = LinearLayout(themed).apply { orientation = LinearLayout.HORIZONTAL }
        val add = headerButton("+") { openSearch(null) }
        pauseBtn = headerButton("||") {
            scanning = !scanning
            pauseBtn.text = if (scanning) "||" else ">"
        }
        val debug = headerButton("?") {
            debugView.visibility =
                if (debugView.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        var armed = false
        lateinit var close: TextView
        close = headerButton("x") {
            if (armed) {
                stopSelf()
            } else {
                armed = true
                close.text = "stop?"
                ui.postDelayed({
                    armed = false
                    close.text = "x"
                }, 3000)
            }
        }
        for (b in listOf(add, pauseBtn, debug, close)) {
            buttons.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(buttons)

        classLabel = label("", 11f, 0xFF90A4AE.toInt()).apply { setPadding(dp(4), 0, dp(4), dp(2)) }
        root.addView(classLabel)

        chipRow = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL }
        root.addView(chipRow)

        // "?" shows what the text recognition read on the last scan
        debugView = label("", 9f, 0xFFB0BEC5.toInt()).apply {
            maxLines = 30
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
            dp(200), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END // top-right corner, away from the cards
            x = dp(8)
            y = dp(8)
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
                        panelParams.x = startX - (e.rawX - touchX).toInt() // x counts from the right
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

    /**
     * The three card slots (left, middle, right card). Tap a row to record that card as
     * your pick; tap "edit" to type the card name yourself.
     */
    private fun renderChips() {
        chipRow.removeAllViews()
        classLabel.text = TierList.CLASSES[slug] ?: slug
        val best = slots.mapNotNull { n -> n?.let { scores[it]?.score } }.maxOrNull()
        for (i in 0..2) {
            val name = slots[i]
            val cs = name?.let { scores[it] }
            val isBest = cs != null && cs.score == best
            val row = LinearLayout(themed).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(if (isBest) 0xFF2E7D32.toInt() else 0xFF37474F.toInt(), dp(8))
                setPadding(dp(6), dp(2), dp(2), dp(2))
                alpha = if (pickedSlot >= 0 && pickedSlot != i) 0.45f else 1f
            }
            val value = when {
                name == null -> "-"
                cs == null -> "?"
                else -> cs.score.toString() + (if (cs.drops) "\u2193" else "")
            } + (if (pickedSlot == i) "\u2713" else "")
            row.addView(label(value, 18f).apply { minWidth = dp(44) })
            row.addView(
                label(name ?: "not read", 12f, if (name == null) 0xFF90A4AE.toInt() else 0xFFECEFF1.toInt())
                    .apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(label("edit", 11f, 0xFFFFE082.toInt()).apply {
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener { openSearch(i) }
            })
            row.setOnClickListener {
                if (name != null && pickedSlot < 0) {
                    pickedSlot = i
                    DeckStore.add(name) // triggers renderDeck through onChange
                    renderChips()
                }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            chipRow.addView(row, lp)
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
        summary.text = "$total/${DeckStore.SIZE}$avg  v"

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

    /**
     * Small window with a text field and autocomplete. [slot] 0..2 sets that card slot,
     * null adds the chosen card straight to the deck.
     */
    private fun openSearch(slot: Int?) {
        closeSearch()
        val box = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xF2101418.toInt(), dp(10))
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        val top = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val input = EditText(themed).apply {
            hint = if (slot == null) "Add card to deck" else
                "Card ${slot + 1} (" + listOf("left", "middle", "right")[slot] + ")"
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF90A4AE.toInt())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            // keep the keyboard small in landscape so the suggestions stay visible
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_ACTION_DONE
        }
        top.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(headerButton("x") { closeSearch() })
        val results = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL }
        box.addView(top)
        box.addView(results)

        fun choose(name: String) {
            if (slot == null) DeckStore.add(name) else setSlot(slot, name)
            closeSearch()
        }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                results.removeAllViews()
                for (name in suggest(s?.toString() ?: "", allNames, 4)) {
                    results.addView(
                        label("${scores[name]?.score ?: "?"}   $name", 15f).apply {
                            setPadding(dp(6), dp(7), dp(6), dp(7))
                            setOnClickListener { choose(name) }
                        }
                    )
                }
            }
        })
        // "Done" on the keyboard takes the first suggestion
        input.setOnEditorActionListener { v, _, _ ->
            suggest(v.text.toString(), allNames, 1).firstOrNull()?.let { choose(it) }
            true
        }

        val lp = WindowManager.LayoutParams(
            dp(340), WindowManager.LayoutParams.WRAP_CONTENT,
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
            imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    private fun closeSearch() {
        searchView?.let { runCatching { wm.removeView(it) } }
        searchView = null
    }
}

package com.arenaoverlay

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {

    private companion object {
        const val REQ_CAPTURE = 1
        const val REQ_NOTIFY = 2
    }

    private lateinit var status: TextView
    private lateinit var spinner: Spinner
    private val slugs = TierList.CLASSES.keys.toList()
    private val prefs by lazy { getSharedPreferences(DeckStore.PREFS, Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        root.addView(text("Class (switches by itself from the cards offered)", 16f))
        spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, TierList.CLASSES.values.toList()
        )
        spinner.setSelection(slugs.indexOf(selectedClass()).coerceAtLeast(0))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                prefs.edit().putString("class", slugs[pos]).apply()
                showStatus(null)
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        root.addView(spinner)

        status = text("", 14f)
        status.setPadding(0, pad, 0, pad)
        root.addView(status)

        root.addView(button("Update tier list from HearthArena") { refresh() })
        root.addView(button("Start overlay") { start() })
        root.addView(button("Stop overlay") {
            stopService(Intent(this, OverlayService::class.java))
        })
        root.addView(button("New draft (clear deck)") {
            DeckStore.clear()
            Toast.makeText(this, "Deck cleared", Toast.LENGTH_SHORT).show()
        })
        root.addView(
            text(
                "When Android asks, allow sharing the entire screen.\n" +
                    "The panel starts in the top-right corner; drag it by :: so it does not " +
                    "cover the cards. Tap the row of the card you pick to add it to the " +
                    "deck. Tap the counter to open the deck list. Buttons: + add a card by " +
                    "name, || pause scanning, ? show what was read, x (twice) stop.\n" +
                    "Android stops the overlay when the phone is locked.\n" +
                    "The class is detected from the offered cards and shown in the panel.\n" +
                    "The yellow number on each card = how many cards of your deck work with " +
                    "it (the app's own count, not part of the HearthArena value); tap it " +
                    "to list them.\n" +
                    "Re-draft after a loss: pick the 5 new cards as usual; the deck list " +
                    "then marks the lowest-valued cards to cut.\n" +
                    "\"game\" switches to the in-game deck list: tap a card when you draw " +
                    "it, hold to undo; cards read on screen are marked by themselves.",
                13f
            )
        )

        setContentView(ScrollView(this).apply { addView(root) })

        TierList.load(this)
        if (!OverlayService.running) DeckStore.load(this)
        showStatus(null)
        if (TierList.isStale()) refresh()
    }

    private fun selectedClass(): String = prefs.getString("class", slugs[0]) ?: slugs[0]

    override fun onResume() {
        super.onResume()
        showStatus(null) // permission may have changed while we were in Settings
    }

    private fun showStatus(error: String?) {
        val sb = StringBuilder()
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            "?"
        }
        sb.append("Arena Overlay $version\n")
        sb.append("Display over other apps: ")
            .append(if (Settings.canDrawOverlays(this)) "allowed" else "NOT allowed yet")
            .append("\n\n")
        CrashLog.read(this)?.let {
            sb.append("Why it last stopped:\n").append(it.take(900)).append("\n\n")
        }
        if (error != null) sb.append("Update failed: ").append(error).append("\n")
        if (TierList.count() == 0) {
            sb.append("No tier list loaded yet.")
        } else {
            val name = TierList.CLASSES[selectedClass()]
            sb.append("Tier list: ${TierList.count()} scores, ")
                .append("${TierList.countFor(selectedClass())} usable for $name.\n")
                .append(
                    if (TierList.updatedAt == 0L) "Copy bundled with the app"
                    else "Updated " +
                        DateFormat.getDateTimeInstance().format(Date(TierList.updatedAt))
                )
        }
        status.text = sb.toString()
    }

    private fun refresh() {
        status.text = "Downloading tier list..."
        val app = applicationContext
        Thread {
            val err = try {
                TierList.refresh(app)
                null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            runOnUiThread { showStatus(err) }
        }.start()
    }

    private fun start() {
        if (TierList.count() == 0) {
            Toast.makeText(this, "Load the tier list first", Toast.LENGTH_SHORT).show()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Find ARENA OVERLAY in this list (not Hearthstone), switch it on, " +
                    "go back and press Start again",
                Toast.LENGTH_LONG
            ).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("askedNotify", false)
        ) {
            prefs.edit().putBoolean("askedNotify", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            return
        }
        launchCapture()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == REQ_NOTIFY) launchCapture() // the overlay works with or without it
    }

    private fun launchCapture() {
        CrashLog.clear(this)
        stopService(Intent(this, OverlayService::class.java)) // restart cleanly if running
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        // Android 14+: ask for the whole screen directly, skipping the "share one app" picker
        // (the overlay needs the full screen, and games like Hearthstone are not offered there).
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, "Screen capture was not allowed", Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(this, OverlayService::class.java)
            .putExtra(OverlayService.EXTRA_CODE, resultCode)
            .putExtra(OverlayService.EXTRA_DATA, data)
        startForegroundService(i)
        Toast.makeText(this, "Overlay started - open Hearthstone", Toast.LENGTH_SHORT).show()
    }

    private fun text(s: String, size: Float) = TextView(this).apply {
        text = s
        textSize = size
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }
}

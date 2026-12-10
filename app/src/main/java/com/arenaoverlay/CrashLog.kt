package com.arenaoverlay

import android.content.Context
import android.util.Log
import java.io.File
import java.util.Date

/** Remembers why the app last stopped, so it can be shown on the main screen. */
object CrashLog {
    private const val FILE = "last_problem.txt"

    private class Handler(
        val app: Context,
        val previous: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            note(app, "Crash on thread ${t.name}\n" + Log.getStackTraceString(e))
            previous?.uncaughtException(t, e)
        }
    }

    fun install(ctx: Context) {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(ctx.applicationContext, current))
    }

    fun note(ctx: Context, message: String) {
        try {
            File(ctx.filesDir, FILE).writeText("${Date()}\n$message")
        } catch (ignored: Throwable) {
        }
    }

    fun read(ctx: Context): String? = try {
        File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText()
    } catch (e: Throwable) {
        null
    }

    fun clear(ctx: Context) {
        try {
            File(ctx.filesDir, FILE).delete()
        } catch (ignored: Throwable) {
        }
    }
}

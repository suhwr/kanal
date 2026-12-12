package com.suhwr.kuramanime

import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory

/**
 * Runs the site's player token script with stand-ins for the browser objects it touches and returns the
 * `authorization` value it passes to `$(...).load(url, data)` from `window.jLoadSecure`.
 */
object AuthScript {
    private const val PRELUDE = """
        var __auth = null;
        var window = {}; var document = {};
        var fetch = function () {};
        var setTimeout = function () {}; var setInterval = function () {};
        var ${'$'} = function () { return { load: function (u, d) { if (d) __auth = String(d.authorization); } }; };
    """

    private const val TIME_LIMIT_MS = 4_000L

    private val asyncFunction = Regex("""\basync\s+function\b""")

    private class TimeLimit : Error("script time limit")

    /** Stops a script that runs past [TIME_LIMIT_MS]; the obfuscated script can loop forever when it detects changes. */
    private object LimitedFactory : ContextFactory() {
        override fun makeContext(): Context = super.makeContext().apply {
            @Suppress("DEPRECATION")
            optimizationLevel = -1 // interpreted mode, needed on Android and for the instruction observer
            languageVersion = Context.VERSION_ES6
            instructionObserverThreshold = 10_000
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            val start = cx.getThreadLocal("start") as? Long ?: return
            if (System.currentTimeMillis() - start > TIME_LIMIT_MS) throw TimeLimit()
        }
    }

    /**
     * Rhino cannot parse `async function`. The script awaits nothing, so the functions behave the same as
     * plain ones and the keyword is dropped.
     */
    fun prepare(script: String): String = asyncFunction.replace(KuramanimeParser.untamper(script), "function")

    /** The token, or null when the script cannot run (Rhino missing, script changed, time limit hit). */
    fun authorization(script: String): String? = try {
        val cx = LimitedFactory.enterContext()
        try {
            cx.putThreadLocal("start", System.currentTimeMillis())
            val scope = cx.initSafeStandardObjects()
            cx.evaluateString(scope, PRELUDE + "\n" + prepare(script), "auth.js", 1, null)
            cx.evaluateString(scope, "window.jLoadSecure('.anime_vid_player', 'http://localhost', {}, null); __auth", "call.js", 1, null)
            (scope.get("__auth", scope) as? CharSequence)?.toString()?.takeIf { it.isNotBlank() && it != "undefined" && it != "null" }
        } finally {
            Context.exit()
        }
    } catch (e: Throwable) {
        null
    }
}

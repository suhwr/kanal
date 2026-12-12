package com.suhwr.kuramanime

import org.mozilla.javascript.Context

/**
 * Runs the site's player token script with stand-ins for the browser objects it touches and returns the
 * `authorization` value it passes to `$(...).load(url, data)` from `window.jLoadSecure`.
 */
object AuthScript {
    private const val PRELUDE = """
        var __auth = null;
        var window = {}; var document = {};
        var fetch = function () {};
        var ${'$'} = function () { return { load: function (u, d) { if (d) __auth = String(d.authorization); } }; };
    """

    fun authorization(script: String): String? {
        val cx = Context.enter()
        return try {
            @Suppress("DEPRECATION")
            cx.optimizationLevel = -1
            val scope = cx.initSafeStandardObjects()
            cx.evaluateString(scope, PRELUDE + "\n" + KuramanimeParser.untamper(script), "auth.js", 1, null)
            cx.evaluateString(scope, "window.jLoadSecure('.anime_vid_player', 'http://localhost', {}, null); __auth", "call.js", 1, null)
            (scope.get("__auth", scope) as? CharSequence)?.toString()?.takeIf { it.isNotBlank() && it != "undefined" && it != "null" }
        } finally {
            Context.exit()
        }
    }
}

package com.suhwr.dramaqu

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class DramaquPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(Dramaqu())
    }
}

package com.arabai.quranauto

import android.app.Application
import com.arabai.quranauto.data.AudioRepository
import com.arabai.quranauto.data.Prefs
import com.arabai.quranauto.data.QuranMeta
import com.arabai.quranauto.data.SelectionParser

/** Simple service locator shared by the activity and the playback service. */
object Graph {
    lateinit var meta: QuranMeta
        private set
    lateinit var parser: SelectionParser
        private set
    lateinit var audio: AudioRepository
        private set
    lateinit var prefs: Prefs
        private set
    lateinit var text: com.arabai.quranauto.data.QuranText
        private set
    lateinit var offline: com.arabai.quranauto.data.OfflineStore
        private set

    @Volatile private var ready = false

    @Synchronized
    fun init(app: android.content.Context) {
        if (ready) return
        val ctx = app.applicationContext
        meta = QuranMeta(ctx.assets.open("quran_meta.json").bufferedReader().use { it.readText() })
        parser = SelectionParser(meta)
        audio = AudioRepository(ctx) { s -> meta.surah(s).ayahCount }
        prefs = Prefs(ctx)
        text = com.arabai.quranauto.data.QuranText(
            ctx.assets.open("quran_text.txt").bufferedReader().use { it.readText() }, meta,
        )
        offline = com.arabai.quranauto.data.OfflineStore(ctx, prefs)
        ready = true
    }
}

class QuranApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
    }
}

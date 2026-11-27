package com.arabai.quranauto.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class SavedItem(val spec: String, val label: String)

/** User settings and saved ranges, shared by the phone UI and the Android Auto service. */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.getSharedPreferences("quran_auto", Context.MODE_PRIVATE)

    var reciterId: Int
        get() = AudioRepository.reciter(sp.getInt("reciter_id", AudioRepository.DEFAULT_RECITER_ID)).id
        set(v) = sp.edit().putInt("reciter_id", v).apply()

    val reciterName: String get() = AudioRepository.reciter(reciterId).arabicName

    /** Loop the current selection (verses, pages, juz…) until turned off. */
    var repeatOn: Boolean
        get() = sp.getBoolean("repeat_on", false)
        set(v) = sp.edit().putBoolean("repeat_on", v).apply()

    /** How many times each verse plays before moving on (1 = off, up to 5). */
    var verseRepeat: Int
        get() = sp.getInt("verse_repeat", 1).coerceIn(1, 5)
        set(v) = sp.edit().putInt("verse_repeat", v.coerceIn(1, 5)).apply()

    var lastSpec: String?
        get() = sp.getString("last_spec", null)
        set(v) = sp.edit().putString("last_spec", v).apply()

    var saved: List<SavedItem>
        get() {
            val raw = sp.getString("saved", null) ?: return DEFAULT_SAVED
            return runCatching {
                val a = JSONArray(raw)
                (0 until a.length()).map { a.getJSONObject(it) }
                    .map { SavedItem(it.getString("spec"), it.getString("label")) }
            }.getOrDefault(emptyList())
        }
        set(list) {
            val a = JSONArray()
            list.forEach { a.put(JSONObject().put("spec", it.spec).put("label", it.label)) }
            sp.edit().putString("saved", a.toString()).apply()
        }

    fun addSaved(item: SavedItem) {
        saved = listOf(item) + saved.filterNot { it.spec == item.spec }
    }

    fun removeSaved(spec: String) {
        saved = saved.filterNot { it.spec == spec }
    }

    companion object {
        /** Starter favourites so the Android Auto "Saved" tab isn't empty on first run. */
        val DEFAULT_SAVED = listOf(
            SavedItem("range:2:255-2:255", "آية الكرسي"),
            SavedItem("range:2:284-2:286", "خواتيم سورة البقرة"),
            SavedItem("surah:18", "سورة الكهف"),
            SavedItem("surah:67", "سورة الملك"),
            SavedItem("range:112:1-114:6", "المعوذات: الإخلاص والفلق والناس"),
        )
    }
}

package jp.urushihara.datagura

import android.content.Context
import jp.urushihara.datagura.core.JsonIO
import jp.urushihara.datagura.core.Settings
import org.json.JSONObject

/** 設定（手数料率・送料・目標利益率・在庫金額など）。JSON にして1つの値で持つ */
object Prefs {
    private const val FILE = "datagura"
    private const val KEY = "settings"

    fun load(c: Context): Settings {
        val s = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null) ?: return Settings()
        return try { JsonIO.settingsFromJson(JSONObject(s)) } catch (_: Exception) { Settings() }
    }

    fun save(c: Context, s: Settings) {
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, JsonIO.settingsToJson(s).toString()).apply()
    }
}

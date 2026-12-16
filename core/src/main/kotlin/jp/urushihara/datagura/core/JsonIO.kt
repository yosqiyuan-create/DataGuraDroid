package jp.urushihara.datagura.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * データ蔵の全データの書き出し・読み込み（M4・M2 へ移す時もこの形をそのまま使う）。
 * {
 *   "app": "datagura", "format": 1, "appVersion": "1.0.0", "exportedAt": "…",
 *   "settings": { "feeRate": 0.1, "shipping": 1000, "targetRate": 0.3, "budget": 1000000, … },
 *   "records": [ { "site", "word", "name", "price", "sold", "at"(ISO), "atMs", "itemId", "url", "cond", "mark", "source" } ]
 * }
 */
object JsonIO {
    const val FORMAT = 1

    fun export(records: List<Record>, settings: Settings, appVersion: String, now: Long = System.currentTimeMillis()): String {
        val arr = JSONArray()
        for (r in records.sortedWith(compareBy({ it.at }, { it.dedupKey }))) {
            arr.put(
                JSONObject()
                    .put("site", r.site).put("word", r.word).put("name", r.name).put("price", r.price).put("sold", r.sold)
                    .put("at", Instant.ofEpochMilli(r.at).toString()).put("atMs", r.at)
                    .put("itemId", r.itemId).put("url", r.url).put("cond", r.cond).put("mark", r.mark).put("source", r.source)
            )
        }
        val o = JSONObject()
            .put("app", "datagura").put("format", FORMAT).put("appVersion", appVersion)
            .put("exportedAt", Instant.ofEpochMilli(now).toString())
            .put("settings", settingsToJson(settings))
            .put("records", arr)
        return o.toString(1)
    }

    fun settingsToJson(s: Settings): JSONObject = JSONObject()
        .put("feeRate", s.feeRate).put("shipping", s.shipping).put("targetRate", s.targetRate)
        .put("budget", s.budget).put("highlightRate", s.highlightRate)
        .put("countGoneAsSold", s.countGoneAsSold).put("groupMode", s.groupMode.name)

    fun settingsFromJson(o: JSONObject?, base: Settings = Settings()): Settings {
        if (o == null) return base
        return Settings(
            feeRate = o.optDouble("feeRate", base.feeRate),
            shipping = o.optInt("shipping", base.shipping),
            targetRate = o.optDouble("targetRate", base.targetRate),
            budget = o.optLong("budget", base.budget),
            highlightRate = o.optDouble("highlightRate", base.highlightRate),
            countGoneAsSold = o.optBoolean("countGoneAsSold", base.countGoneAsSold),
            groupMode = runCatching { GroupMode.valueOf(o.optString("groupMode")) }.getOrDefault(base.groupMode),
        )
    }

    fun parseExport(obj: JSONObject, source: String): ImportResult {
        val fmt = obj.optInt("format", 1)
        if (fmt > FORMAT) throw ImportFormatException("新しい版のデータ蔵で書き出したファイルです（format $fmt。この版は $FORMAT まで）（$source）。アプリを更新してください。")
        val arr = obj.optJSONArray("records")
            ?: throw ImportFormatException("データ蔵の書き出しに records がありません（$source）。")
        val out = ArrayList<Record>()
        val errors = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            if (o == null) { errors += "records[$i]: オブジェクトではありません"; continue }
            val at = if (o.has("atMs")) o.optLong("atMs") else Importer.parseDate(o.optString("at"))
            if (at == null || !o.has("price")) { errors += "records[$i]: at か price がありません: $o"; continue }
            out += Record(
                site = o.optString("site"), word = o.optString("word"), name = o.optString("name"),
                price = o.optInt("price"), sold = o.optBoolean("sold"), at = at,
                itemId = o.optString("itemId"), url = o.optString("url"), cond = o.optString("cond"),
                mark = o.optString("mark"), source = o.optString("source").ifEmpty { source },
            )
        }
        return ImportResult("データ蔵書き出し(JSON)", out, errors, arr.length(), settingsFromJson(obj.optJSONObject("settings")))
    }
}

package jp.urushihara.datagura.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 形式が合わない時のエラー（message に全文。画面にそのまま出してコピーできるようにする） */
class ImportFormatException(message: String) : Exception(message)

class ImportResult(
    val format: String,
    val records: List<Record>,
    /** 読めなかった行（行番号と理由と行の中身）。全文をログに出す */
    val errors: List<String>,
    val lines: Int,
    /** データ蔵の JSON に入っていた設定（無ければ null） */
    val settings: Settings? = null,
)

/**
 * 取り込み。次の3つを中身から見分ける。
 *  1. メルコレドロイドの収集結果 collect_日時.tsv（タブ区切り、1件1行）
 *     商品名, 値段, 売り切れ(通常/販売中/売り切れ/落札/オークション…), サイト, 検索ワード, 日時(yyyy-MM-dd HH:mm),
 *     区分, 高い値段, 在庫, 商品ID   （後ろ4列は v1.2.17 から。無くても読める）
 *  2. メルコレの「データを書き出す」JSON（app: "mercolle"）
 *  3. データ蔵の書き出し JSON（app: "datagura"）
 */
object Importer {
    val ZONE: ZoneId = ZoneId.of("Asia/Tokyo")

    const val TSV_FORMAT_HELP =
        "読める形式:\n" +
            "・メルコレドロイドの収集結果（collect_日時.tsv）：1件1行・タブ区切り\n" +
            "  商品名<TAB>値段<TAB>売り切れ<TAB>サイト<TAB>検索ワード<TAB>日時(yyyy-MM-dd HH:mm)[<TAB>区分<TAB>高い値段<TAB>在庫<TAB>商品ID]\n" +
            "・メルコレの「データを書き出す」JSON（\"app\": \"mercolle\"）\n" +
            "・データ蔵の書き出し JSON（\"app\": \"datagura\"）"

    fun parse(raw: String, source: String): ImportResult {
        val text = raw.removePrefix("﻿")
        val t = text.trimStart()
        if (t.isEmpty()) throw ImportFormatException("取り込む中身が空です（$source）。\n\n$TSV_FORMAT_HELP")
        return if (t.startsWith("{") || t.startsWith("[")) parseJson(t, source) else parseTsv(text, source)
    }

    // ---------------- TSV（メルコレドロイド） ----------------

    private val DATE_FORMATS = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/M/d H:mm"),
    )

    fun parseDate(s: String): Long? {
        val v = s.trim()
        if (v.isEmpty()) return null
        if (v.all { it.isDigit() } && v.length >= 12) return v.toLongOrNull()
        for (f in DATE_FORMATS) {
            try { return LocalDateTime.parse(v, f).atZone(ZONE).toInstant().toEpochMilli() } catch (_: Exception) {}
        }
        try { return OffsetDateTime.parse(v).toInstant().toEpochMilli() } catch (_: Exception) {}
        try { return Instant.parse(v).toEpochMilli() } catch (_: Exception) {}
        try { return LocalDateTime.parse(v).atZone(ZONE).toInstant().toEpochMilli() } catch (_: Exception) {}
        return null
    }

    fun parsePrice(s: String): Int? {
        val d = s.replace(Regex("[,，¥￥円\\s]"), "")
        if (d.isEmpty() || !d.all { it.isDigit() } || d.length > 9) return null
        return d.toInt()
    }

    /** 売り切れ列：売り切れ・落札・SOLD を売れた物とする（通常・販売中・オークション等は販売中） */
    fun isSoldMark(mark: String): Boolean {
        val m = Text.norm(mark)
        return "売り切れ" in m || "売切" in m || "落札" in m || "sold" in m || "品切れ" in m || "販売終了" in m
    }

    private fun parseTsv(text: String, source: String): ImportResult {
        val lines = text.split('\n').map { it.removeSuffix("\r") }
        val out = ArrayList<Record>()
        val errors = ArrayList<String>()
        var nonBlank = 0
        lines.forEachIndexed { i, line ->
            if (line.isBlank()) return@forEachIndexed
            nonBlank++
            val c = line.split('\t')
            val no = i + 1
            if (c.size < 6) {
                errors += "${no}行目: 列が${c.size}個しかありません（6個以上必要。タブ区切りか確かめてください）: $line"
                return@forEachIndexed
            }
            val price = parsePrice(c[1])
            if (price == null) {
                // 見出し行は読み飛ばす
                if (nonBlank == 1 && (c[1].contains("値段") || c[0].contains("商品名"))) return@forEachIndexed
                errors += "${no}行目: 値段「${c[1]}」が数字ではありません: $line"
                return@forEachIndexed
            }
            val at = parseDate(c[5])
            if (at == null) {
                errors += "${no}行目: 日時「${c[5]}」が読めません（yyyy-MM-dd HH:mm の形）: $line"
                return@forEachIndexed
            }
            val name = c[0].trim()
            if (name.isEmpty()) { errors += "${no}行目: 商品名が空です: $line"; return@forEachIndexed }
            val id = c.getOrNull(9)?.trim().orEmpty()
            val url = c.firstOrNull { it.trim().startsWith("http") }?.trim().orEmpty()
            out += Record(
                site = c[3].trim(), word = c[4].trim(), name = name, price = price,
                sold = isSoldMark(c[2]), at = at,
                itemId = if (id.startsWith("http")) "" else id, url = url,
                cond = c.getOrNull(6)?.trim().orEmpty(), mark = c[2].trim(), source = source,
            )
        }
        if (out.isEmpty()) {
            val head = lines.filter { it.isNotBlank() }.take(3).joinToString("\n")
            throw ImportFormatException(
                "形式が合わないため、1件も取り込めませんでした（$source）。\n\n" +
                    "読めなかった行（${errors.size}行）:\n" + errors.take(50).joinToString("\n") +
                    (if (errors.size > 50) "\n…ほか${errors.size - 50}行" else "") +
                    "\n\nファイルの先頭:\n$head\n\n$TSV_FORMAT_HELP"
            )
        }
        return ImportResult("メルコレドロイド収集結果(TSV)", out, errors, nonBlank)
    }

    // ---------------- JSON ----------------

    private fun parseJson(t: String, source: String): ImportResult {
        val obj = try {
            if (t.startsWith("[")) JSONObject().put("app", "datagura").put("records", JSONArray(t)) else JSONObject(t)
        } catch (e: Exception) {
            throw ImportFormatException("JSON として読めませんでした（$source）: ${e.message}\n\n$TSV_FORMAT_HELP")
        }
        return when (obj.optString("app")) {
            "mercolle" -> parseMercolle(obj, source)
            "datagura" -> JsonIO.parseExport(obj, source)
            else -> throw ImportFormatException(
                "知らない JSON です（$source）。\"app\" が \"mercolle\" か \"datagura\" である必要があります（今は \"${obj.optString("app")}\"）。\n" +
                    "入っていた項目: ${obj.keys().asSequence().toList().joinToString(", ")}\n\n$TSV_FORMAT_HELP"
            )
        }
    }

    private val PLATFORM = mapOf(
        "mercari" to "メルカリ", "yfleamarket" to "ヤフーフリマ", "rakuma" to "ラクマ", "yauction" to "ヤフオク", "other" to "その他",
        "surugaya" to "駿河屋", "bookoff" to "ブックオフ", "hardoff" to "ハードオフ", "netoff" to "ネットオフ",
        "iosys" to "イオシス", "sofmap" to "ソフマップ中古", "geo" to "ゲオモバイル",
    )

    fun siteLabel(platform: String): String = PLATFORM[platform.ifEmpty { "mercari" }] ?: platform

    private fun parseMercolle(obj: JSONObject, source: String): ImportResult {
        val items = obj.optJSONArray("items")
            ?: throw ImportFormatException("メルコレの書き出しに items がありません（$source）。\n\n$TSV_FORMAT_HELP")
        val out = ArrayList<Record>()
        val errors = ArrayList<String>()
        for (i in 0 until items.length()) {
            val it = items.optJSONObject(i)
            if (it == null) { errors += "items[$i]: オブジェクトではありません"; continue }
            val name = it.optString("name").trim()
            val price = if (it.has("price")) it.optInt("price", -1) else -1
            val at = parseDate(it.optString("capturedAt"))
            when {
                price < 0 -> { errors += "items[$i]: price がありません: $it"; continue }
                at == null -> { errors += "items[$i]: capturedAt が読めません: $it"; continue }
            }
            // メルコレは同じ出品を listingId でまとめている
            val lid = it.optString("listingId").ifEmpty { it.optString("id") }
            out += Record(
                site = siteLabel(it.optString("platform")), word = it.optString("label").trim(),
                name = name.ifEmpty { "(商品名なし)" }, price = price, sold = it.optBoolean("sold"), at = at!!,
                itemId = if (lid.isEmpty()) "" else "mc:$lid", source = source,
                mark = if (it.optBoolean("sold")) "売り切れ" else "販売中",
            )
        }
        if (out.isEmpty() && items.length() > 0) {
            throw ImportFormatException("メルコレの書き出しから1件も読めませんでした（$source）。\n" + errors.take(50).joinToString("\n") + "\n\n$TSV_FORMAT_HELP")
        }
        return ImportResult("メルコレ書き出し(JSON)", out, errors, items.length())
    }
}

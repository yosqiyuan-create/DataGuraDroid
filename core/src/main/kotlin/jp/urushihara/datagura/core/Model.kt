package jp.urushihara.datagura.core

import java.text.Normalizer

/**
 * 1回の観測（ある日時にある商品が、ある値段で、販売中／売り切れで見えた）。
 * at はミリ秒（UTC）。重複の判定は分単位にそろえて行う（メルコレドロイドの TSV は分までのため）。
 */
data class Record(
    val site: String,
    val word: String,
    val name: String,
    val price: Int,
    val sold: Boolean,
    val at: Long,
    val itemId: String = "",
    val url: String = "",
    val cond: String = "",
    val mark: String = "",
    val source: String = "",
) {
    val atMinute: Long get() = Math.floorDiv(at, 60_000L) * 60_000L

    /** 同じ出品を表すキー。商品IDがあればサイト＋ID、無ければサイト＋検索ワード＋商品名＋値段。 */
    val identity: String
        get() = if (itemId.isNotBlank()) "id|${Text.norm(site)}|${itemId.trim()}"
        else "nm|${Text.norm(site)}|${Text.norm(word)}|${Text.norm(name)}|$price"

    /** 同じ商品の同じ日時（分）の記録は重複として数える */
    val dedupKey: String get() = "$identity|$atMinute"
}

enum class GroupMode(val label: String) { WORD("検索ワード"), MODEL("型番") }

data class Settings(
    val feeRate: Double = 0.10,
    val shipping: Int = 1000,
    val targetRate: Double = 0.30,
    val budget: Long = 1_000_000L,
    val highlightRate: Double = 0.30,
    /** 販売中だった物が後の収集で見えなくなった時も「売れた（消えた日）」として日数に入れる */
    val countGoneAsSold: Boolean = true,
    val groupMode: GroupMode = GroupMode.WORD,
)

object Text {
    private val SPACES = Regex("\\s+")

    /** 全角半角・大文字小文字・空白の違いを無くす */
    fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase().replace(SPACES, " ").trim()

    // 英字1〜6文字＋（-英字1〜3文字）＋（ハイフン）＋数字2〜6桁＋続き（GA-2100-1AJF、DW5600E、GW-M5610U など）
    private val MODEL = Regex("(?<![A-Z0-9])([A-Z]{1,6}(?:-[A-Z]{1,3})?-?[0-9]{2,6}[A-Z0-9]*(?:-[A-Z0-9]+)*)(?![A-Z0-9])")

    /** 商品名から型番らしい物を1つ取り出す。末尾の色・国内品番（-1JF 等）は外してまとめやすくする */
    fun modelOf(name: String): String? {
        val s = Normalizer.normalize(name, Normalizer.Form.NFKC).uppercase().replace('‐', '-').replace('−', '-')
        val m = MODEL.find(s) ?: return null
        var v = m.groupValues[1]
        // 「GA-2100-1AJF」→「GA-2100」：2つ目以降のハイフンの後ろ（色・品番の枝番）は外す
        val parts = v.split('-')
        if (parts.size >= 3 || (parts.size == 2 && parts[0].any { it.isDigit() })) v = parts.take(if (parts[0].any { it.isDigit() }) 1 else 2).joinToString("-")
        return v
    }
}

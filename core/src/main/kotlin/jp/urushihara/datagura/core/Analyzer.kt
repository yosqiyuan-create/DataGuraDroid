package jp.urushihara.datagura.core

import java.time.Instant
import java.time.LocalDate
import kotlin.math.floor
import kotlin.math.max

const val DAY_MS = 86_400_000L

/** 1つの出品（同じ identity の観測をまとめた物） */
class Listing(val identity: String, val obs: List<Record>) {
    val first: Record get() = obs.first()
    val last: Record get() = obs.last()
    val site: String get() = first.site
    val word: String get() = first.word
    val name: String get() = last.name
    /** 販売中で最初に見えた時 */
    val firstOnSale: Long? = obs.firstOrNull { !it.sold }?.at
    /** 売り切れで最初に見えた観測 */
    val firstSold: Record? = obs.firstOrNull { it.sold }
    val isSold: Boolean get() = firstSold != null
    /** 売り切れより前に販売中で見えていた＝売れた日まで追えた */
    val soldAfterOnSale: Boolean get() = firstSold != null && firstOnSale != null && firstOnSale < firstSold.at
    /** 販売中だった物が後の収集で見えなくなった時の、その収集の時刻（Analyzer が決める） */
    var goneAt: Long? = null
}

/** 外した値段（外れ値） */
data class Outlier(val name: String, val price: Int, val site: String, val at: Long, val reason: String)

data class GroupStat(
    val key: String,
    val label: String,
    val records: Int,
    val listings: Int,
    /** 売れた件数（外れ値も含む出品の数） */
    val soldCount: Int,
    val avgSold: Double?,
    val medianSold: Double?,
    val outliers: List<Outlier>,
    val onSaleCount: Int,
    val minOnSale: Int?,
    /** 売れるまでの日数に使った件数（売り切れで確認した件数＋見えなくなった件数） */
    val daysSamples: Int,
    val soldTracked: Int,
    val goneTracked: Int,
    val avgDays: Double?,
    /** まだ売れていない（販売中で追っている）件数。日数には入れない */
    val unsoldWaiting: Int,
    val ceiling: Int?,
    val profitRate: Double,
    /** 月の回転利益率 = 利益率 ÷ 売れるまでの日数 × 30 */
    val monthlyRate: Double?,
    /** 参考：今の最安値で仕入れた時の月の回転利益率 */
    val rateAtLowest: Double?,
    /** 収集した期間（日。最低1） */
    val obsDays: Double,
    val firstAt: Long,
    val lastAt: Long,
    val listingsDetail: List<Listing>,
)

object Analyzer {

    fun groupKey(l: Listing, mode: GroupMode): Pair<String, String> = when (mode) {
        GroupMode.WORD -> Text.norm(l.word).let { (if (it.isEmpty()) "(検索ワードなし)" else it) to l.word.ifBlank { "(検索ワードなし)" } }
        GroupMode.MODEL -> {
            val m = Text.modelOf(l.name) ?: l.obs.asSequence().mapNotNull { Text.modelOf(it.name) }.firstOrNull()
            if (m != null) m to m else ("型番なし|" + Text.norm(l.word)) to ("型番なし：" + l.word.ifBlank { "-" })
        }
    }

    fun listings(records: List<Record>): List<Listing> =
        records.groupBy { it.identity }.map { (k, v) -> Listing(k, v.sortedBy { it.at }) }

    private fun day(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(Importer.ZONE).toLocalDate()

    /**
     * 販売中で見えていた出品が、同じサイト＋検索ワードの後の日の収集で見えなくなった時、その収集の最初の時刻を goneAt にする。
     */
    fun markGone(all: List<Listing>, records: List<Record>) {
        // サイト＋検索ワードごとの「収集した日」とその日の最初の時刻
        val sessions = HashMap<String, java.util.TreeMap<LocalDate, Long>>()
        for (r in records) {
            val k = Text.norm(r.site) + "|" + Text.norm(r.word)
            val m = sessions.getOrPut(k) { java.util.TreeMap() }
            val d = day(r.at)
            val cur = m[d]
            if (cur == null || r.at < cur) m[d] = r.at
        }
        for (l in all) {
            l.goneAt = null
            if (l.isSold || l.firstOnSale == null) continue
            val m = sessions[Text.norm(l.site) + "|" + Text.norm(l.word)] ?: continue
            val next = m.higherEntry(day(l.last.at)) ?: continue
            l.goneAt = next.value
        }
    }

    fun mean(v: List<Double>): Double? = if (v.isEmpty()) null else v.sum() / v.size

    fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0
    }

    private fun quantile(s: List<Double>, q: Double): Double {
        val pos = (s.size - 1) * q
        val lo = floor(pos).toInt()
        val hi = minOf(lo + 1, s.size - 1)
        return s[lo] + (s[hi] - s[lo]) * (pos - lo)
    }

    /**
     * 外れ値：4件以上ある時、四分位の箱から 1.5 倍以上はみ出した値段（ただし中央値の ±20% 以内は外さない）。
     * 戻り値は (残した値段, 外した理由付きの値段)
     */
    fun splitOutliers(prices: List<Double>): Pair<List<Double>, List<Pair<Double, String>>> {
        if (prices.size < 4) return prices to emptyList()
        val s = prices.sorted()
        val q1 = quantile(s, 0.25)
        val q3 = quantile(s, 0.75)
        val iqr = q3 - q1
        val med = median(s)!!
        val lo = minOf(q1 - 1.5 * iqr, med * 0.8)
        val hi = max(q3 + 1.5 * iqr, med * 1.2)
        val keep = ArrayList<Double>()
        val out = ArrayList<Pair<Double, String>>()
        for (p in prices) when {
            p > hi -> out += p to "高すぎ（上限 ¥${"%,d".format(hi.toLong())}）"
            p < lo -> out += p to "安すぎ（下限 ¥${"%,d".format(lo.toLong())}）"
            else -> keep += p
        }
        return keep to out
    }

    /** 1日未満は1日として計算する */
    fun daysOf(from: Long, to: Long): Double = max((to - from).toDouble() / DAY_MS, 1.0)

    fun ceilingOf(avg: Double, s: Settings): Int {
        val v = (avg * (1 - s.feeRate) - s.shipping) / (1 + s.targetRate)
        return if (v <= 0) 0 else floor(v).toInt()
    }

    fun analyze(records: List<Record>, s: Settings): List<GroupStat> {
        val all = listings(records)
        if (s.countGoneAsSold) markGone(all, records) else all.forEach { it.goneAt = null }
        // サイト＋検索ワードごとの最後の収集日（販売中の件数はその日に見えている物だけ数える）
        val lastDay = HashMap<String, LocalDate>()
        for (r in records) {
            val k = Text.norm(r.site) + "|" + Text.norm(r.word)
            val d = day(r.at)
            if (lastDay[k]?.isBefore(d) != false) lastDay[k] = d
        }
        val groups = LinkedHashMap<String, Pair<String, MutableList<Listing>>>()
        for (l in all) {
            val (k, label) = groupKey(l, s.groupMode)
            groups.getOrPut(k) { label to ArrayList() }.second += l
        }
        val out = ArrayList<GroupStat>()
        for ((key, pair) in groups) {
            val (label, ls) = pair
            val obs = ls.flatMap { it.obs }
            val soldLs = ls.filter { it.isSold }
            val (keep, outl) = splitOutliers(soldLs.map { it.firstSold!!.price.toDouble() })
            // 外した値段を出品に戻して見せる
            val pool = soldLs.toMutableList()
            val outliers = outl.map { (p, why) ->
                val l = pool.first { it.firstSold!!.price.toDouble() == p }
                pool.remove(l)
                Outlier(l.firstSold!!.name, l.firstSold!!.price, l.site, l.firstSold!!.at, why)
            }
            val avg = mean(keep)
            val med = median(keep)
            val onSale = ls.filter { l ->
                !l.isSold && l.goneAt == null && day(l.last.at) == lastDay[Text.norm(l.site) + "|" + Text.norm(l.word)]
            }
            val minOnSale = onSale.minOfOrNull { it.last.price }
            val soldDays = ls.filter { it.soldAfterOnSale }.map { daysOf(it.firstOnSale!!, it.firstSold!!.at) }
            val goneDays = ls.filter { it.goneAt != null }.map { daysOf(it.firstOnSale!!, it.goneAt!!) }
            val days = soldDays + goneDays
            val avgDays = mean(days)
            val waiting = ls.count { !it.isSold && it.goneAt == null && it.firstOnSale != null }
            val ceiling = avg?.let { ceilingOf(it, s) }
            val monthly = if (avgDays != null && ceiling != null && ceiling > 0) s.targetRate / avgDays * 30 else null
            val atLowest = if (avg != null && avgDays != null && minOnSale != null && minOnSale > 0) {
                ((avg * (1 - s.feeRate) - s.shipping) - minOnSale) / minOnSale / avgDays * 30
            } else null
            val firstAt = obs.minOf { it.at }
            val lastAt = obs.maxOf { it.at }
            out += GroupStat(
                key = key, label = label, records = obs.size, listings = ls.size,
                soldCount = soldLs.size, avgSold = avg, medianSold = med, outliers = outliers,
                onSaleCount = onSale.size, minOnSale = minOnSale,
                daysSamples = days.size, soldTracked = soldDays.size, goneTracked = goneDays.size, avgDays = avgDays,
                unsoldWaiting = waiting, ceiling = ceiling, profitRate = s.targetRate, monthlyRate = monthly,
                rateAtLowest = atLowest, obsDays = max((lastAt - firstAt).toDouble() / DAY_MS, 1.0),
                firstAt = firstAt, lastAt = lastAt, listingsDetail = ls,
            )
        }
        // 順位は月の回転利益率の高い順（出ない物は後ろ。その中は売れた件数の多い順）
        return out.sortedWith(compareByDescending<GroupStat> { it.monthlyRate ?: -1.0 }.thenByDescending { it.soldCount }.thenBy { it.label })
    }
}

package jp.urushihara.datagura.core

import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

/** 表示用の書式と、結果をまとめた文章（全コピー・確認用） */
object Report {
    fun yen(v: Number?): String = if (v == null) "-" else "¥" + "%,d".format(v.toDouble().roundToLong())
    fun pct(v: Double?): String = if (v == null) "-" else "%.1f%%".format(v * 100)
    fun days(v: Double?): String = if (v == null) "-" else "%.1f日".format(v)
    private val DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    fun dt(at: Long): String = DT.format(Instant.ofEpochMilli(at).atZone(Importer.ZONE))

    fun projectionText(p: ProjectionResult): String =
        "在庫 ${yen(p.budget)} → 月の利益見込み ${yen(p.monthlyProfit)}" +
            "（根拠: 使った商品 ${p.products}件／候補 ${p.candidates}件、平均の売れるまでの日数 ${days(p.avgDays)}、" +
            "配分 ${yen(p.allocated)}、置き場の無い分 ${yen(p.unused)}）"

    fun text(stats: List<GroupStat>, p: ProjectionResult, s: Settings): String = buildString {
        append("設定: 手数料 ${pct(s.feeRate)} 送料 ${yen(s.shipping)} 目標利益率 ${pct(s.targetRate)} まとめ方 ${s.groupMode.label}\n")
        append(projectionText(p)).append('\n')
        stats.forEachIndexed { i, g ->
            append("${i + 1}. ${g.label} | 仕入れ上限 ${yen(g.ceiling)} | 売れるまで ${days(g.avgDays)}（${g.daysSamples}件: 売り切れ${g.soldTracked} 消えた${g.goneTracked}、未売れ${g.unsoldWaiting}件）")
            append(" | 月の回転利益率 ${pct(g.monthlyRate)} | 売れた ${g.soldCount}件 平均 ${yen(g.avgSold)} 中央値 ${yen(g.medianSold)} 外れ値 ${g.outliers.size}件")
            append(" | 販売中 ${g.onSaleCount}件 最安 ${yen(g.minOnSale)} | 最安で仕入れた時 ${pct(g.rateAtLowest)}\n")
        }
    }
}

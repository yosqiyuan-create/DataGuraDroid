package jp.urushihara.datagura.core

import kotlin.math.min

/** 在庫を配分した1商品分 */
data class Allocation(
    val label: String,
    val amount: Double,
    val capacity: Double,
    val monthlyRate: Double,
    val monthlyProfit: Double,
    val avgDays: Double,
    val monthlyUnits: Double,
    val ceiling: Int,
)

data class ProjectionResult(
    val budget: Long,
    val monthlyProfit: Double,
    val allocated: Double,
    val unused: Double,
    val products: Int,
    /** 配分額で重み付けした売れるまでの日数の平均 */
    val avgDays: Double?,
    val allocations: List<Allocation>,
    val candidates: Int,
)

/**
 * 在庫の見込み。
 *  1. 月の回転利益率が出ている商品を、率の高い順に並べる。
 *  2. 各商品に置ける在庫の上限（金額）＝ 月に売れる数 × 売れるまでの日数 ÷ 30 × 仕入れ上限。
 *     月に売れる数 ＝ 収集の間に売れた（見えなくなった）件数 ÷ 収集した日数 × 30。
 *  3. 在庫金額を率の高い順に上限まで割り当てる。
 *  4. 月の利益見込み ＝ Σ（割り当てた金額 × その商品の月の回転利益率）。
 */
object Projection {
    fun project(stats: List<GroupStat>, budget: Long): ProjectionResult {
        val cands = stats.filter { (it.monthlyRate ?: 0.0) > 0 && (it.ceiling ?: 0) > 0 && it.daysSamples > 0 && it.avgDays != null }
            .sortedByDescending { it.monthlyRate }
        var remaining = budget.toDouble()
        val allocs = ArrayList<Allocation>()
        for (g in cands) {
            if (remaining <= 0) break
            val units = g.daysSamples / g.obsDays * 30.0
            val cap = units * g.avgDays!! / 30.0 * g.ceiling!!
            val a = min(cap, remaining)
            if (a <= 0) continue
            remaining -= a
            allocs += Allocation(g.label, a, cap, g.monthlyRate!!, a * g.monthlyRate, g.avgDays, units, g.ceiling)
        }
        val allocated = allocs.sumOf { it.amount }
        val avgDays = if (allocated > 0) allocs.sumOf { it.amount * it.avgDays } / allocated else null
        return ProjectionResult(
            budget = budget, monthlyProfit = allocs.sumOf { it.monthlyProfit }, allocated = allocated,
            unused = budget - allocated, products = allocs.size, avgDays = avgDays, allocations = allocs, candidates = cands.size,
        )
    }
}

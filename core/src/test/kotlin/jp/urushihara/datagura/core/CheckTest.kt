package jp.urushihara.datagura.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 指示書の「確認方法」1〜4 を模型データで確かめる */
class CheckTest {
    private fun loaded(): MemoryStore {
        val st = MemoryStore()
        for ((i, d) in listOf(Fixtures.day1, Fixtures.day2, Fixtures.day3, Fixtures.day4).withIndex()) {
            st.addAll(Importer.parse(d, "collect_day${i + 1}.tsv").records)
        }
        return st
    }

    @Test fun check1_countsAndNoDuplicates() {
        val st = MemoryStore()
        val r = Importer.parse(Fixtures.day1, "collect_day1.tsv")
        assertEquals(50, r.records.size)
        assertEquals(0, r.errors.size)
        assertEquals(50 to 0, st.addAll(r.records))
        // 同じファイルをもう一度：増えない
        assertEquals(0 to 50, st.addAll(Importer.parse(Fixtures.day1, "collect_day1.tsv").records))
        assertEquals(50, st.size)
        // 日が違う記録は残す
        val (added, _) = st.addAll(Importer.parse(Fixtures.day2, "collect_day2.tsv").records)
        assertEquals(32, added)
        assertEquals(82, st.size)
    }

    @Test fun check2_gshockStats() {
        val stats = Analyzer.analyze(loaded().records, Settings())
        assertEquals(1, stats.size)
        val g = stats.single()
        println(Report.text(stats, Projection.project(stats, 1_000_000), Settings()))
        assertEquals("Gショック", g.label)
        // 売れた：最初からの売り切れ 20件 ＋ 販売中→売り切れ 6+4+2=12件
        assertEquals(32, g.soldCount)
        assertEquals(2, g.outliers.size) // ¥98,000 と ¥500
        assertNotNull(g.avgSold); assertNotNull(g.medianSold); assertNotNull(g.ceiling); assertNotNull(g.avgDays); assertNotNull(g.monthlyRate)
        // 売れるまでの日数：売り切れで確認 12件（1日×6, 2日×4, 3日×2）＋ 見えなくなった 3件（1日）
        assertEquals(12, g.soldTracked)
        assertEquals(3, g.goneTracked)
        assertEquals((6 * 1.0 + 4 * 2 + 2 * 3 + 3 * 1) / 15, g.avgDays!!, 0.02)
        // まだ売れていない：GA-2100 の残り15件＋新着5件
        assertEquals(20, g.unsoldWaiting)
        assertEquals(20, g.onSaleCount)
        // 仕入れ上限 = (平均 × 0.9 − 1000) ÷ 1.3
        assertEquals(((g.avgSold!! * 0.9 - 1000) / 1.3).toInt(), g.ceiling)
        assertEquals(0.30 / g.avgDays!! * 30, g.monthlyRate!!, 1e-9)
    }

    @Test fun check3_projection() {
        val stats = Analyzer.analyze(loaded().records, Settings())
        val p = Projection.project(stats, 1_000_000)
        assertTrue(p.monthlyProfit > 0)
        assertEquals(1, p.products)
        assertTrue(p.allocated <= 1_000_000.0)
        assertNotNull(p.avgDays)
    }

    @Test fun check4_jsonRoundTrip() {
        val st = loaded()
        val s = Settings(feeRate = 0.1, shipping = 1000, targetRate = 0.3)
        val before = Report.text(Analyzer.analyze(st.records, s), Projection.project(Analyzer.analyze(st.records, s), s.budget), s)
        val json = JsonIO.export(st.records, s, "1.0.0")
        st.clear()
        assertEquals(0, st.size)
        val r = Importer.parse(json, "datagura.json")
        st.addAll(r.records)
        assertEquals(s, r.settings)
        val after = Report.text(Analyzer.analyze(st.records, s), Projection.project(Analyzer.analyze(st.records, s), s.budget), s)
        assertEquals(before, after)
        // もう一度取り込んでも増えない
        assertEquals(0, st.addAll(Importer.parse(json, "datagura.json").records).first)
    }

    @Test fun wrongFormatGivesFullError() {
        val e = assertFailsWith<ImportFormatException> { Importer.parse("a,b,c\n1,2,3\n", "bad.csv") }
        assertTrue(e.message!!.contains("1行目"))
        assertTrue(e.message!!.contains("読める形式"))
        val e2 = assertFailsWith<ImportFormatException> { Importer.parse("{\"app\":\"x\"}", "x.json") }
        assertTrue(e2.message!!.contains("知らない JSON"))
    }

    @Test fun mercolleJson() {
        val j = """{"app":"mercolle","format":1,"captures":[],"items":[
          {"id":"a1","name":"G-SHOCK GA-2100","price":9800,"sold":false,"capturedAt":"2026-12-01T01:00:00.000Z","label":"Gショック","platform":"mercari","listingId":"a1"},
          {"id":"b1","name":"G-SHOCK GA-2100","price":9800,"sold":true,"capturedAt":"2026-12-03T01:00:00.000Z","label":"Gショック","platform":"mercari","listingId":"a1"}]}"""
        val r = Importer.parse(j, "mercolle.json")
        assertEquals(2, r.records.size)
        val g = Analyzer.analyze(r.records, Settings()).single()
        assertEquals(1, g.soldTracked)
        assertEquals(2.0, g.avgDays!!, 1e-9)
    }

    @Test fun sameIdSameTimeIsDuplicate() {
        val a = Fixtures.line("商品A", 1000, "販売中", "2026-12-01 10:00", site = "駿河屋", id = "12345")
        val b = Fixtures.line("商品A 名前違い", 1100, "販売中", "2026-12-01 10:00", site = "駿河屋", id = "12345")
        val c = Fixtures.line("商品A", 1000, "販売中", "2026-12-02 10:00", site = "駿河屋", id = "12345")
        val st = MemoryStore()
        assertEquals(2 to 1, st.addAll(Importer.parse("$a\n$b\n$c\n", "t.tsv").records))
    }

    @Test fun modelGrouping() {
        assertEquals("GA-2100", Text.modelOf("CASIO G-SHOCK GA-2100-1AJF 美品"))
        assertEquals("DW-5600E", Text.modelOf("G-SHOCK DW-5600E-1 売れた"))
        assertEquals("GW-M5610U", Text.modelOf("ＧＷ－Ｍ５６１０Ｕ"))
        val stats = Analyzer.analyze(loaded().records, Settings(groupMode = GroupMode.MODEL))
        assertTrue(stats.any { it.label == "GA-2100" })
        assertTrue(stats.any { it.label == "DW-5600E" })
    }
}

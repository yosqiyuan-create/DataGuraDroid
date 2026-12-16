package jp.urushihara.datagura.core

/**
 * 確認用の模型データ：メルコレドロイドの collect_日時.tsv と同じ形で、「Gショック」を4日間集めた想定。
 *  1日目：販売中 30件＋売り切れ 20件（うち外れ値 ¥98,000 と ¥500）
 *  2日目：1日目の販売中のうち 6件が売り切れ、3件が見えなくなる。新しく販売中 5件
 *  3日目：さらに 4件売り切れ
 *  4日目：さらに 2件売り切れ
 */
object Fixtures {
    fun line(name: String, price: Int, mark: String, at: String, word: String = "Gショック", site: String = "メルカリ", id: String = "") =
        "$name\t$price\t$mark\t$site\t$word\t$at\t\t\t\t$id"

    val day1 = buildString {
        for (i in 0 until 30) append(line("CASIO G-SHOCK GA-2100-${i}AJF 販売$i", 9000 + i * 100, "販売中", "2026-12-01 10:${"%02d".format(i)}")).append('\n')
        for (i in 0 until 18) append(line("G-SHOCK DW-5600E-1 売れた$i", 10000 + (i % 6) * 500, "売り切れ", "2026-12-01 11:${"%02d".format(i)}")).append('\n')
        append(line("G-SHOCK MRG-B5000 限定", 98000, "売り切れ", "2026-12-01 11:30")).append('\n')
        append(line("G-SHOCK ジャンク ベルトのみ", 500, "売り切れ", "2026-12-01 11:31")).append('\n')
    }

    /** 2日目：0..5 は売り切れ、6..8 は見えない、9..29 は販売中のまま、新規 5件 */
    val day2 = buildString {
        for (i in 0 until 30) {
            if (i in 6..8) continue
            val mark = if (i < 6) "売り切れ" else "販売中"
            append(line("CASIO G-SHOCK GA-2100-${i}AJF 販売$i", 9000 + i * 100, mark, "2026-12-02 10:${"%02d".format(i)}")).append('\n')
        }
        for (i in 0 until 5) append(line("G-SHOCK GW-M5610U 新着$i", 12000, "販売中", "2026-12-02 12:0$i")).append('\n')
    }

    val day3 = buildString {
        for (i in 9 until 30) {
            val mark = if (i < 13) "売り切れ" else "販売中"
            append(line("CASIO G-SHOCK GA-2100-${i}AJF 販売$i", 9000 + i * 100, mark, "2026-12-03 10:${"%02d".format(i)}")).append('\n')
        }
        for (i in 0 until 5) append(line("G-SHOCK GW-M5610U 新着$i", 12000, "販売中", "2026-12-03 12:0$i")).append('\n')
    }

    val day4 = buildString {
        for (i in 13 until 30) {
            val mark = if (i < 15) "売り切れ" else "販売中"
            append(line("CASIO G-SHOCK GA-2100-${i}AJF 販売$i", 9000 + i * 100, mark, "2026-12-04 10:${"%02d".format(i)}")).append('\n')
        }
        for (i in 0 until 5) append(line("G-SHOCK GW-M5610U 新着$i", 12000, "販売中", "2026-12-04 12:0$i")).append('\n')
    }
}

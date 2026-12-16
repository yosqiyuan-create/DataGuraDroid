package jp.urushihara.datagura

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import jp.urushihara.datagura.core.Analyzer
import jp.urushihara.datagura.core.GroupMode
import jp.urushihara.datagura.core.GroupStat
import jp.urushihara.datagura.core.ImportFormatException
import jp.urushihara.datagura.core.Importer
import jp.urushihara.datagura.core.JsonIO
import jp.urushihara.datagura.core.Projection
import jp.urushihara.datagura.core.ProjectionResult
import jp.urushihara.datagura.core.Record
import jp.urushihara.datagura.core.Report
import jp.urushihara.datagura.core.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private companion object {
        const val REQ_OPEN = 1
        const val REQ_EXPORT = 2
        const val GREEN = 0xFF1B5E20.toInt()
        const val HILITE_BG = 0xFFC8E6C9.toInt()
        const val HEAD_BG = 0xFFE0E0E0.toInt()
    }

    private lateinit var db: Db
    private var settings = Settings()
    private val bg = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val logLines = ArrayList<String>()
    private var stats: List<GroupStat> = emptyList()
    private var projection: ProjectionResult? = null
    private var records: List<Record> = emptyList()

    private lateinit var countText: TextView
    private lateinit var projText: TextView
    private lateinit var budgetEdit: EditText
    private lateinit var modeBtn: Button
    private lateinit var table: TableLayout
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView

    private val timeFmt get() = SimpleDateFormat("HH:mm:ss", Locale.JAPAN)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = Db(this)
        settings = Prefs.load(this)
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            // 落ちる前に全文を残す（次に開いた時にログへ出す）
            getSharedPreferences("datagura", MODE_PRIVATE).edit().putString("crash", Log.getStackTraceString(e)).commit()
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        setContentView(buildUi())
        getSharedPreferences("datagura", MODE_PRIVATE).getString("crash", null)?.let {
            log("前回、アプリが止まりました。エラーの全文:\n$it")
            getSharedPreferences("datagura", MODE_PRIVATE).edit().remove("crash").apply()
        }
        log("データ蔵 v${BuildConfig.VERSION_NAME} 起動")
        recompute(done = true)
        handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    // ---------------- 画面 ----------------

    private fun dp(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun text(s: String, sizeSp: Float = 14f, bold: Boolean = false, color: Int = Color.BLACK): TextView =
        TextView(this).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.WHITE)
        }

        // アプリ名＋by Urushihara＋版
        val title = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        title.addView(text("データ蔵", 24f, true, GREEN))
        title.addView(text("  by Urushihara  v${BuildConfig.VERSION_NAME}", 14f, false, Color.DKGRAY))
        root.addView(title)

        // 操作ボタン
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(button("ファイルから取り込み") { openFiles() })
        btns.addView(button("貼り付けて取り込み") { pasteDialog() })
        btns.addView(button("JSONで書き出し") { exportJson() })
        modeBtn = button("") { toggleMode() }
        btns.addView(modeBtn)
        btns.addView(button("設定") { settingsDialog() })
        root.addView(HorizontalScrollView(this).apply { addView(btns) })

        // 在庫金額と月の利益見込み
        val inv = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        inv.addView(text("在庫金額 ¥", 15f, true))
        budgetEdit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(settings.budget.toString())
            minEms = 7
            setSelectAllOnFocus(true)
        }
        inv.addView(budgetEdit)
        inv.addView(button("見込みを出す") { applyBudget() })
        root.addView(inv)
        projText = text("", 15f, true, GREEN)
        root.addView(projText)
        countText = text("", 12f, false, Color.DKGRAY)
        root.addView(countText)

        // 一覧（縦横にスクロール）
        table = TableLayout(this)
        val hs = HorizontalScrollView(this).apply { addView(table) }
        val vs = ScrollView(this).apply { addView(hs) }
        root.addView(vs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 3f))

        // ログとエラー（全文）
        val logHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        logHead.addView(text("ログ・エラー", 14f, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        logHead.addView(button("全コピー") { copy("データ蔵のログ", logLines.joinToString("\n")) })
        logHead.addView(button("結果をコピー") { copy("データ蔵の結果", resultText()) })
        root.addView(logHead)
        logText = text("", 12f).apply { setTextIsSelectable(true); typeface = Typeface.MONOSPACE }
        logScroll = ScrollView(this).apply {
            addView(logText)
            setBackgroundColor(0xFFF5F5F5.toInt())
        }
        root.addView(logScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.4f))
        updateModeButton()
        // Android 15 以降は画面の端まで描かれるので、上の帯・下のボタンの分だけ内側に寄せる
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(dp(12) + insets.systemWindowInsetLeft, dp(8) + insets.systemWindowInsetTop,
                dp(12) + insets.systemWindowInsetRight, dp(8) + insets.systemWindowInsetBottom)
            insets
        }
        return root
    }

    private fun updateModeButton() {
        modeBtn.text = "まとめ方: ${settings.groupMode.label}"
    }

    private fun cell(s: String, bold: Boolean = false, bgColor: Int? = null, color: Int = Color.BLACK, right: Boolean = false): TextView =
        text(s, 14f, bold, color).apply {
            setPadding(dp(8), dp(6), dp(8), dp(6))
            if (bgColor != null) setBackgroundColor(bgColor)
            gravity = if (right) Gravity.END else Gravity.START
        }

    private fun renderTable() {
        table.removeAllViews()
        val head = TableRow(this).apply { setBackgroundColor(HEAD_BG) }
        val labelHead = if (settings.groupMode == GroupMode.WORD) "検索ワード" else "型番"
        listOf("順位", labelHead, "仕入れ上限", "売れるまで", "月の回転利益率", "売れた平均", "中央値", "売れた", "販売中", "最安", "外れ値", "未売れ")
            .forEach { head.addView(cell(it, bold = true)) }
        table.addView(head)
        stats.forEachIndexed { i, g ->
            val hot = (g.monthlyRate ?: 0.0) >= settings.highlightRate
            val row = TableRow(this).apply {
                if (hot) setBackgroundColor(HILITE_BG) else if (i % 2 == 1) setBackgroundColor(0xFFFAFAFA.toInt())
                setOnClickListener { detailDialog(g) }
            }
            row.addView(cell("${i + 1}", right = true))
            row.addView(cell(g.label, bold = true))
            row.addView(cell(Report.yen(g.ceiling), bold = true, right = true))
            row.addView(cell(Report.days(g.avgDays) + if (g.daysSamples > 0) "（${g.daysSamples}件）" else "", right = true))
            row.addView(cell(Report.pct(g.monthlyRate), bold = hot, color = if (hot) GREEN else Color.BLACK, right = true).apply {
                if (hot) setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            })
            row.addView(cell(Report.yen(g.avgSold), right = true))
            row.addView(cell(Report.yen(g.medianSold), right = true))
            row.addView(cell("${g.soldCount}件", right = true))
            row.addView(cell("${g.onSaleCount}件", right = true))
            row.addView(cell(Report.yen(g.minOnSale), right = true))
            row.addView(cell(if (g.outliers.isEmpty()) "0" else "${g.outliers.size}件", right = true))
            row.addView(cell("${g.unsoldWaiting}件", right = true))
            table.addView(row)
        }
        if (stats.isEmpty()) table.addView(TableRow(this).apply { addView(cell("データがありません")) })
    }

    private fun renderSummary() {
        val p = projection
        projText.text = if (p == null) "" else Report.projectionText(p)
        val listings = stats.sumOf { it.listings }
        countText.text = "記録 ${records.size}件 ／ 出品 ${listings}件 ／ ${settings.groupMode.label} ${stats.size}件 ／ " +
            "手数料 ${Report.pct(settings.feeRate)} 送料 ${Report.yen(settings.shipping)} 目標利益率 ${Report.pct(settings.targetRate)}"
    }

    private fun resultText(): String {
        val p = projection ?: return ""
        return "データ蔵 v${BuildConfig.VERSION_NAME}\n" + Report.text(stats, p, settings)
    }

    // ---------------- ログ ----------------

    private fun log(msg: String) {
        val t = timeFmt.format(Date())
        val add = msg.split('\n').mapIndexed { i, l -> if (i == 0) "$t $l" else "    $l" }
        val run = Runnable {
            logLines += add
            while (logLines.size > 5000) logLines.removeAt(0)
            logText.text = logLines.joinToString("\n")
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else ui.post(run)
    }

    private fun logError(context: String, e: Throwable) {
        val body = if (e is ImportFormatException) e.message ?: e.toString() else Log.getStackTraceString(e)
        log("エラー（$context）:\n$body")
    }

    private fun copy(label: String, s: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, s))
        Toast.makeText(this, "コピーしました（${s.length}文字）", Toast.LENGTH_SHORT).show()
    }

    // ---------------- 計算 ----------------

    /** 保存したデータを読み直して解析し、一覧を描き直す。done=true なら最後に「終了」 */
    private fun recompute(done: Boolean) {
        val s = settings
        bg.execute {
            try {
                val rs = db.all()
                val st = Analyzer.analyze(rs, s)
                val pj = Projection.project(st, s.budget)
                ui.post {
                    records = rs; stats = st; projection = pj
                    renderTable(); renderSummary()
                    if (done) {
                        log("解析 記録${rs.size}件 → ${s.groupMode.label}${st.size}件。${Report.projectionText(pj)}")
                        log("終了")
                    }
                }
            } catch (e: Throwable) {
                logError("解析", e)
                if (done) log("終了")
            }
        }
    }

    private fun applyBudget() {
        val v = budgetEdit.text.toString().filter { it.isDigit() }.toLongOrNull()
        if (v == null) { log("エラー: 在庫金額が数字ではありません「${budgetEdit.text}」"); log("終了"); return }
        settings = settings.copy(budget = v)
        Prefs.save(this, settings)
        log("在庫金額 ${Report.yen(v)} で計算")
        recompute(done = true)
    }

    private fun toggleMode() {
        settings = settings.copy(groupMode = if (settings.groupMode == GroupMode.WORD) GroupMode.MODEL else GroupMode.WORD)
        Prefs.save(this, settings)
        updateModeButton()
        log("まとめ方を「${settings.groupMode.label}」に")
        recompute(done = true)
    }

    // ---------------- 取り込み ----------------

    private fun openFiles() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try { startActivityForResult(i, REQ_OPEN) } catch (e: Throwable) { logError("ファイル選択を開く", e); log("終了") }
    }

    private fun nameOf(uri: Uri): String = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment ?: uri.toString()
    } catch (_: Throwable) { uri.lastPathSegment ?: uri.toString() }

    private fun readText(uri: Uri): String =
        contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw IllegalStateException("ファイルを開けませんでした: $uri")

    /** 取り込みの本体（裏で動かす）。sources = (名前, 中身を読む関数) */
    private fun importAll(sources: List<Pair<String, () -> String>>) {
        log("取り込み開始 ${sources.size}件")
        bg.execute {
            var totalAdded = 0
            var totalDup = 0
            for ((name, read) in sources) {
                try {
                    val r = Importer.parse(read(), name)
                    val (added, dup) = db.insertAll(r.records)
                    totalAdded += added; totalDup += dup
                    log("「$name」 形式: ${r.format} 行${r.lines} 読めた${r.records.size}件 → 増えた${added}件 重複${dup}件" +
                        if (r.errors.isNotEmpty()) " 読めなかった${r.errors.size}件" else "")
                    val words = r.records.groupingBy { it.word.ifBlank { "(検索ワードなし)" } }.eachCount()
                    if (words.isNotEmpty()) log("  検索ワード別: " + words.entries.joinToString("、") { "${it.key} ${it.value}件" })
                    if (r.errors.isNotEmpty()) log("読めなかった行（全文）:\n" + r.errors.joinToString("\n"))
                    r.settings?.let { s ->
                        ui.post { settings = s; Prefs.save(this, s); budgetEdit.setText(s.budget.toString()); updateModeButton() }
                        log("  設定も読み込みました: 手数料 ${Report.pct(s.feeRate)} 送料 ${Report.yen(s.shipping)} 目標利益率 ${Report.pct(s.targetRate)} 在庫 ${Report.yen(s.budget)}")
                    }
                } catch (e: Throwable) {
                    logError("「$name」の取り込み", e)
                }
            }
            log("取り込み合計 増えた${totalAdded}件 重複${totalDup}件 保存済み${db.count()}件")
            ui.post { recompute(done = true) }
        }
    }

    private fun pasteDialog() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = try { cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty() } catch (_: Throwable) { "" }
        val edit = EditText(this).apply {
            setText(clip)
            minLines = 8
            maxLines = 14
            gravity = Gravity.TOP
            setHorizontallyScrolling(true)
            textSize = 12f
            hint = "メルコレドロイドの収集結果（全コピー）や JSON を貼り付け"
        }
        AlertDialog.Builder(this)
            .setTitle("貼り付けて取り込み")
            .setView(edit)
            .setPositiveButton("取り込む") { _, _ ->
                val t = edit.text.toString()
                importAll(listOf("貼り付け" to { t }))
            }
            .setNegativeButton("やめる", null)
            .show()
    }

    private fun handleShare(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
        if (uri != null) importAll(listOf(nameOf(uri) to { readText(uri) }))
        else i.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> importAll(listOf("共有された文字" to { t })) }
        i.action = null
    }

    // ---------------- 書き出し ----------------

    private fun exportJson() {
        val name = "datagura-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.JAPAN).format(Date()) + ".json"
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, name)
        }
        try { startActivityForResult(i, REQ_EXPORT) } catch (e: Throwable) { logError("書き出し先を選ぶ", e); log("終了") }
    }

    private fun writeExport(uri: Uri) {
        log("書き出し開始")
        val s = settings
        bg.execute {
            try {
                val rs = db.all()
                val json = JsonIO.export(rs, s, BuildConfig.VERSION_NAME)
                contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    ?: throw IllegalStateException("書き出し先を開けませんでした: $uri")
                log("書き出し ${rs.size}件 → ${nameOf(uri)}（${json.length}文字）")
            } catch (e: Throwable) {
                logError("書き出し", e)
            }
            log("終了")
        }
    }

    @Deprecated("Activity の結果受け取り")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            REQ_OPEN -> {
                val uris = ArrayList<Uri>()
                data.clipData?.let { c -> for (k in 0 until c.itemCount) uris += c.getItemAt(k).uri }
                if (uris.isEmpty()) data.data?.let { uris += it }
                importAll(uris.map { u -> nameOf(u) to { readText(u) } })
            }
            REQ_EXPORT -> data.data?.let { writeExport(it) }
        }
    }

    // ---------------- 詳しく・消す ----------------

    private fun detailDialog(g: GroupStat) {
        val sb = StringBuilder()
        sb.append("仕入れ上限 ${Report.yen(g.ceiling)}\n")
        sb.append("売れるまでの日数 ${Report.days(g.avgDays)}（${g.daysSamples}件：売り切れで確認 ${g.soldTracked}件、見えなくなった ${g.goneTracked}件）\n")
        sb.append("まだ売れていない ${g.unsoldWaiting}件（日数には入れていない）\n")
        sb.append("月の回転利益率 ${Report.pct(g.monthlyRate)}（利益率 ${Report.pct(g.profitRate)} ÷ ${Report.days(g.avgDays)} × 30）\n")
        sb.append("参考：今の最安 ${Report.yen(g.minOnSale)} で仕入れた時 ${Report.pct(g.rateAtLowest)}\n")
        sb.append("売れた ${g.soldCount}件 平均 ${Report.yen(g.avgSold)} 中央値 ${Report.yen(g.medianSold)}\n")
        sb.append("販売中 ${g.onSaleCount}件 最安 ${Report.yen(g.minOnSale)}\n")
        sb.append("記録 ${g.records}件 出品 ${g.listings}件 期間 ${Report.dt(g.firstAt)} 〜 ${Report.dt(g.lastAt)}\n")
        sb.append("\n平均から外した値段（${g.outliers.size}件）:\n")
        if (g.outliers.isEmpty()) sb.append("なし\n")
        g.outliers.forEach { sb.append("${Report.yen(it.price)} ${it.reason} ${it.site} ${Report.dt(it.at)} ${it.name}\n") }
        sb.append("\n売れた日まで追えた商品:\n")
        g.listingsDetail.filter { it.soldAfterOnSale || it.goneAt != null }.forEach { l ->
            val end = l.firstSold?.at ?: l.goneAt!!
            sb.append("${Report.days(Analyzer.daysOf(l.firstOnSale!!, end))} ${if (l.isSold) "売り切れ" else "見えなくなった"} ${Report.yen(l.last.price)} ${l.name}\n")
        }
        val body = text(sb.toString(), 13f).apply { setTextIsSelectable(true); setPadding(dp(16), dp(8), dp(16), dp(8)) }
        AlertDialog.Builder(this)
            .setTitle(g.label)
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("閉じる", null)
            .setNeutralButton("コピー") { _, _ -> copy(g.label, g.label + "\n" + sb) }
            .setNegativeButton("このデータを消す") { _, _ -> confirmDeleteGroup(g) }
            .show()
    }

    private fun confirmDeleteGroup(g: GroupStat) {
        val keys = g.listingsDetail.flatMap { l -> l.obs.map { it.dedupKey } }
        AlertDialog.Builder(this)
            .setTitle("データを消しますか？")
            .setMessage("「${g.label}」の記録 ${keys.size}件を端末から消します。元に戻せません。先に「JSONで書き出し」で控えを取っておくと安心です。")
            .setPositiveButton("消す") { _, _ ->
                bg.execute {
                    try { log("「${g.label}」の記録を ${db.deleteKeys(keys)}件 消しました") } catch (e: Throwable) { logError("消す", e) }
                    ui.post { recompute(done = true) }
                }
            }
            .setNegativeButton("やめる", null)
            .show()
    }

    private fun confirmDeleteAll() {
        val n = records.size
        AlertDialog.Builder(this)
            .setTitle("全データを消しますか？")
            .setMessage("保存している記録 ${n}件を全部消します。元に戻せません。先に「JSONで書き出し」で控えを取っておくと安心です。")
            .setPositiveButton("全部消す") { _, _ ->
                bg.execute {
                    try { log("全データ ${db.deleteAll()}件 を消しました") } catch (e: Throwable) { logError("全データを消す", e) }
                    ui.post { recompute(done = true) }
                }
            }
            .setNegativeButton("やめる", null)
            .show()
    }

    // ---------------- 設定 ----------------

    private fun settingsDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        fun field(label: String, value: String, decimal: Boolean): EditText {
            box.addView(text(label, 13f, true))
            return EditText(this).apply {
                setText(value)
                inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
                box.addView(this)
            }
        }
        fun num(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else d.toString()
        val fee = field("手数料率（%）", num(settings.feeRate * 100), true)
        val ship = field("送料（円）", settings.shipping.toString(), false)
        val target = field("目標利益率（%）", num(settings.targetRate * 100), true)
        val budget = field("在庫金額（円）", settings.budget.toString(), false)
        val hi = field("目立たせる月の回転利益率（%以上）", num(settings.highlightRate * 100), true)
        val gone = CheckBox(this).apply {
            text = "販売中だった物が次の日以降の収集で見えなくなった時も、その日を「売れた日」として日数に入れる"
            isChecked = settings.countGoneAsSold
        }
        box.addView(gone)
        box.addView(text(HELP, 12f, false, Color.DKGRAY).apply { setPadding(0, dp(12), 0, 0); setTextIsSelectable(true) })
        AlertDialog.Builder(this)
            .setTitle("設定")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("保存") { _, _ ->
                try {
                    settings = settings.copy(
                        feeRate = fee.text.toString().toDouble() / 100,
                        shipping = ship.text.toString().toInt(),
                        targetRate = target.text.toString().toDouble() / 100,
                        budget = budget.text.toString().toLong(),
                        highlightRate = hi.text.toString().toDouble() / 100,
                        countGoneAsSold = gone.isChecked,
                    )
                    Prefs.save(this, settings)
                    budgetEdit.setText(settings.budget.toString())
                    log("設定を保存: 手数料 ${Report.pct(settings.feeRate)} 送料 ${Report.yen(settings.shipping)} 目標利益率 ${Report.pct(settings.targetRate)} 在庫 ${Report.yen(settings.budget)} 見えなくなった物を数える ${if (settings.countGoneAsSold) "はい" else "いいえ"}")
                    recompute(done = true)
                } catch (e: Throwable) {
                    logError("設定の保存（数字を確かめてください）", e)
                    log("終了")
                }
            }
            .setNegativeButton("やめる", null)
            .setNeutralButton("全データを消す…") { _, _ -> confirmDeleteAll() }
            .show()
    }

    private val HELP = """
        【計算のしかた】
        ・まとめ方：検索ワードごと、または商品名から取り出した型番ごと（メイン画面のボタンで切り替え）。
        ・売れた値段の平均・中央値：売り切れで見えた出品ごとに1回だけ数える。四分位の箱から1.5倍以上はみ出した値段（中央値の±20%以内は残す）は外れ値として平均から外し、件数を表示（一覧の行を押すと中身が見られる）。4件未満の時は外さない。
        ・売れるまでの日数：販売中で最初に見えた日時から、売り切れで見えた日時（または見えなくなった収集の日時）までの平均。1日未満は1日として数える。まだ売れていない物は日数に入れず、件数だけ出す。
        ・仕入れ上限 ＝（売れた値段の平均 ×（1 − 手数料率）− 送料）÷（1 ＋ 目標利益率）
        ・月の回転利益率 ＝ 利益率（対仕入れ値。仕入れ上限で仕入れた時＝目標利益率）÷ 売れるまでの日数 × 30。順位はこの率の高い順。
        ・在庫の見込み：率の高い順に、各商品に置ける在庫（月に売れる数 × 売れるまでの日数 ÷ 30 × 仕入れ上限）まで在庫金額を割り当て、割り当てた金額 × 月の回転利益率 を足したもの。月に売れる数は、収集の間に売れた件数 ÷ 収集した日数 × 30。
        ・同じ商品（商品IDがあればサイト＋ID、無ければサイト＋検索ワード＋商品名＋値段）の同じ日時（分）の記録は重複として増やさない。日が違う記録は残す。
        """.trimIndent()
}

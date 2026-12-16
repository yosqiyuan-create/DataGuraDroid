package jp.urushihara.datagura

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import jp.urushihara.datagura.core.Record

/**
 * 端末の中の SQLite（datagura.db）。アプリを上書き更新してもこのファイルは残る。
 * 版を上げて表を変える時は onUpgrade で列を足すだけにし、データを消す処理は書かないこと。
 */
class Db(context: Context) : SQLiteOpenHelper(context, "datagura.db", null, VERSION) {
    companion object { const val VERSION = 1 }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE records (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                dkey TEXT NOT NULL UNIQUE,
                site TEXT NOT NULL, word TEXT NOT NULL, name TEXT NOT NULL,
                price INTEGER NOT NULL, sold INTEGER NOT NULL, at INTEGER NOT NULL,
                item_id TEXT NOT NULL DEFAULT '', url TEXT NOT NULL DEFAULT '',
                cond TEXT NOT NULL DEFAULT '', mark TEXT NOT NULL DEFAULT '', source TEXT NOT NULL DEFAULT '',
                imported_at INTEGER NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX records_word ON records(word)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 だけ。今後ここで列を足す（ALTER TABLE … ADD COLUMN）。既存データは消さない
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 古い版を入れ直してもデータは消さない（何もしない）
    }

    /** 戻り値：(増えた件数, 重複で増えなかった件数) */
    fun insertAll(rs: List<Record>): Pair<Int, Int> {
        val db = writableDatabase
        var added = 0
        var dup = 0
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (r in rs) {
                val v = ContentValues().apply {
                    put("dkey", r.dedupKey); put("site", r.site); put("word", r.word); put("name", r.name)
                    put("price", r.price); put("sold", if (r.sold) 1 else 0); put("at", r.at)
                    put("item_id", r.itemId); put("url", r.url); put("cond", r.cond); put("mark", r.mark); put("source", r.source)
                    put("imported_at", now)
                }
                if (db.insertWithOnConflict("records", null, v, SQLiteDatabase.CONFLICT_IGNORE) == -1L) dup++ else added++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return added to dup
    }

    fun all(): List<Record> {
        val out = ArrayList<Record>()
        readableDatabase.rawQuery(
            "SELECT site, word, name, price, sold, at, item_id, url, cond, mark, source FROM records ORDER BY at, id", null
        ).use { c ->
            while (c.moveToNext()) {
                out += Record(
                    site = c.getString(0), word = c.getString(1), name = c.getString(2), price = c.getInt(3),
                    sold = c.getInt(4) != 0, at = c.getLong(5), itemId = c.getString(6), url = c.getString(7),
                    cond = c.getString(8), mark = c.getString(9), source = c.getString(10),
                )
            }
        }
        return out
    }

    fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM records", null).use { it.moveToFirst(); it.getInt(0) }

    fun deleteAll(): Int = writableDatabase.delete("records", null, null)

    /** 指定した記録（重複判定のキー）だけ消す */
    fun deleteKeys(keys: Collection<String>): Int {
        val db = writableDatabase
        var n = 0
        db.beginTransaction()
        try {
            for (k in keys) n += db.delete("records", "dkey = ?", arrayOf(k))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return n
    }
}

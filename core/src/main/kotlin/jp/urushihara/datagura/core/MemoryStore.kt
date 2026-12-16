package jp.urushihara.datagura.core

/** 重複を除いて溜める（テストとパソコンでの確認用。アプリは SQLite で同じキーを使う） */
class MemoryStore {
    private val map = LinkedHashMap<String, Record>()
    val records: List<Record> get() = map.values.toList()
    val size: Int get() = map.size

    /** 戻り値：(増えた件数, 重複で増えなかった件数) */
    fun addAll(rs: List<Record>): Pair<Int, Int> {
        var added = 0
        var dup = 0
        for (r in rs) if (map.putIfAbsent(r.dedupKey, r) == null) added++ else dup++
        return added to dup
    }

    fun clear() = map.clear()
}

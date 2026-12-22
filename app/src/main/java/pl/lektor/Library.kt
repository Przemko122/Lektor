package pl.lektor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Zapisane teksty: każdy z własnym miejscem czytania. */
object Library {
    class Doc(val id: Long, val title: String, val parts: Int, val ts: Long)

    private fun p(c: Context) = c.getSharedPreferences("lektor_lib", Context.MODE_PRIVATE)

    fun list(c: Context): List<Doc> = try {
        val a = JSONArray(p(c).getString("docs", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Doc(o.getLong("id"), o.getString("title"), o.optInt("n"), o.optLong("ts"))
        }.sortedByDescending { it.ts }
    } catch (e: Exception) { emptyList() }

    private fun saveList(c: Context, l: List<Doc>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("title", it.title).put("n", it.parts).put("ts", it.ts)) }
        p(c).edit().putString("docs", a.toString()).apply()
    }

    fun exists(c: Context, id: Long) = list(c).any { it.id == id }
    fun text(c: Context, id: Long): String = p(c).getString("t$id", "") ?: ""
    fun idx(c: Context, id: Long): Int = p(c).getInt("i$id", 0)
    fun saveIdx(c: Context, id: Long, i: Int) { p(c).edit().putInt("i$id", i).apply() }

    fun saveText(c: Context, id: Long, text: String, parts: Int) {
        val l = list(c).filter { it.id != id } + Doc(id, titleOf(text), parts, System.currentTimeMillis())
        saveList(c, l)
        p(c).edit().putString("t$id", text).apply()
    }

    fun touch(c: Context, id: Long) {
        val l = list(c).map { if (it.id == id) Doc(it.id, it.title, it.parts, System.currentTimeMillis()) else it }
        saveList(c, l)
    }

    fun remove(c: Context, id: Long) {
        saveList(c, list(c).filter { it.id != id })
        p(c).edit().remove("t$id").remove("i$id").apply()
    }

    fun titleOf(t: String): String =
        t.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(60) ?: "Bez tytułu"
}

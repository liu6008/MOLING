package com.autopilot.app.agent

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.autopilot.app.data.AgentDb
import com.autopilot.app.data.AgentRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object AgentSearch {

    private const val MAX_FILE = 1_500_000L
    private const val MAX_BODY_CHARS = 200_000

    suspend fun searchAsync(ctx: Context, query: String, limit: Int = 20): JSONArray =
        withContext(Dispatchers.IO) { search(ctx, query, limit) }

    fun search(ctx: Context, query: String, limit: Int = 20): JSONArray {
        val q = query.trim()
        val out = JSONArray()
        if (q.isBlank()) return out
        val tokens = terms(q)
        if (tokens.isEmpty()) return out

        ensureIndex(ctx)

        val dir = File(ctx.applicationContext.filesDir, "chat")
        val matchExpr = tokens.take(12).joinToString(" ") { "\"" + it.replace("\"", "") + "\"" }
        val hits = mutableListOf<Pair<String, String>>()
        try {
            AgentDb.db(ctx).rawQuery(
                "SELECT session_id,title FROM search_fts WHERE search_fts MATCH ? LIMIT ?",
                arrayOf(matchExpr, (limit * 3).toString())
            ).use { c ->
                while (c.moveToNext() && hits.size < limit * 3) {
                    hits.add(c.getString(0) to (c.getString(1) ?: "对话"))
                }
            }
        } catch (e: Exception) {

            return fallback(ctx, tokens, limit)
        }

        val rows = hits.mapNotNull { (sid, title) ->
            val f = File(dir, "conv_$sid.json")
            if (!f.exists() || f.length() > MAX_FILE) return@mapNotNull null
            try {
                val o = JSONObject(f.readText())
                val msgs = o.optJSONArray("messages") ?: return@mapNotNull null
                var hitCount = 0
                val snippets = JSONArray()
                for (i in 0 until msgs.length()) {
                    if (hitCount >= 3) break
                    val m = msgs.getJSONObject(i)
                    val text = m.optString("content")
                    if (text.isBlank()) continue
                    val sc = score(text, tokens)
                    if (sc <= 0) continue
                    hitCount += sc
                    snippets.put(JSONObject().apply {
                        put("role", m.optString("role"))
                        put("snippet", snippet(text, tokens))
                    })
                }
                if (hitCount == 0) return@mapNotNull null
                val agent = AgentRepo.findBySession(ctx, sid)
                f.lastModified() to JSONObject().apply {
                    put("session_id", sid)
                    put("title", o.optString("title", title))
                    put("hits", hitCount)
                    put("agent_name", agent?.name ?: "")
                    put("agent_no", agent?.agentNo ?: 0)
                    put("snippets", snippets)
                }
            } catch (_: Exception) { null }
        }.sortedByDescending { it.first }.take(limit)

        for ((_, o) in rows) out.put(o)
        if (out.length() > 0) return out
        return fallback(ctx, tokens, limit)
    }

    private fun ensureIndex(ctx: Context) {
        val dir = File(ctx.applicationContext.filesDir, "chat")
        val files = dir.listFiles { f -> f.name.startsWith("conv_") && f.name.endsWith(".json") }
            ?: return
        val db = AgentDb.db(ctx)
        val known = HashMap<String, Pair<Long, Long>>()
        db.rawQuery("SELECT session_id,mtime,size FROM search_meta", null).use { c ->
            while (c.moveToNext()) known[c.getString(0)] = c.getLong(1) to c.getLong(2)
        }
        for (f in files) {
            if (f.length() > MAX_FILE) continue
            val sid = f.name.removePrefix("conv_").removeSuffix(".json")
            if (sid.isBlank()) continue
            val old = known[sid]
            if (old != null && old.first == f.lastModified() && old.second == f.length()) continue
            try {
                val o = JSONObject(f.readText())
                val msgs = o.optJSONArray("messages") ?: continue
                val sb = StringBuilder()
                for (i in 0 until msgs.length()) {
                    if (sb.length >= MAX_BODY_CHARS) break
                    val t = msgs.getJSONObject(i).optString("content")
                    if (t.isNotBlank()) sb.append(tokenize(t)).append(' ')
                }
                db.beginTransaction()
                try {
                    db.delete("search_fts", "session_id=?", arrayOf(sid))
                    db.insert("search_fts", null, ContentValues().apply {
                        put("session_id", sid)
                        put("title", tokenize(o.optString("title", "对话")))
                        put("body", sb.toString())
                    })
                    db.insertWithOnConflict("search_meta", null, ContentValues().apply {
                        put("session_id", sid)
                        put("mtime", f.lastModified())
                        put("size", f.length())
                        put("indexed_at", System.currentTimeMillis())
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } catch (_: Exception) {

            }
        }
    }

    private fun tokenize(text: String): String {
        val sb = StringBuilder(text.length * 2)
        val cn = StringBuilder()
        fun flush() {
            if (cn.isEmpty()) return
            val s = cn.toString()
            if (s.length == 1) sb.append(s).append(' ')
            else for (i in 0 until s.length - 1) sb.append(s, i, i + 2).append(' ')
            cn.setLength(0)
        }
        for (ch in text) {
            if (ch.code in 0x4E00..0x9FFF) {
                cn.append(ch)
            } else {
                flush()
                if (ch.isLetterOrDigit()) sb.append(ch.lowercaseChar()) else sb.append(' ')
            }
        }
        flush()
        return sb.toString()
    }

    private fun terms(q: String): List<String> {
        val out = mutableListOf<String>()
        if (q.isBlank()) return out
        Regex("[A-Za-z0-9_]{2,}").findAll(q).forEach { out.add(it.value.lowercase()) }
        val cn = q.filter { it.code in 0x4E00..0x9FFF }
        if (cn.length == 1) out.add(cn)
        else for (i in 0 until cn.length - 1) {
            if (out.size >= 12) break
            out.add(cn.substring(i, i + 2))
        }
        return out.distinct().take(12)
    }

    private fun score(text: String, terms: List<String>): Int {
        var n = 0
        for (t in terms) if (t.isNotBlank() && text.contains(t, ignoreCase = true)) n++
        return n
    }

    private fun snippet(text: String, terms: List<String>): String {
        val idx = terms.map { text.indexOf(it, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: 0
        val start = (idx - 30).coerceAtLeast(0)
        val end = (idx + 90).coerceAtMost(text.length)
        return (if (start > 0) "…" else "") + text.substring(start, end).replace("\n", " ") +
            (if (end < text.length) "…" else "")
    }

    private fun fallback(ctx: Context, terms: List<String>, limit: Int): JSONArray {
        val out = JSONArray()
        val dir = File(ctx.applicationContext.filesDir, "chat")
        val files = dir.listFiles { f -> f.name.startsWith("conv_") && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }?.take(300) ?: emptyList()
        for (f in files) {
            if (out.length() >= limit) break
            if (f.length() > MAX_FILE) continue
            try {
                val o = JSONObject(f.readText())
                val sid = o.optString("id")
                val title = o.optString("title", "对话")
                val msgs = o.optJSONArray("messages") ?: continue
                var hitCount = 0
                val snippets = JSONArray()
                for (i in 0 until msgs.length()) {
                    if (hitCount >= 3) break
                    val m = msgs.getJSONObject(i)
                    val text = m.optString("content")
                    if (text.isBlank()) continue
                    val sc = score(text, terms)
                    if (sc <= 0) continue
                    hitCount += sc
                    snippets.put(JSONObject().apply {
                        put("role", m.optString("role"))
                        put("snippet", snippet(text, terms))
                    })
                }
                if (hitCount > 0) {
                    val agent = AgentRepo.findBySession(ctx, sid)
                    out.put(JSONObject().apply {
                        put("session_id", sid)
                        put("title", title)
                        put("hits", hitCount)
                        put("agent_name", agent?.name ?: "")
                        put("agent_no", agent?.agentNo ?: 0)
                        put("snippets", snippets)
                    })
                }
            } catch (_: Exception) { }
        }
        return out
    }
}

package com.autopilot.app.data

import android.content.ContentValues
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object AgentStatus {
    const val RUNNING = "RUNNING"
    const val PAUSED = "PAUSED"
    const val STOPPED = "STOPPED"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
    const val SLEEPING = "SLEEPING"
}

data class AgentRecord(
    val id: String,
    val name: String,
    val modelId: String,
    val task: String,
    val maxRounds: Int,
    val usedRounds: Int,
    val status: String,
    val depth: Int,
    val parentId: String?,
    val rootId: String?,
    val sessionId: String,
    val toolScope: Set<String>?,
    val agentNo: Int,
    val createdAt: Long,
    val updatedAt: Long
)

data class ChainRecord(val toolName: String, val ok: Boolean, val summary: String, val at: Long)

object AgentRepo {

    @Synchronized
    fun createAgent(
        ctx: Context, name: String, modelId: String, task: String, maxRounds: Int,
        parentId: String?, rootId: String?, sessionId: String, depth: Int, toolScope: Set<String>?,
        lineageRootSession: String? = null
    ): AgentRecord {
        val db = AgentDb.db(ctx)
        var no = 1
        db.rawQuery("SELECT IFNULL(MAX(agent_no),0)+1 FROM agents", null).use { c ->
            if (c.moveToFirst()) no = c.getInt(0)
        }
        val now = System.currentTimeMillis()
        val id = "ag_" + UUID.randomUUID().toString().replace("-", "").take(10)
        val cv = ContentValues().apply {
            put("id", id); put("name", name); put("model_id", modelId); put("task", task)
            put("max_rounds", maxRounds); put("used_rounds", 0); put("status", AgentStatus.RUNNING)
            put("depth", depth); put("parent_id", parentId); put("root_id", rootId ?: id)
            put("session_id", sessionId); put("tool_scope", toolScope?.let { JSONArray(it.toList()).toString() })
            put("agent_no", no); put("created_at", now); put("updated_at", now)
        }
        db.insertOrThrow("agents", null, cv)
        upsertSession(ctx, sessionId, name, id, "AGENT")
        try { recordNewAgentLineage(ctx, id, parentId, lineageRootSession) } catch (_: Exception) {}
        return AgentRecord(id, name, modelId, task, maxRounds, 0, AgentStatus.RUNNING, depth,
            parentId, rootId ?: id, sessionId, toolScope, no, now, now)
    }

    fun findById(ctx: Context, id: String): AgentRecord? = queryOne(ctx, "id=?", arrayOf(id))
    fun findBySession(ctx: Context, sessionId: String): AgentRecord? = queryOne(ctx, "session_id=?", arrayOf(sessionId))
    fun findByName(ctx: Context, name: String): AgentRecord? = queryOne(ctx, "name=?", arrayOf(name))

    private fun queryOne(ctx: Context, where: String, args: Array<String>): AgentRecord? {
        AgentDb.db(ctx).rawQuery("SELECT * FROM agents WHERE $where LIMIT 1", args).use { c ->
            if (c.moveToFirst()) return readAgent(c)
        }
        return null
    }

    fun listAgents(ctx: Context, onlyActive: Boolean = false): List<AgentRecord> {
        val where = if (onlyActive) " WHERE status IN ('RUNNING','PAUSED','QUEUED')" else ""
        val out = mutableListOf<AgentRecord>()
        AgentDb.db(ctx).rawQuery("SELECT * FROM agents$where ORDER BY created_at DESC LIMIT 200", null).use { c ->
            while (c.moveToNext()) out.add(readAgent(c))
        }
        return out
    }

    private fun readAgent(c: android.database.Cursor): AgentRecord {
        val scopeRaw = c.getString(c.getColumnIndexOrThrow("tool_scope"))
        val scope = if (scopeRaw.isNullOrBlank()) null else try {
            val arr = JSONArray(scopeRaw)
            (0 until arr.length()).map { arr.getString(it) }.toSet()
        } catch (_: Exception) { null }
        return AgentRecord(
            id = c.getString(c.getColumnIndexOrThrow("id")),
            name = c.getString(c.getColumnIndexOrThrow("name")),
            modelId = c.getString(c.getColumnIndexOrThrow("model_id")),
            task = c.getString(c.getColumnIndexOrThrow("task")),
            maxRounds = c.getInt(c.getColumnIndexOrThrow("max_rounds")),
            usedRounds = c.getInt(c.getColumnIndexOrThrow("used_rounds")),
            status = c.getString(c.getColumnIndexOrThrow("status")),
            depth = c.getInt(c.getColumnIndexOrThrow("depth")),
            parentId = c.getString(c.getColumnIndexOrThrow("parent_id")),
            rootId = c.getString(c.getColumnIndexOrThrow("root_id")),
            sessionId = c.getString(c.getColumnIndexOrThrow("session_id")),
            toolScope = scope,
            agentNo = c.getInt(c.getColumnIndexOrThrow("agent_no")),
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
        )
    }

    fun updateStatus(ctx: Context, id: String, status: String) {
        AgentDb.db(ctx).execSQL("UPDATE agents SET status=?, updated_at=? WHERE id=?",
            arrayOf(status, System.currentTimeMillis().toString(), id))
    }

    @Synchronized
    fun takeRound(ctx: Context, agent: AgentRecord): Int {
        val next = agent.usedRounds + 1
        if (next > agent.maxRounds) return -1
        AgentDb.db(ctx).execSQL(
            "UPDATE agents SET used_rounds=?, updated_at=? WHERE id=? AND used_rounds<?",
            arrayOf(next.toString(), System.currentTimeMillis().toString(), agent.id, agent.maxRounds.toString())
        )
        return next
    }

    fun updateModel(ctx: Context, id: String, modelId: String) =
        AgentDb.db(ctx).execSQL("UPDATE agents SET model_id=?, updated_at=? WHERE id=?",
            arrayOf(modelId, System.currentTimeMillis().toString(), id))

    fun updateTask(ctx: Context, id: String, task: String) =
        AgentDb.db(ctx).execSQL("UPDATE agents SET task=?, updated_at=? WHERE id=?",
            arrayOf(task, System.currentTimeMillis().toString(), id))

    fun updateToolScope(ctx: Context, id: String, scope: Set<String>?) =
        AgentDb.db(ctx).execSQL("UPDATE agents SET tool_scope=?, updated_at=? WHERE id=?",
            arrayOf(scope?.let { JSONArray(it.toList()).toString() }, System.currentTimeMillis().toString(), id))

    fun deleteAgent(ctx: Context, id: String) {
        AgentDb.db(ctx).delete("agents", "id=?", arrayOf(id))
        try { AgentDb.db(ctx).delete("lineage_nodes", "node_key=?", arrayOf("AGENT:$id")) } catch (_: Exception) {}
    }

    fun upsertSession(ctx: Context, sessionId: String, title: String, agentId: String?, kind: String) {
        val cv = ContentValues().apply {
            put("id", sessionId); put("title", title); put("agent_id", agentId)
            put("kind", kind); put("created_at", System.currentTimeMillis())
            put("last_active_at", System.currentTimeMillis())
        }
        AgentDb.db(ctx).insertWithOnConflict("sessions", null, cv,
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun touchSession(ctx: Context, sessionId: String) =
        AgentDb.db(ctx).execSQL("UPDATE sessions SET last_active_at=? WHERE id=?",
            arrayOf(System.currentTimeMillis().toString(), sessionId))

    fun appendMessage(ctx: Context, sessionId: String, role: String, content: String) {
        AgentDb.db(ctx).insert("messages", null, ContentValues().apply {
            put("session_id", sessionId); put("role", role); put("content", content)
            put("created_at", System.currentTimeMillis())
        })
    }

    fun listMessages(ctx: Context, sessionId: String, limit: Int = 200): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        AgentDb.db(ctx).rawQuery(
            "SELECT role,content FROM messages WHERE session_id=? ORDER BY id DESC LIMIT ?",
            arrayOf(sessionId, limit.toString())
        ).use { c -> while (c.moveToNext()) out.add(0, c.getString(0) to c.getString(1)) }
        return out
    }

    fun startTurn(ctx: Context, agentId: String, roundNo: Int): Long =
        AgentDb.db(ctx).insert("turns", null, ContentValues().apply {
            put("agent_id", agentId); put("round_no", roundNo); put("status", "RUNNING")
            put("started_at", System.currentTimeMillis())
        })

    fun endTurn(ctx: Context, turnId: Long, status: String) =
        AgentDb.db(ctx).execSQL("UPDATE turns SET status=?, ended_at=? WHERE id=?",
            arrayOf(status, System.currentTimeMillis().toString(), turnId.toString()))

    fun recordChain(ctx: Context, sessionId: String, toolName: String, ok: Boolean, summary: String) {
        AgentDb.db(ctx).insert("call_chains", null, ContentValues().apply {
            put("session_id", sessionId); put("tool_name", toolName); put("ok", if (ok) 1 else 0)
            put("summary", summary.take(200)); put("created_at", System.currentTimeMillis())
        })
    }

    fun recentChains(ctx: Context, sessionId: String, limit: Int = 5): List<ChainRecord> {
        val out = mutableListOf<ChainRecord>()
        AgentDb.db(ctx).rawQuery(
            "SELECT tool_name,ok,summary,created_at FROM call_chains WHERE session_id=? " +
                "AND tool_name NOT LIKE 'agent.%' AND tool_name NOT LIKE 'sys.compress%' " +
                "ORDER BY id DESC LIMIT ?",
            arrayOf(sessionId, limit.toString())
        ).use { c -> while (c.moveToNext()) out.add(ChainRecord(c.getString(0), c.getInt(1) == 1, c.getString(2) ?: "", c.getLong(3))) }
        return out
    }

    fun addLink(ctx: Context, from: String, to: String, kind: String) {
        val cv = ContentValues().apply {
            put("from_session", from); put("to_session", to); put("kind", kind)
            put("created_at", System.currentTimeMillis()); put("last_active_at", System.currentTimeMillis())
        }
        AgentDb.db(ctx).insertWithOnConflict("agent_links", null, cv,
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun whoWokeMe(ctx: Context, sessionId: String): List<String> {
        val out = mutableListOf<String>()
        AgentDb.db(ctx).rawQuery(
            "SELECT from_session FROM agent_links WHERE to_session=? ORDER BY id DESC LIMIT 20",
            arrayOf(sessionId)
        ).use { c -> while (c.moveToNext()) out.add(c.getString(0)) }
        return out
    }

    fun resetRounds(ctx: Context, id: String) =
        AgentDb.db(ctx).execSQL("UPDATE agents SET used_rounds=0, updated_at=? WHERE id=?",
            arrayOf(System.currentTimeMillis().toString(), id))

    fun lastMessage(ctx: Context, sessionId: String): Pair<String, String>? {
        AgentDb.db(ctx).rawQuery(
            "SELECT role,content FROM messages WHERE session_id=? ORDER BY id DESC LIMIT 1",
            arrayOf(sessionId)
        ).use { c -> if (c.moveToFirst()) return c.getString(0) to (c.getString(1) ?: "") }
        return null
    }

    fun maxMessageId(ctx: Context, sessionId: String): Long =
        AgentDb.db(ctx).rawQuery(
            "SELECT COALESCE(MAX(id),0) FROM messages WHERE session_id=?", arrayOf(sessionId)
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    fun assistantAfter(ctx: Context, sessionId: String, afterId: Long): Pair<Long, String>? =
        AgentDb.db(ctx).rawQuery(
            "SELECT id,content FROM messages WHERE session_id=? AND role='assistant' AND id>? " +
                "ORDER BY id DESC LIMIT 1", arrayOf(sessionId, afterId.toString())
        ).use { c -> if (c.moveToFirst()) c.getLong(0) to (c.getString(1) ?: "") else null }

    fun rename(ctx: Context, agentId: String, newName: String) {
        val old = findById(ctx, agentId)?.name
        AgentDb.db(ctx).execSQL("UPDATE agents SET name=?, updated_at=? WHERE id=?",
            arrayOf(newName, System.currentTimeMillis().toString(), agentId))
        AgentDb.db(ctx).insert("agent_rename_log", null, ContentValues().apply {
            put("agent_id", agentId); put("old_name", old); put("new_name", newName)
            put("created_at", System.currentTimeMillis())
        })
        try {
            AgentDb.db(ctx).execSQL("UPDATE lineage_nodes SET title=?, updated_at=? WHERE node_key=?",
                arrayOf(newName, System.currentTimeMillis().toString(), "AGENT:$agentId"))
        } catch (_: Exception) {}
    }

    // ---------------- 血缘关系树（主智能体 → 子代理，不依赖 UI） ----------------

    private data class LinNode(
        val key: String, val type: String, val id: String, val parentKey: String?,
        val rootKey: String, val depth: Int, val title: String, val createdAt: Long
    )

    private fun linKey(type: String, id: String) = "$type:$id"

    private fun getLinNode(ctx: Context, key: String): LinNode? {
        AgentDb.db(ctx).rawQuery(
            "SELECT node_key,node_type,node_id,parent_key,root_key,depth,title,created_at " +
                "FROM lineage_nodes WHERE node_key=? LIMIT 1", arrayOf(key)
        ).use { c ->
            if (!c.moveToFirst()) return null
            return LinNode(
                c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                c.getString(4), c.getInt(5), c.getString(6) ?: "", c.getLong(7)
            )
        }
    }

    private fun putLinNode(
        ctx: Context, type: String, id: String, parentKey: String?, rootKey: String,
        depth: Int, title: String, createdAt: Long? = null
    ): LinNode {
        val key = linKey(type, id)
        val now = System.currentTimeMillis()
        val db = AgentDb.db(ctx)
        val insert = ContentValues().apply {
            put("node_key", key); put("node_type", type); put("node_id", id)
            put("parent_key", parentKey); put("root_key", rootKey); put("depth", depth)
            put("title", title); put("created_at", createdAt ?: now); put("updated_at", now)
        }
        db.insertWithOnConflict("lineage_nodes", null, insert,
            android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
        val update = ContentValues().apply {
            put("parent_key", parentKey); put("root_key", rootKey); put("depth", depth)
            put("title", title); put("updated_at", now)
        }
        db.update("lineage_nodes", update, "node_key=?", arrayOf(key))
        return LinNode(key, type, id, parentKey, rootKey, depth, title, createdAt ?: now)
    }

    private fun ensureMainNode(ctx: Context, sessionId: String): LinNode {
        val key = linKey("MAIN", sessionId)
        val existing = getLinNode(ctx, key)
        var title = existing?.title
        if (title.isNullOrBlank()) {
            title = "主智能体"
            try {
                AgentDb.db(ctx).rawQuery("SELECT title FROM sessions WHERE id=? LIMIT 1", arrayOf(sessionId)).use { c ->
                    if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { title = it }
                }
            } catch (_: Exception) {}
        }
        if (existing != null) return existing
        return putLinNode(ctx, "MAIN", sessionId, null, key, 0, title ?: "主智能体")
    }

    private fun mainSessionForAgent(ctx: Context, sessionId: String, agentSessions: Set<String>): String? {
        return try {
            AgentDb.db(ctx).rawQuery(
                "SELECT from_session FROM agent_links WHERE to_session=? ORDER BY id ASC LIMIT 20",
                arrayOf(sessionId)
            ).use { c ->
                while (c.moveToNext()) {
                    val from = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                    if (from !in agentSessions) return@use from
                }
                null
            }
        } catch (_: Exception) { null }
    }

    private fun ensureAgentNode(
        ctx: Context, agent: AgentRecord, byId: Map<String, AgentRecord>,
        agentSessions: Set<String>, visiting: MutableSet<String>
    ): LinNode {
        val key = linKey("AGENT", agent.id)
        getLinNode(ctx, key)?.let { existing ->
            // 旧版本可能只写了空壳或根节点，修正主智能体的父子关系
            if (existing.parentKey == null) {
                val owner = mainSessionForAgent(ctx, agent.sessionId, agentSessions)
                if (owner != null) {
                    val mn = ensureMainNode(ctx, owner)
                    return putLinNode(ctx, "AGENT", agent.id, mn.key, mn.key, 1, agent.name, agent.createdAt)
                }
            }
            return existing
        }
        if (!visiting.add(agent.id)) {
            return putLinNode(ctx, "AGENT", agent.id, null, key, 1, agent.name, agent.createdAt)
        }
        var parentKey: String? = null
        var rootKey = key
        var depth = 1
        val p = agent.parentId?.let { byId[it] }
        if (p != null && p.id != agent.id) {
            val pn = ensureAgentNode(ctx, p, byId, agentSessions, visiting)
            parentKey = pn.key; rootKey = pn.rootKey; depth = pn.depth + 1
        } else {
            val owner = mainSessionForAgent(ctx, agent.sessionId, agentSessions)
            if (owner != null) {
                val mn = ensureMainNode(ctx, owner)
                parentKey = mn.key; rootKey = mn.key; depth = 1
            }
        }
        visiting.remove(agent.id)
        return putLinNode(ctx, "AGENT", agent.id, parentKey, rootKey, depth, agent.name, agent.createdAt)
    }

    private fun recordNewAgentLineage(ctx: Context, agentId: String, parentId: String?, mainSessionId: String?) {
        val agent = findById(ctx, agentId) ?: return
        val agents = listAgents(ctx)
        val byId = agents.associateBy { it.id }
        val agentSessions = agents.map { it.sessionId }.toSet()
        val parent = parentId?.let { byId[it] }
        if (parent != null) {
            val pn = ensureAgentNode(ctx, parent, byId, agentSessions, mutableSetOf())
            putLinNode(ctx, "AGENT", agent.id, pn.key, pn.rootKey, pn.depth + 1, agent.name, agent.createdAt)
        } else if (!mainSessionId.isNullOrBlank()) {
            val mn = ensureMainNode(ctx, mainSessionId)
            putLinNode(ctx, "AGENT", agent.id, mn.key, mn.key, 1, agent.name, agent.createdAt)
        } else {
            // 独立智能体（外部/历史数据）：自己作为根
            putLinNode(ctx, "AGENT", agent.id, null, linKey("AGENT", agent.id), 1, agent.name, agent.createdAt)
        }
    }

    /** 扫描已有 agents + agent_links，补齐全量血缘树（幂等）。 */
    @Synchronized
    fun backfillLineage(ctx: Context) {
        try {
            AgentDb.db(ctx).execSQL(
                """CREATE TABLE IF NOT EXISTS lineage_nodes(
                    node_key TEXT PRIMARY KEY, node_type TEXT NOT NULL, node_id TEXT NOT NULL,
                    parent_key TEXT, root_key TEXT NOT NULL, depth INTEGER NOT NULL DEFAULT 0,
                    title TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
                    UNIQUE(node_type, node_id)
                )"""
            )
            val agents = listAgents(ctx)
            val byId = agents.associateBy { it.id }
            val agentSessions = agents.map { it.sessionId }.toSet()
            for (a in agents) ensureAgentNode(ctx, a, byId, agentSessions, mutableSetOf())
        } catch (_: Exception) {}
    }

    /**
     * 返回血缘关系树 JSON。rootSessionId 指定主智能体会话；agentId 指定某个子代理（自动上溯到根）。
     * 两者都不传时返回全部根节点。
     */
    fun lineageJson(ctx: Context, rootSessionId: String? = null, agentId: String? = null): JSONObject {
        backfillLineage(ctx)
        val all = ArrayList<LinNode>()
        AgentDb.db(ctx).rawQuery(
            "SELECT node_key,node_type,node_id,parent_key,root_key,depth,title,created_at " +
                "FROM lineage_nodes ORDER BY depth ASC, created_at ASC", null
        ).use { c ->
            while (c.moveToNext()) {
                all.add(LinNode(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                    c.getString(4), c.getInt(5), c.getString(6) ?: "", c.getLong(7)))
            }
        }
        val byKey = all.associateBy { it.key }
        val byAgentId = try { listAgents(ctx).associateBy { it.id } } catch (_: Exception) { emptyMap() }
        val children = HashMap<String, MutableList<LinNode>>()
        val roots = ArrayList<LinNode>()
        for (n in all) {
            val pk = n.parentKey
            if (!pk.isNullOrBlank() && byKey.containsKey(pk) && pk != n.key) {
                children.getOrPut(pk) { ArrayList() }.add(n)
            } else {
                roots.add(n)
            }
        }
        fun toJson(n: LinNode): JSONObject {
            val o = JSONObject()
            o.put("key", n.key); o.put("type", n.type); o.put("id", n.id)
            o.put("title", n.title); o.put("depth", n.depth)
            o.put("parent_key", n.parentKey ?: JSONObject.NULL)
            o.put("root_key", n.rootKey); o.put("created_at", n.createdAt)
            if (n.type == "AGENT") {
                val a = byAgentId[n.id]
                if (a != null) {
                    o.put("agent_id", a.id); o.put("session_id", a.sessionId)
                    o.put("status", a.status); o.put("used_rounds", a.usedRounds)
                    o.put("max_rounds", a.maxRounds)
                }
            }
            val ch = JSONArray()
            children[n.key]?.sortedBy { it.createdAt }?.forEach { ch.put(toJson(it)) }
            o.put("children", ch)
            return o
        }
        val outRoots = JSONArray()
        var matchedRoot: LinNode? = null
        if (!rootSessionId.isNullOrBlank()) {
            matchedRoot = byKey[linKey("MAIN", rootSessionId)]
        }
        if (matchedRoot == null && !agentId.isNullOrBlank()) {
            var cur = byKey[linKey("AGENT", agentId)]
            var guard = 0
            while (cur != null && cur.parentKey != null && byKey.containsKey(cur.parentKey) && guard < 12) {
                cur = byKey[cur.parentKey]; guard++
            }
            matchedRoot = cur
        }
        if (matchedRoot != null) {
            outRoots.put(toJson(matchedRoot))
        } else if (rootSessionId.isNullOrBlank() && agentId.isNullOrBlank()) {
            for (r in roots) outRoots.put(toJson(r))
        }
        return JSONObject().apply {
            put("ok", true)
            put("total", all.size)
            put("roots", outRoots)
        }
    }

    fun lineageForSession(ctx: Context, sessionId: String): JSONObject =
        lineageJson(ctx, rootSessionId = sessionId)

    fun lineageForAgent(ctx: Context, agentId: String): JSONObject =
        lineageJson(ctx, agentId = agentId)
}

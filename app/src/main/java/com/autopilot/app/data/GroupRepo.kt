package com.autopilot.app.data

import android.content.ContentValues
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object GroupRepo {

    fun createGroup(ctx: Context, name: String): String {
        val id = "grp_" + UUID.randomUUID().toString().replace("-", "").take(8)
        AgentDb.db(ctx).insert("groups", null, ContentValues().apply {
            put("id", id); put("name", name); put("owner_type", "USER"); put("owner_id", "user")
            put("created_at", System.currentTimeMillis()); put("last_active_at", System.currentTimeMillis())
        })
        return id
    }

    fun listGroups(ctx: Context): List<Triple<String, String, Int>> {
        val out = mutableListOf<Triple<String, String, Int>>()
        AgentDb.db(ctx).rawQuery(
            "SELECT g.id,g.name,(SELECT COUNT(*) FROM group_members m WHERE m.group_id=g.id) " +
                "FROM groups g ORDER BY g.last_active_at DESC", null
        ).use { c -> while (c.moveToNext()) out.add(Triple(c.getString(0), c.getString(1), c.getInt(2))) }
        return out
    }

    fun groupName(ctx: Context, groupId: String): String {
        AgentDb.db(ctx).rawQuery("SELECT name FROM groups WHERE id=?", arrayOf(groupId)).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return groupId
    }

    fun invite(ctx: Context, groupId: String, agentId: String): Boolean {
        val agent = AgentRepo.findById(ctx, agentId) ?: return false
        AgentDb.db(ctx).rawQuery(
            "SELECT a.id FROM group_members m JOIN agents a ON a.id=m.agent_id " +
                "WHERE m.group_id=? AND a.name=? AND a.id<>?", arrayOf(groupId, agent.name, agentId)
        ).use { if (it.moveToFirst()) return false }
        AgentDb.db(ctx).insertWithOnConflict("group_members", null, ContentValues().apply {
            put("group_id", groupId); put("agent_id", agentId); put("agent_no", agent.agentNo)
            put("role", "MEMBER"); put("joined_at", System.currentTimeMillis())
        }, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
        return true
    }

    fun kick(ctx: Context, groupId: String, agentId: String) =
        AgentDb.db(ctx).delete("group_members", "group_id=? AND agent_id=?", arrayOf(groupId, agentId))

    fun members(ctx: Context, groupId: String): List<Triple<String, String, Int>> {
        val out = mutableListOf<Triple<String, String, Int>>()
        AgentDb.db(ctx).rawQuery(
            "SELECT a.id,a.name,a.agent_no FROM group_members m JOIN agents a ON a.id=m.agent_id " +
                "WHERE m.group_id=? ORDER BY m.agent_no", arrayOf(groupId)
        ).use { c -> while (c.moveToNext()) out.add(Triple(c.getString(0), c.getString(1), c.getInt(2))) }
        return out
    }

    fun isMuted(ctx: Context, groupId: String, agentId: String): Boolean =
        AgentDb.db(ctx).rawQuery(
            "SELECT muted FROM group_members WHERE group_id=? AND agent_id=?",
            arrayOf(groupId, agentId)
        ).use { c -> c.moveToFirst() && c.getInt(0) == 1 }

    fun setMuted(ctx: Context, groupId: String, agentId: String, muted: Boolean): Boolean =
        AgentDb.db(ctx).update("group_members",
            ContentValues().apply { put("muted", if (muted) 1 else 0) },
            "group_id=? AND agent_id=?", arrayOf(groupId, agentId)) > 0

    fun setMemberTask(ctx: Context, groupId: String, agentId: String, task: String?): Boolean =
        AgentDb.db(ctx).update("group_members",
            ContentValues().apply { put("member_task", task?.takeIf { it.isNotBlank() }) },
            "group_id=? AND agent_id=?", arrayOf(groupId, agentId)) > 0

    fun memberTask(ctx: Context, groupId: String, agentId: String): String? =
        AgentDb.db(ctx).rawQuery(
            "SELECT member_task FROM group_members WHERE group_id=? AND agent_id=?",
            arrayOf(groupId, agentId)
        ).use { c -> if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null }

    fun send(
        ctx: Context, groupId: String, senderId: String, senderType: String,
        content: String, msgType: String, mentions: List<String>, filePath: String?
    ): Boolean {
        val members = members(ctx, groupId)

        if (senderType == "AGENT" && senderId != "main" && members.none { it.first == senderId }) return false

        if (senderType == "AGENT" && senderId != "main" && isMuted(ctx, groupId, senderId)) return false
        val visible = when (msgType) {
            "DIRECT" -> JSONArray((mentions + senderId).distinct()).toString()
            else -> JSONArray(members.map { it.first }).toString()
        }
        AgentDb.db(ctx).insert("group_messages", null, ContentValues().apply {
            put("group_id", groupId); put("sender_id", senderId); put("sender_type", senderType)
            put("content", content); put("msg_type", msgType)
            put("mentions", JSONArray(mentions).toString()); put("file_path", filePath)
            put("visible_to", visible); put("created_at", System.currentTimeMillis())
        })
        AgentDb.db(ctx).execSQL("UPDATE groups SET last_active_at=? WHERE id=?",
            arrayOf(System.currentTimeMillis().toString(), groupId))
        return true
    }

    fun history(ctx: Context, groupId: String, viewerType: String, viewerId: String, limit: Int = 100): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val sql: String
        val args: Array<String>
        if (viewerType == "USER") {
            sql = "SELECT * FROM group_messages WHERE group_id=? ORDER BY id DESC LIMIT ?"
            args = arrayOf(groupId, limit.toString())
        } else {
            sql = "SELECT * FROM group_messages WHERE group_id=? AND (" +
                "(msg_type IN ('BROADCAST','REPORT','FILE')) OR sender_id=? " +
                "OR (msg_type='DIRECT' AND instr(mentions, ?) > 0)) " +
                "ORDER BY id DESC LIMIT ?"
            args = arrayOf(groupId, viewerId, "\"$viewerId\"", limit.toString())
        }
        AgentDb.db(ctx).rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                out.add(0, JSONObject().apply {
                    put("id", c.getLong(c.getColumnIndexOrThrow("id")))
                    put("sender_id", c.getString(c.getColumnIndexOrThrow("sender_id")))
                    put("sender_type", c.getString(c.getColumnIndexOrThrow("sender_type")))
                    put("content", c.getString(c.getColumnIndexOrThrow("content")) ?: "")
                    put("msg_type", c.getString(c.getColumnIndexOrThrow("msg_type")))
                    put("file_path", c.getString(c.getColumnIndexOrThrow("file_path")) ?: "")
                    put("created_at", c.getLong(c.getColumnIndexOrThrow("created_at")))
                })
            }
        }
        return out
    }

    fun groupsOfAgent(ctx: Context, agentId: String): List<String> {
        val out = mutableListOf<String>()
        AgentDb.db(ctx).rawQuery(
            "SELECT group_id FROM group_members WHERE agent_id=?", arrayOf(agentId)
        ).use { c -> while (c.moveToNext()) out.add(c.getString(0)) }
        return out
    }

    fun dissolve(ctx: Context, groupId: String): List<String> {
        val ids = members(ctx, groupId).map { it.first }
        AgentDb.db(ctx).delete("group_members", "group_id=?", arrayOf(groupId))
        AgentDb.db(ctx).delete("groups", "id=?", arrayOf(groupId))
        return ids
    }
}

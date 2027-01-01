package com.autopilot.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

object AgentDb {

    @Volatile private var helper: Helper? = null

    fun db(ctx: Context): SQLiteDatabase {
        val h = helper ?: synchronized(this) {
            helper ?: Helper(ctx.applicationContext).also { helper = it }
        }
        return h.writableDatabase
    }

    /** 备份/恢复前关闭数据库，确保 SQLite 内容完整落盘。 */
    @Synchronized
    fun close() {
        try { helper?.close() } catch (_: Exception) {}
        helper = null
    }

    private class Helper(ctx: Context) : SQLiteOpenHelper(ctx, "agents.db", null, 3) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE agents(
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    model_id TEXT NOT NULL,
                    task TEXT NOT NULL DEFAULT '',
                    max_rounds INTEGER NOT NULL,
                    used_rounds INTEGER NOT NULL DEFAULT 0,
                    status TEXT NOT NULL,
                    depth INTEGER NOT NULL DEFAULT 1,
                    parent_id TEXT,
                    root_id TEXT,
                    session_id TEXT NOT NULL,
                    tool_scope TEXT,
                    agent_no INTEGER NOT NULL,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )"""
            )
            db.execSQL("CREATE INDEX idx_agents_session ON agents(session_id)")
            db.execSQL("CREATE INDEX idx_agents_status ON agents(status)")

            db.execSQL(
                """CREATE TABLE sessions(
                    id TEXT PRIMARY KEY,
                    title TEXT,
                    agent_id TEXT,
                    kind TEXT NOT NULL DEFAULT 'CHAT',
                    created_at INTEGER NOT NULL,
                    last_active_at INTEGER
                )"""
            )

            db.execSQL(
                """CREATE TABLE messages(
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    session_id TEXT NOT NULL,
                    role TEXT NOT NULL,
                    content TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )"""
            )
            db.execSQL("CREATE INDEX idx_messages_session ON messages(session_id, created_at)")

            db.execSQL(
                """CREATE TABLE turns(
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    agent_id TEXT NOT NULL,
                    round_no INTEGER NOT NULL,
                    status TEXT NOT NULL,
                    started_at INTEGER NOT NULL,
                    ended_at INTEGER
                )"""
            )

            db.execSQL(
                """CREATE TABLE call_chains(
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    session_id TEXT NOT NULL,
                    tool_name TEXT NOT NULL,
                    ok INTEGER NOT NULL,
                    summary TEXT,
                    created_at INTEGER NOT NULL
                )"""
            )
            db.execSQL("CREATE INDEX idx_chains_session ON call_chains(session_id, created_at)")

            db.execSQL(
                """CREATE TABLE agent_links(
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    from_session TEXT NOT NULL,
                    to_session TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    last_active_at INTEGER,
                    UNIQUE(from_session, to_session, kind)
                )"""
            )
            db.execSQL("CREATE INDEX idx_links_to ON agent_links(to_session)")

            db.execSQL(
                """CREATE TABLE groups(
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    owner_type TEXT NOT NULL,
                    owner_id TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    last_active_at INTEGER
                )"""
            )
            db.execSQL(
                """CREATE TABLE group_members(
                    group_id TEXT NOT NULL,
                    agent_id TEXT NOT NULL,
                    agent_no INTEGER NOT NULL,
                    role TEXT NOT NULL,
                    joined_at INTEGER NOT NULL,
                    muted INTEGER NOT NULL DEFAULT 0,
                    member_task TEXT,
                    PRIMARY KEY(group_id, agent_id)
                )"""
            )
            db.execSQL(
                """CREATE TABLE group_messages(
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    group_id TEXT NOT NULL,
                    sender_id TEXT NOT NULL,
                    sender_type TEXT NOT NULL,
                    content TEXT,
                    msg_type TEXT NOT NULL,
                    mentions TEXT,
                    file_path TEXT,
                    visible_to TEXT,
                    created_at INTEGER NOT NULL
                )"""
            )
            db.execSQL("CREATE INDEX idx_gm_group ON group_messages(group_id, created_at)")

            db.execSQL(
                """CREATE TABLE agent_rename_log(
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    agent_id TEXT NOT NULL,
                    old_name TEXT,
                    new_name TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )"""
            )

            db.execSQL(
                """CREATE VIRTUAL TABLE search_fts USING fts4(
                    session_id, title, body, tokenize=simple
                )"""
            )
            db.execSQL(
                """CREATE TABLE search_meta(
                    session_id TEXT PRIMARY KEY,
                    mtime INTEGER NOT NULL,
                    size INTEGER NOT NULL,
                    indexed_at INTEGER NOT NULL
                )"""
            )
            createLineageTable(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {

            if (oldVersion < 2) {
                db.execSQL("ALTER TABLE group_members ADD COLUMN muted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE group_members ADD COLUMN member_task TEXT")
                db.execSQL(
                    """CREATE VIRTUAL TABLE IF NOT EXISTS search_fts USING fts4(
                        session_id, title, body, tokenize=simple
                    )"""
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS search_meta(
                        session_id TEXT PRIMARY KEY,
                        mtime INTEGER NOT NULL,
                        size INTEGER NOT NULL,
                        indexed_at INTEGER NOT NULL
                    )"""
                )
            }
            if (oldVersion < 3) {
                createLineageTable(db)
            }
        }

        private fun createLineageTable(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS lineage_nodes(
                    node_key TEXT PRIMARY KEY,
                    node_type TEXT NOT NULL,
                    node_id TEXT NOT NULL,
                    parent_key TEXT,
                    root_key TEXT NOT NULL,
                    depth INTEGER NOT NULL DEFAULT 0,
                    title TEXT,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    UNIQUE(node_type, node_id)
                )"""
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_lineage_root ON lineage_nodes(root_key)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_lineage_parent ON lineage_nodes(parent_key)")
        }
    }
}

package com.autopilot.app.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.R
import com.autopilot.app.data.PromptTemplate
import com.autopilot.app.data.Store
import com.google.android.material.textfield.TextInputEditText
import org.json.JSONObject

class PromptEditActivity : AppCompatActivity() {
    private var editingId: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_prompt_edit)

        val json = intent.getStringExtra("prompt_json")
        val p = if (json != null) {
            val o = JSONObject(json)
            PromptTemplate(
                id = o.optString("id"), name = o.optString("name"),
                category = o.optString("category", "通用"), content = o.optString("content"),
                note = o.optString("note"), builtin = o.optBoolean("builtin"))
        } else PromptTemplate().apply { id = Store.newId() }
        editingId = p.id

        findViewById<TextInputEditText>(R.id.et_name).setText(p.name)
        findViewById<TextInputEditText>(R.id.et_category).setText(p.category)
        findViewById<TextInputEditText>(R.id.et_content).setText(p.content)
        findViewById<TextInputEditText>(R.id.et_note).setText(p.note)

        findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_save).setOnClickListener {
            val name = findViewById<TextInputEditText>(R.id.et_name).text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) { toast("请填写名称"); return@setOnClickListener }
            val t = PromptTemplate(
                id = editingId, name = name,
                category = findViewById<TextInputEditText>(R.id.et_category).text?.toString()?.trim()?.ifEmpty { "通用" }.orEmpty(),
                content = findViewById<TextInputEditText>(R.id.et_content).text?.toString().orEmpty(),
                note = findViewById<TextInputEditText>(R.id.et_note).text?.toString().orEmpty(),
                builtin = false)
            val list = Store.getPrompts().toMutableList()
            val idx = list.indexOfFirst { it.id == editingId }
            if (idx >= 0) list[idx] = t else list.add(t)
            Store.savePrompts(list)
            toast("已保存")
            finish()
        }
    }

    private fun toast(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }
}

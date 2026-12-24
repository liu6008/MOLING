package com.autopilot.app.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.autopilot.app.R

class SimpleFragmentActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fragmentClass = intent.getStringExtra("fragment") ?: return
        val title = intent.getStringExtra("title") ?: "设置"
        supportActionBar?.title = title
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val fragment = when (fragmentClass) {
            "prompts" -> PromptsFragment()
            "tts" -> TtsSettingsFragment()
            "search" -> SearchApiSettingsFragment()
            "diary" -> DiaryFragment()
            "settings" -> SettingsFragment().apply {
                arguments = Bundle().apply { putString("page", intent.getStringExtra("page")) }
            }
            else -> return
        }
        supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .commit()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}

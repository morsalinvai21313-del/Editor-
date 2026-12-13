package com.pixora.studio.activities

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.pixora.studio.databinding.ActivitySettingsBinding
import com.pixora.studio.utilities.InsetsHelper

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        InsetsHelper.applySingleRootInsets(binding.root)

        binding.btnBackSettings.setOnClickListener { finish() }
    }
}

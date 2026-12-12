package com.example.ui.destinations

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.example.databinding.ActivitySettingsBinding
import com.example.utils.InsetsHelper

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

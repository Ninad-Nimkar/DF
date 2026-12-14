package com.focusguard.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.focusguard.app.service.FocusAccessibilityService
import com.focusguard.app.ui.FocusHomeScreen
import com.focusguard.app.ui.FocusTheme

class MainActivity : ComponentActivity() {
    private val serviceEnabled = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FocusTheme {
                FocusHomeScreen(serviceEnabled = serviceEnabled.value)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        serviceEnabled.value = FocusAccessibilityService.isEnabled(this)
    }
}

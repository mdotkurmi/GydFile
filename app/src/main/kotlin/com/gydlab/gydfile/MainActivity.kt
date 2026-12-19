package com.gydlab.gydfile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.gydlab.gydfile.ui.MainScreen
import com.gydlab.gydfile.ui.theme.GydTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val open = intent?.getStringExtra("open")
        setContent { GydTheme { MainScreen(open) } }
    }
}

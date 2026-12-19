package com.gydlab.gydfile

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.gydlab.gydfile.ui.MainScreen
import com.gydlab.gydfile.ui.theme.GydTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val open = intent?.getStringExtra("open") ?: if (isSignIn(intent)) "connections" else null
        handleSignIn(intent)
        setContent { GydTheme { MainScreen(open) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSignIn(intent)
    }

    private fun isSignIn(i: Intent?) = i?.data?.scheme == "gydfile" && i.data?.host == "oauth"

    /** A cloud's sign-in page sends the person back here with gydfile://oauth?code=… */
    private fun handleSignIn(i: Intent?) {
        if (!isSignIn(i)) return
        val uri = i!!.data!!
        i.data = null
        GydFileApp.app.scope.launch { GydFileApp.app.clouds.finishRedirect(uri) }
    }
}

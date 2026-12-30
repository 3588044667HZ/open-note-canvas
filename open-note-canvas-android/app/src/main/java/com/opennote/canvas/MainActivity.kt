package com.opennote.canvas

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.opennote.canvas.ui.AppRoot
import com.opennote.canvas.ui.CanvasTheme

class MainActivity : ComponentActivity() {

    private lateinit var appState: AppState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        appState = AppState(applicationContext)
        appState.applyLaunchIntent(intent)
        setContent {
            CanvasTheme {
                AppRoot(appState)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        appState.applyLaunchIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::appState.isInitialized) appState.onResume()
    }

    override fun onPause() {
        if (::appState.isInitialized) appState.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (::appState.isInitialized) appState.dispose()
        super.onDestroy()
    }
}

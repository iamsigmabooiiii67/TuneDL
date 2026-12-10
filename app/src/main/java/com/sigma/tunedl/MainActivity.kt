package com.sigma.tunedl

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import com.sigma.tunedl.ui.MainScreen
import com.sigma.tunedl.ui.theme.TuneDLTheme

class MainActivity : ComponentActivity() {

    private val sharedUrlState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        val repo = (application as TuneDLApp).settingsRepo
        setContent {
            TuneDLTheme {
                MainScreen(
                    settingsRepo = repo,
                    sharedUrl = sharedUrlState.value,
                    onConsumeSharedUrl = { sharedUrlState.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!text.isNullOrBlank()) sharedUrlState.value = text
        }
    }
}

package app.versecards

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.versecards.ui.AppNavigation
import app.versecards.ui.theme.VerseCardsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VerseCardsTheme {
                AppNavigation()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Persist any pending edits before the app may be killed in the background.
        appContainer.sessions.flushAll()
    }
}

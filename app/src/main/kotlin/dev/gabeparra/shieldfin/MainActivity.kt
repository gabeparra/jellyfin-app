package dev.gabeparra.shieldfin

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.gabeparra.shieldfin.playback.RemoteControl
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import dev.gabeparra.shieldfin.ui.AppRoot
import dev.gabeparra.shieldfin.ui.theme.ShieldfinTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** shieldfin://item/<id> or shieldfin://play/<id>[?t=<ms>], from the TV home screen or adb. */
    private val deepLinks = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) deepLinks.value = intent?.data
        setContent { ShieldfinTheme { AppRoot(deepLinks) } }
        // The phone's remote D-pad: replay its keys as if pressed on the TV remote.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appContainer.remote.events.filterIsInstance<RemoteControl.Event.Key>().collect { k ->
                    if (k.keyCode == KeyEvent.KEYCODE_BACK) {
                        // Newer Android routes Back outside key dispatch, so go to the back handlers directly.
                        onBackPressedDispatcher.onBackPressed()
                    } else {
                        dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k.keyCode))
                        dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k.keyCode))
                    }
                }
            }
        }
    }

    // Other Jellyfin apps can only "Play on" this TV while Shieldfin is on screen.
    override fun onStart() {
        super.onStart()
        appContainer.remote.setForeground(true)
    }

    override fun onStop() {
        appContainer.remote.setForeground(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        deepLinks.value = intent.data
    }
}

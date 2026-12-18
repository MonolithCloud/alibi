package io.github.monolithcloud.alibi

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import io.github.monolithcloud.alibi.ui.AlibiApp
import io.github.monolithcloud.alibi.ui.AlibiState
import io.github.monolithcloud.alibi.ui.AlibiTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private lateinit var state: AlibiState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        state = AlibiState(applicationContext)
        // Once per start of the app: not when coming back to one still running.
        val splash = !splashShown
        splashShown = true
        setContent {
            Box(Modifier.fillMaxSize()) {
                AlibiTheme(state.palette) { AlibiApp(state) }
                if (splash) Splash()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        state.onResume()
    }

    override fun onStop() {
        state.onStop()
        super.onStop()
    }

    private companion object {
        var splashShown = false
    }
}

/** The picture from art/splash_01.jpg, full-screen for a second, then fading to the page; a tap skips it. */
@Composable
private fun Splash() {
    var shown by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(1000)
        shown = false
    }
    AnimatedVisibility(shown, enter = EnterTransition.None, exit = fadeOut(tween(400))) {
        Image(
            painterResource(R.drawable.splash), contentDescription = null,
            modifier = Modifier.fillMaxSize().testTag("splash")
                .clickable(remember { MutableInteractionSource() }, indication = null) { shown = false },
            contentScale = ContentScale.Crop,
        )
    }
}

package io.github.monolithcloud.alibi

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.monolithcloud.alibi.ui.AlibiApp
import io.github.monolithcloud.alibi.ui.AlibiState
import io.github.monolithcloud.alibi.ui.AlibiTheme

class MainActivity : ComponentActivity() {
    private lateinit var state: AlibiState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        state = AlibiState(applicationContext)
        setContent { AlibiTheme(state.palette) { AlibiApp(state) } }
    }

    override fun onResume() {
        super.onResume()
        state.onResume()
    }

    override fun onStop() {
        state.onStop()
        super.onStop()
    }
}

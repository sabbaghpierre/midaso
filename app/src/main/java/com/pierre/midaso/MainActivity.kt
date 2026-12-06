package com.pierre.midaso

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Only explains how to add the widget; the widget is the app. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Midaso", style = MaterialTheme.typography.headlineMedium)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "Bitcoin and gold prices on your home screen. Long-press the home screen, open Widgets and pick Midaso, or:",
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(24.dp))
                        Button(onClick = ::pinWidget) { Text("Add widget") }
                        Spacer(Modifier.height(32.dp))
                        var showEth by remember { mutableStateOf(Settings.showEth(this@MainActivity)) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Show Ethereum (ETH)")
                            Spacer(Modifier.width(16.dp))
                            Switch(checked = showEth, onCheckedChange = {
                                showEth = it
                                Settings.setShowEth(this@MainActivity, it)
                                RefreshWorker.refreshNow(this@MainActivity)
                            })
                        }
                    }
                }
            }
        }
    }

    private fun pinWidget() {
        AppWidgetManager.getInstance(this)
            .requestPinAppWidget(ComponentName(this, MidasoReceiver::class.java), null, null)
    }
}

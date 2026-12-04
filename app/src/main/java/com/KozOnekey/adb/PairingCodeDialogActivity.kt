package com.KozOnekey.adb

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.KozOnekey.I18n
import com.KozOnekey.KozApplication
import com.KozOnekey.Prefs
import com.KozOnekey.R

/**
 * Lightweight dialog Activity launched from pairing notification fallback or Fluid Cloud actions
 * when the user needs a dedicated input box for the 6-digit wireless debugging pairing code.
 */
class PairingCodeDialogActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        val prefs = runCatching { Prefs(newBase) }.getOrNull()
        val wrapped = if (prefs != null) I18n.applyLocaleContext(newBase, prefs.appLanguage) else newBase
        super.attachBaseContext(wrapped)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KozApplication.ensureCeInitialized(this)
        setFinishOnTouchOutside(true)

        val host = intent.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() }
            ?: BuiltInAdbChannel.pairingHost
            ?: "127.0.0.1"
        val port = intent.getIntExtra(EXTRA_PORT, -1).takeIf { it in 1..65535 }
            ?: BuiltInAdbChannel.pairingPort

        setContent {
            val isDark = isSystemInDarkTheme()
            var code by remember { mutableStateOf("") }
            val focusRequester = remember { FocusRequester() }

            LaunchedEffect(Unit) {
                runCatching { focusRequester.requestFocus() }
            }

            val submit: () -> Unit = {
                val cleaned = code.filter { it.isDigit() }.take(6)
                if (cleaned.length == 6) {
                    val svcIntent = BuiltInPairingService.submitCodeIntent(this, cleaned, host, port)
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            ContextCompat.startForegroundService(this, svcIntent)
                        } else {
                            startService(svcIntent)
                        }
                    } catch (_: Throwable) {
                        runCatching { startService(svcIntent) }
                    }
                    finish()
                } else {
                    Toast.makeText(this, getString(R.string.adv_pairing_input_hint), Toast.LENGTH_SHORT).show()
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x66000000))
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC),
                    tonalElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = getString(R.string.adv_pairing_dialog_title),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (port in 1..65535) {
                                getString(R.string.adv_pairing_dialog_port_fmt, port)
                            } else {
                                getString(R.string.adv_pairing_status_searching)
                            },
                            fontSize = 13.sp,
                            color = if (isDark) Color(0xFF94A3B8) else Color(0xFF475569)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedTextField(
                            value = code,
                            onValueChange = { next ->
                                val filtered = next.filter { it.isDigit() }.take(6)
                                code = filtered
                            },
                            singleLine = true,
                            label = { Text(getString(R.string.adv_pairing_input_hint)) },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { finish() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(getString(R.string.autoboot_action_cancel))
                            }
                            Button(
                                onClick = { submit() },
                                enabled = code.length == 6,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(getString(R.string.adv_pairing_dialog_submit))
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_HOST = "pairing_host"
        private const val EXTRA_PORT = "pairing_port"

        fun createIntent(context: Context, host: String?, port: Int): Intent =
            Intent(context, PairingCodeDialogActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (!host.isNullOrBlank()) putExtra(EXTRA_HOST, host)
                if (port in 1..65535) putExtra(EXTRA_PORT, port)
            }
    }
}

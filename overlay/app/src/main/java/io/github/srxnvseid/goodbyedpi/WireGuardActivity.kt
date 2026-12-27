package io.github.srxnvseid.goodbyedpi

import android.database.Cursor
import android.graphics.Color
import android.net.VpnService
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

class WireGuardActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var configSummary: TextView
    private lateinit var importButton: MaterialButton
    private lateinit var connectButton: MaterialButton

    private val stateListener: (WireGuardState) -> Unit = {
        runOnUiThread { refreshUi() }
    }

    private val filePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) importSelectedConfig(uri)
    }

    private val vpnConsent = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) beginConnection()
        else Toast.makeText(this, R.string.wireguard_permission_required, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
            setBackgroundColor(ContextCompat.getColor(this@WireGuardActivity, R.color.surface_base))
        }

        val back = TextView(this).apply {
            text = "‹  KJ6 Native DPI"
            textSize = 16f
            setTextColor(ContextCompat.getColor(this@WireGuardActivity, R.color.text_secondary))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(18))
            setOnClickListener { finish() }
        }
        content.addView(back, LinearLayout.LayoutParams(-1, dp(44)))

        val title = TextView(this).apply {
            text = getString(R.string.wireguard_title)
            textSize = 26f
            setTextColor(ContextCompat.getColor(this@WireGuardActivity, R.color.text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        content.addView(title)

        val help = TextView(this).apply {
            text = getString(R.string.wireguard_help)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@WireGuardActivity, R.color.text_secondary))
            setPadding(0, dp(10), 0, dp(22))
        }
        content.addView(help)

        status = TextView(this).apply {
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(this@WireGuardActivity, R.color.text_primary))
            setPadding(0, dp(10), 0, dp(10))
        }
        content.addView(status)

        configSummary = TextView(this).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@WireGuardActivity, R.color.text_secondary))
            setPadding(0, 0, 0, dp(18))
        }
        content.addView(configSummary)

        importButton = MaterialButton(this).apply {
            text = getString(R.string.wireguard_import)
            isAllCaps = false
            setOnClickListener { filePicker.launch(arrayOf("*/*")) }
        }
        content.addView(importButton, LinearLayout.LayoutParams(-1, dp(54)))

        connectButton = MaterialButton(this).apply {
            text = getString(R.string.wireguard_connect)
            isAllCaps = false
            setOnClickListener { toggleConnection() }
        }
        val connectParams = LinearLayout.LayoutParams(-1, dp(56)).apply {
            topMargin = dp(12)
        }
        content.addView(connectButton, connectParams)

        val note = TextView(this).apply {
            text = getString(R.string.wireguard_note)
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@WireGuardActivity, R.color.text_muted))
            setPadding(0, dp(22), 0, 0)
        }
        content.addView(note)

        val scroll = ScrollView(this).apply {
            setFillViewport(true)
            addView(content)
        }
        setContentView(scroll)
        refreshUi()
    }

    override fun onStart() {
        super.onStart()
        WireGuardManager.addStateListener(stateListener)
        refreshUi()
    }

    override fun onStop() {
        WireGuardManager.removeStateListener(stateListener)
        super.onStop()
    }

    private fun toggleConnection() {
        when (WireGuardManager.state) {
            WireGuardState.ON -> WireGuardManager.disconnect { _, message ->
                runOnUiThread {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    refreshUi()
                }
            }
            WireGuardState.CONNECTING, WireGuardState.DISCONNECTING -> Unit
            WireGuardState.OFF -> {
                if (!WireGuardManager.hasConfig(this)) {
                    Toast.makeText(this, R.string.wireguard_no_config, Toast.LENGTH_LONG).show()
                    return
                }
                val permission = VpnService.prepare(this)
                if (permission != null) vpnConsent.launch(permission) else beginConnection()
            }
        }
    }

    private fun beginConnection() {
        WireGuardManager.connect(this) { _, message ->
            runOnUiThread {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                refreshUi()
            }
        }
        refreshUi()
    }

    private fun importSelectedConfig(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalArgumentException("Не удалось прочитать файл.")
            val name = displayName(uri)
            WireGuardManager.importConfig(this, bytes, name)
            Toast.makeText(this, R.string.wireguard_imported, Toast.LENGTH_LONG).show()
            refreshUi()
        } catch (error: Exception) {
            Toast.makeText(
                this,
                error.message?.take(180) ?: getString(R.string.wireguard_invalid_config),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun displayName(uri: Uri): String {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            } else {
                uri.lastPathSegment ?: "WireGuard.conf"
            }
        } catch (_: Exception) {
            "WireGuard.conf"
        } finally {
            cursor?.close()
        }
    }

    private fun refreshUi() {
        if (!::status.isInitialized) return
        val hasConfig = WireGuardManager.hasConfig(this)
        val name = WireGuardManager.configName(this)
        configSummary.text = if (hasConfig) {
            getString(R.string.wireguard_config_format, name ?: "WireGuard.conf")
        } else {
            getString(R.string.wireguard_no_config)
        }

        when (WireGuardManager.state) {
            WireGuardState.OFF -> {
                status.text = getString(R.string.wireguard_disconnected)
                status.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                connectButton.text = getString(R.string.wireguard_connect)
                connectButton.isEnabled = hasConfig
            }
            WireGuardState.CONNECTING -> {
                status.text = getString(R.string.wireguard_connecting)
                status.setTextColor(ContextCompat.getColor(this, R.color.accent))
                connectButton.text = getString(R.string.wireguard_connecting)
                connectButton.isEnabled = false
            }
            WireGuardState.ON -> {
                status.text = getString(R.string.wireguard_connected)
                status.setTextColor(Color.rgb(43, 170, 112))
                connectButton.text = getString(R.string.wireguard_disconnect)
                connectButton.isEnabled = true
            }
            WireGuardState.DISCONNECTING -> {
                status.text = getString(R.string.wireguard_disconnecting)
                status.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                connectButton.text = getString(R.string.wireguard_disconnecting)
                connectButton.isEnabled = false
            }
        }
        importButton.isEnabled = WireGuardManager.state == WireGuardState.OFF
    }
}

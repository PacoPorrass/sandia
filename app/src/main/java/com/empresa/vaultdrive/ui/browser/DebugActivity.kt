package com.empresa.vaultdrive.ui.browser

import android.os.Bundle
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.empresa.vaultdrive.R
import com.empresa.vaultdrive.core.security.Prefs
import com.empresa.vaultdrive.core.session.TokenManager
import com.empresa.vaultdrive.data.api.OneDriveApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class DebugActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_debug)
        findViewById<ImageButton>(R.id.btn_debug_back).setOnClickListener { finish() }

        val tvStatus = findViewById<TextView>(R.id.tv_debug_status)
        val tvOutput = findViewById<TextView>(R.id.tv_debug_output)

        findViewById<Button>(R.id.btn_debug_run).setOnClickListener {
            tvStatus.text = "⏳ Consultando API..."
            tvOutput.text = ""
            lifecycleScope.launch {
                val token = if (Prefs.isTokenValid()) Prefs.token
                            else TokenManager.refreshSilently()
                if (token == null) {
                    tvStatus.text = "❌ Sin token"
                    tvOutput.text = "Cierra sesión y vuelve a entrar"
                    return@launch
                }
                withContext(Dispatchers.IO) {
                    val sb = StringBuilder()
                    val api = OneDriveApi.create()

                    // ── TEST 1: sharedWithMe ───────────────────────
                    try {
                        val r = api.getSharedWithMeRaw("Bearer $token")
                        val body = r.body()?.string() ?: r.errorBody()?.string() ?: "(vacío)"
                        sb.appendLine("━━ sharedWithMe ━━ HTTP ${r.code()}")
                        if (r.isSuccessful) {
                            val arr = JSONObject(body).optJSONArray("value")
                            sb.appendLine("Items: ${arr?.length() ?: 0}")
                            for (i in 0 until (arr?.length() ?: 0)) {
                                val it = arr!!.getJSONObject(i)
                                sb.appendLine("  • '${it.optString("name")}' folder=${it.has("folder")} remote=${it.has("remoteItem")}")
                            }
                        } else sb.appendLine("ERROR: ${body.take(300)}")
                    } catch (e: Exception) { sb.appendLine("EXC sharedWithMe: ${e.message}") }

                    sb.appendLine()

                    // ── TEST 2: followedSites ──────────────────────
                    try {
                        val r = api.getFollowedSites("Bearer $token")
                        sb.appendLine("━━ followedSites ━━ HTTP ${r.code()}")
                        if (r.isSuccessful) {
                            val sites = r.body()?.value ?: emptyList()
                            sb.appendLine("Sites: ${sites.size}")
                            sites.forEach { sb.appendLine("  • '${it.displayName}' id=${it.id.take(20)}...") }
                        } else sb.appendLine("ERROR: ${r.errorBody()?.string()?.take(300)}")
                    } catch (e: Exception) { sb.appendLine("EXC followedSites: ${e.message}") }

                    sb.appendLine()

                    // ── TEST 3: todos los sites del tenant ─────────
                    try {
                        val r = api.getSites("Bearer $token")
                        sb.appendLine("━━ sites?search=* ━━ HTTP ${r.code()}")
                        if (r.isSuccessful) {
                            val sites = r.body()?.value ?: emptyList()
                            sb.appendLine("Sites: ${sites.size}")
                            sites.take(10).forEach { sb.appendLine("  • '${it.displayName}' id=${it.id.take(20)}...") }
                            if (sites.size > 10) sb.appendLine("  ... y ${sites.size - 10} más")
                        } else sb.appendLine("ERROR: ${r.errorBody()?.string()?.take(300)}")
                    } catch (e: Exception) { sb.appendLine("EXC sites: ${e.message}") }

                    withContext(Dispatchers.Main) {
                        tvStatus.text = "✅ Diagnóstico completo"
                        tvOutput.text = sb.toString()
                    }
                }
            }
        }
    }
}

package com.anticheat.ff

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private companion object {
        const val REQ_ALL_FILES = 101
        const val REQ_LEGACY = 102
    }

    private val bg = Color.parseColor("#0F1115")
    private val card = Color.parseColor("#1A1D24")
    private val textMain = Color.parseColor("#F2F4F8")
    private val textDim = Color.parseColor("#A0A7B4")
    private val green = Color.parseColor("#2ECC71")
    private val red = Color.parseColor("#E74C3C")
    private val orange = Color.parseColor("#F39C12")
    private val yellow = Color.parseColor("#F1C40F")

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var container: LinearLayout
    private var progressText: TextView? = null
    private var scanning = false
    private var lastReport = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val scroll = ScrollView(this).apply { setBackgroundColor(bg); isFillViewport = true }
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(36), dp(20), dp(28))
        }
        scroll.addView(container)
        setContentView(scroll)
        showConsent()
    }

    // ---------------- Tela 1: consentimento ----------------
    private fun showConsent() {
        container.removeAllViews()
        container.addView(label("🛡️ Anti-Cheat Free Fire", 26f, textMain, true))
        container.addView(label("Verificação de aparelho com seu consentimento", 14f, textDim, false, dp(4)))

        container.addView(label("Para verificar, o app precisa da SUA autorização para:", 16f, textMain, true, dp(24)))
        container.addView(bullets(listOf(
            "Ver a lista de aplicativos instalados",
            "Ler pastas e arquivos do armazenamento (Acesso a todos os arquivos)",
            "Ler configurações do aparelho (depuração USB, opções do desenvolvedor, acessibilidade)",
            "Verificar sinais de root, emulador e injeção de código"
        )))

        container.addView(label("O que o app NÃO faz:", 16f, textMain, true, dp(20)))
        container.addView(bullets(listOf(
            "Não apaga, altera nem envia nenhum arquivo",
            "Não usa internet (o app nem tem essa permissão)",
            "Só você decide se compartilha o relatório"
        )))

        container.addView(label("Se você não aceitar, o app será fechado.", 14f, orange, false, dp(20)))

        container.addView(button("ACEITO E QUERO VERIFICAR", green, dp(24)) { requestAccess() })
        container.addView(button("NÃO ACEITO (FECHAR)", Color.parseColor("#3A3F4B"), dp(10)) { finishAffinity() })
    }

    // ---------------- Permissões ----------------
    private fun requestAccess() {
        if (scanning) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                startScan()
            } else {
                Toast.makeText(this, "Ative \"Permitir acesso para gerenciar todos os arquivos\" e volte.", Toast.LENGTH_LONG).show()
                try {
                    startActivityForResult(
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                        REQ_ALL_FILES
                    )
                } catch (e: Exception) {
                    try {
                        startActivityForResult(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), REQ_ALL_FILES)
                    } catch (e2: Exception) {
                        denied()
                    }
                }
            }
        } else {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                startScan()
            } else {
                requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQ_LEGACY)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ALL_FILES) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) startScan()
            else denied()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LEGACY) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startScan()
            else denied()
        }
    }

    private fun denied() {
        Toast.makeText(this, "Permissão negada. O app será fechado.", Toast.LENGTH_LONG).show()
        ui.postDelayed({ finishAffinity() }, 1500)
    }

    // ---------------- Tela 2: escaneando ----------------
    private fun startScan() {
        if (scanning) return
        scanning = true
        container.removeAllViews()
        container.gravity = Gravity.CENTER_HORIZONTAL
        container.addView(ProgressBar(this).apply { setPadding(0, dp(80), 0, dp(20)) })
        container.addView(label("Verificando…", 20f, textMain, true, dp(12)).apply { gravity = Gravity.CENTER })
        progressText = label("Preparando…", 14f, textDim, false, dp(8)).apply { gravity = Gravity.CENTER }
        container.addView(progressText)

        Thread {
            val result = try {
                DeviceScanner(this) { msg -> ui.post { progressText?.text = msg } }.run()
            } catch (t: Throwable) {
                null
            }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                scanning = false
                container.gravity = Gravity.NO_GRAVITY
                if (result == null) showError() else showResult(result)
            }
        }.start()
    }

    private fun showError() {
        container.removeAllViews()
        container.addView(label("Não foi possível concluir a verificação.", 18f, red, true))
        container.addView(button("TENTAR NOVAMENTE", green, dp(20)) { requestAccess() })
        container.addView(button("FECHAR", Color.parseColor("#3A3F4B"), dp(10)) { finishAffinity() })
    }

    // ---------------- Tela 3: resultado ----------------
    private fun showResult(r: ScanResult) {
        container.removeAllViews()
        val color = when {
            r.score >= 60 -> red
            r.score >= 20 -> orange
            else -> green
        }
        container.addView(label(r.verdict, 24f, color, true).apply { gravity = Gravity.CENTER })
        container.addView(label("Pontuação de risco: ${r.score}/100", 15f, textDim, false, dp(4)).apply { gravity = Gravity.CENTER })
        container.addView(label("${r.appsScanned} apps e ${r.filesScanned} arquivos verificados", 13f, textDim, false, dp(2)).apply { gravity = Gravity.CENTER })

        val order = r.findings.sortedByDescending { it.points }
        if (order.isEmpty()) {
            container.addView(label("Nenhum app, pasta ou configuração suspeita foi encontrada.", 15f, textMain, false, dp(20)))
        } else {
            container.addView(label("Achados (${order.size})", 17f, textMain, true, dp(20)))
            for (f in order) container.addView(findingCard(f))
        }

        if (r.notes.isNotEmpty()) {
            container.addView(label("Observações", 15f, textMain, true, dp(18)))
            for (n in r.notes) container.addView(label("• $n", 13f, textDim, false, dp(4)))
        }

        lastReport = buildReport(r)
        container.addView(button("COMPARTILHAR RELATÓRIO", green, dp(24)) {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, lastReport)
            }
            startActivity(Intent.createChooser(i, "Enviar relatório"))
        })
        container.addView(button("VERIFICAR DE NOVO", Color.parseColor("#3A3F4B"), dp(10)) { requestAccess() })
        container.addView(button("FECHAR", Color.parseColor("#3A3F4B"), dp(10)) { finishAffinity() })
    }

    private fun buildReport(r: ScanResult): String {
        val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date())
        val sb = StringBuilder()
        sb.appendLine("RELATÓRIO ANTI-CHEAT FREE FIRE")
        sb.appendLine("Data: $date")
        sb.appendLine("Aparelho: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
        sb.appendLine("Resultado: ${r.verdict} (${r.score}/100)")
        sb.appendLine()
        if (r.findings.isEmpty()) sb.appendLine("Nenhum achado.")
        for (f in r.findings.sortedByDescending { it.points }) {
            sb.appendLine("[${f.level.label}] ${f.title}: ${f.detail}")
        }
        if (r.notes.isNotEmpty()) {
            sb.appendLine()
            for (n in r.notes) sb.appendLine("Obs: $n")
        }
        return sb.toString()
    }

    // ---------------- Helpers de UI ----------------
    private fun findingCard(f: Finding): View {
        val c = when (f.level) {
            Level.HIGH -> red
            Level.MEDIUM -> orange
            Level.LOW -> yellow
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply { setColor(card); cornerRadius = dp(12).toFloat(); setStroke(dp(2), c) }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        }
        box.addView(label("${f.level.label} • ${f.title}", 14f, c, true))
        box.addView(label(f.detail, 13f, textMain, false, dp(4)))
        return box
    }

    private fun bullets(items: List<String>): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in items) box.addView(label("• $i", 14f, textDim, false, dp(6)))
        return box
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean, top: Int = 0): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = top }
        }

    private fun button(text: String, color: Int, top: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = GradientDrawable().apply { setColor(color); cornerRadius = dp(12).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = top }
            setOnClickListener { onClick() }
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

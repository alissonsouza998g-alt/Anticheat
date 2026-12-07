package com.anticheat.ff

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.File
import java.nio.file.Files

enum class Level(val label: String) { HIGH("ALTO"), MEDIUM("MÉDIO"), LOW("BAIXO") }

data class Finding(val level: Level, val title: String, val detail: String, val points: Int)

class ScanResult(
    val findings: List<Finding>,
    val notes: List<String>,
    val filesScanned: Int,
    val appsScanned: Int
) {
    val score: Int
        get() {
            val strong = findings.filter { it.level != Level.LOW }.sumOf { it.points }
            val weak = minOf(findings.filter { it.level == Level.LOW }.sumOf { it.points }, 15)
            return minOf(strong + weak, 100)
        }

    val verdict: String
        get() = when {
            score >= 60 -> "TRAPAÇA PROVÁVEL"
            score >= 20 -> "SUSPEITO"
            else -> "NADA SUSPEITO ENCONTRADO"
        }
}

object Rules {
    val official = setOf("com.dts.freefireth", "com.dts.freefiremax")

    /** Apps de root / injeção / edição de memória: pacote exato. */
    val hookAndRoot = mapOf(
        "catch_.me_.if_.you_.can_" to "Game Guardian (edição de memória)",
        "com.topjohnwu.magisk" to "Magisk (root)",
        "io.github.vvb2060.magisk" to "Magisk (root)",
        "io.github.huskydg.magisk" to "Magisk Delta (root)",
        "me.weishu.kernelsu" to "KernelSU (root)",
        "eu.chainfire.supersu" to "SuperSU (root)",
        "com.koushikdutta.superuser" to "Superuser (root)",
        "com.noshufou.android.su" to "Superuser (root)",
        "com.thirdparty.superuser" to "Superuser (root)",
        "com.yellowes.su" to "Superuser (root)",
        "org.lsposed.manager" to "LSPosed (injeção de código)",
        "de.robv.android.xposed.installer" to "Xposed (injeção de código)",
        "com.saurik.substrate" to "Cydia Substrate (injeção de código)",
        "com.chelpus.lackypatch" to "Lucky Patcher",
        "com.dimonvideo.luckypatcher" to "Lucky Patcher",
        "com.forpda.lp" to "Lucky Patcher",
        "com.cih.game_cih" to "Game CIH (edição de memória)",
        "com.cih.gamecih2" to "Game CIH (edição de memória)",
        "com.xmodgame" to "XmodGames (modificador de jogos)"
    )

    /** Espaços virtuais / clonadores: usados para rodar cópia modificada do jogo. */
    val virtualSpace = mapOf(
        "com.vmos.pro" to "VMOS (Android virtual)",
        "com.vmos.glb" to "VMOS (Android virtual)",
        "com.lbe.parallel.intl" to "Parallel Space (clonador)",
        "com.lbe.parallel" to "Parallel Space (clonador)",
        "com.excelliance.dualaid" to "Dual Space (clonador)",
        "com.ludashi.dualspace" to "Dual Space (clonador)",
        "io.va.exposed" to "VirtualXposed",
        "com.vphonegaga.titan" to "VPhoneGaGa (Android virtual)"
    )

    val high = Regex(
        """\baim ?bot|\bwall ?hack|\bff ?hack|free ?fire ?hack|h4x|cheat ?engine|game ?guardian|injector|\bmod ?menu|lucky ?patcher|auto ?headshot|\banti ?ban|dll ?inject|\bff ?mod"""
    )
    val medium = Regex(
        """\bpanel\b|\bhack|\bcheat|mod apk|\bxmod|game ?hacker|macro|auto ?click|auto ?tap|recoil|\bbypass"""
    )

    val suspiciousExt = setOf("apk", "so", "lua", "dex", "dll", "zip", "rar", "7z", "obb", "cfg", "ini", "txt")
    val mediaExt = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "mp4", "mp3", "mkv", "m4a", "wav")
    val accessibilityOk = listOf(
        "com.google.android.marvin.talkback", "com.android.talkback", "com.samsung.android.accessibility",
        "com.google.android.accessibility", "com.android.switchaccess", "com.samsung.accessibility"
    )

    fun norm(s: String): String = s.lowercase().replace('_', ' ').replace('-', ' ').replace('.', ' ')
}

class DeviceScanner(private val ctx: Context, private val progress: (String) -> Unit) {
    private val findings = mutableListOf<Finding>()
    private val notes = mutableListOf<String>()
    private val seen = HashSet<String>()
    private var files = 0
    private var apps = 0
    private val installedOfficial = mutableListOf<String>()

    private fun add(level: Level, title: String, detail: String, points: Int) {
        if (!seen.add("$title|$detail")) return
        if (findings.size >= 80 && level != Level.HIGH) return
        findings.add(Finding(level, title, detail, points))
    }

    private fun step(name: String, block: () -> Unit) {
        progress(name)
        try {
            block()
        } catch (t: Throwable) {
            notes.add("Etapa \"$name\" não pôde ser concluída (${t.javaClass.simpleName}).")
        }
    }

    fun run(): ScanResult {
        step("Verificando aplicativos instalados…") { scanApps() }
        step("Verificando configurações do aparelho…") { scanSettings() }
        step("Verificando root…") { scanRoot() }
        step("Verificando emulador…") { scanEmulator() }
        step("Verificando injeção de código…") { scanHooks() }
        step("Verificando pastas do Free Fire…") { scanGameDirs() }
        step("Verificando arquivos e pastas…") { scanStorage() }
        notes.add("Este app compara nomes e pacotes conhecidos; não valida a integridade (hash) dos arquivos do jogo.")
        if (findings.size >= 80) notes.add("Achados de risco baixo/médio limitados a 80 (os de risco ALTO sempre aparecem).")
        return ScanResult(findings.toList(), notes.toList(), files, apps)
    }

    // ---------------- Apps ----------------
    @Suppress("DEPRECATION")
    private fun scanApps() {
        val pm = ctx.packageManager
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        for (ai in pm.getInstalledApplications(0)) {
            val pkg = ai.packageName
            if (pkg in Rules.official) {
                installedOfficial.add(pkg)
                continue
            }
            if (pkg == ctx.packageName) continue
            apps++
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            val label = try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { pkg }

            val tool = Rules.hookAndRoot[pkg]
            if (tool != null) {
                add(Level.HIGH, "App proibido instalado", "$label ($pkg) — $tool", 40)
                continue
            }
            val virt = Rules.virtualSpace[pkg]
            if (virt != null) {
                add(Level.MEDIUM, "Espaço virtual / clonador", "$label ($pkg) — $virt", 25)
                continue
            }
            if (isSystem) continue

            val n = Rules.norm("$pkg $label")
            when {
                Rules.high.containsMatchIn(n) ->
                    add(Level.HIGH, "App com nome de trapaça", "$label ($pkg)", 35)
                Rules.medium.containsMatchIn(n) ->
                    add(Level.MEDIUM, "App com nome suspeito", "$label ($pkg)", 15)
                n.contains("freefire") || n.contains("free fire") ->
                    add(Level.MEDIUM, "Possível Free Fire modificado/clone", "$label ($pkg)", 25)
                else -> {
                    val overlay = try {
                        ops.checkOpNoThrow("android:system_alert_window", ai.uid, pkg) == AppOpsManager.MODE_ALLOWED
                    } catch (e: Throwable) { false }
                    if (overlay) add(Level.LOW, "App com sobreposição de tela", "$label ($pkg)", 5)
                }
            }
        }
        if (installedOfficial.isEmpty()) notes.add("Free Fire não está instalado neste aparelho.")
    }

    // ---------------- Configurações ----------------
    private fun scanSettings() {
        val cr = ctx.contentResolver
        if (Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1)
            add(Level.LOW, "Opções do desenvolvedor ativas", "Configurações > Sistema", 5)
        if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1)
            add(Level.LOW, "Depuração USB ativa", "Permite controle por computador", 5)
        if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1)
            add(Level.LOW, "Depuração sem fio ativa", "Permite controle por Wi-Fi", 5)

        val enabled = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        if (!enabled.isNullOrBlank()) {
            for (svc in enabled.split(':')) {
                val pkg = svc.substringBefore('/')
                if (pkg.isBlank() || pkg == ctx.packageName) continue
                if (Rules.accessibilityOk.any { pkg.startsWith(it) }) continue
                add(Level.LOW, "Serviço de acessibilidade ativo", pkg, 8)
            }
        }
    }

    // ---------------- Root ----------------
    private fun scanRoot() {
        val paths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/system/app/Superuser.apk",
            "/data/adb/magisk", "/data/adb/modules", "/sbin/.magisk", "/system/bin/.ext/.su",
            "/data/local/su", "/data/local/bin/su", "/data/local/xbin/su", "/system/sd/xbin/su"
        )
        for (p in paths) if (File(p).exists()) add(Level.HIGH, "Sinal de root", p, 50)

        try {
            val proc = Runtime.getRuntime().exec(arrayOf("/system/bin/sh", "-c", "command -v su"))
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor()
            if (out.isNotEmpty()) add(Level.HIGH, "Comando su disponível", out, 50)
        } catch (e: Exception) { /* sem su */ }

        if (Build.TAGS?.contains("test-keys") == true)
            add(Level.LOW, "Sistema com chaves de teste (ROM customizada)", Build.DISPLAY ?: "", 10)
    }

    // ---------------- Emulador ----------------
    private fun scanEmulator() {
        val info = Rules.norm("${Build.FINGERPRINT} ${Build.MODEL} ${Build.MANUFACTURER} ${Build.HARDWARE} ${Build.PRODUCT} ${Build.BRAND}")
        val hints = listOf("generic", "goldfish", "ranchu", "vbox", "genymotion", "bluestacks", "nox", "ldplayer", "memu", "sdk gphone", "emulator", "android sdk built")
        val hit = hints.firstOrNull { Regex("\\b" + Regex.escape(it)).containsMatchIn(info) }
        if (hit != null) add(Level.MEDIUM, "Rodando em emulador", "Indício: $hit (verifique se o regulamento permite)", 25)
    }

    // ---------------- Hooks no processo ----------------
    private fun scanHooks() {
        val maps = File("/proc/self/maps")
        if (maps.canRead()) {
            val bad = listOf("frida", "xposed", "lsposed", "substrate", "riru", "zygisk")
            maps.useLines { lines ->
                for (l in lines) {
                    val low = l.lowercase()
                    val hit = bad.firstOrNull { low.contains(it) }
                    if (hit != null) {
                        add(Level.HIGH, "Biblioteca de injeção carregada", "Indício: $hit", 50)
                        break
                    }
                }
            }
        }
        try {
            Class.forName("de.robv.android.xposed.XposedBridge", false, ClassLoader.getSystemClassLoader())
            add(Level.HIGH, "Xposed ativo no sistema", "XposedBridge encontrado", 50)
        } catch (e: Throwable) { /* ok */ }
    }

    // ---------------- Pastas do jogo ----------------
    private fun scanGameDirs() {
        val root = Environment.getExternalStorageDirectory()
        for (pkg in installedOfficial) {
            for (base in listOf("Android/data", "Android/obb")) {
                val dir = File(root, "$base/$pkg")
                val top = dir.listFiles()
                if (top == null) {
                    notes.add("Não foi possível ler $base/$pkg (restrição do Android 11+).")
                    continue
                }
                val isObb = base.endsWith("obb")
                var count = 0
                val stack = ArrayDeque<Pair<File, Int>>()
                stack.addLast(dir to 0)
                while (stack.isNotEmpty() && count < 30000) {
                    val (d, depth) = stack.removeLast()
                    val kids = d.listFiles() ?: continue
                    for (f in kids) {
                        count++
                        val n = Rules.norm(f.name)
                        val ext = f.extension.lowercase()
                        if (f.isDirectory) {
                            if (Rules.high.containsMatchIn(n)) add(Level.HIGH, "Pasta suspeita no jogo", f.path, 35)
                            if (depth < 10) stack.addLast(f to depth + 1)
                        } else {
                            when {
                                Rules.high.containsMatchIn(n) -> add(Level.HIGH, "Arquivo suspeito no jogo", f.path, 35)
                                ext == "apk" || ext == "lua" || ext == "dll" ->
                                    add(Level.MEDIUM, "Arquivo estranho na pasta do jogo", f.path, 20)
                                isObb && ext != "obb" ->
                                    add(Level.MEDIUM, "Arquivo não-OBB na pasta OBB", f.path, 20)
                            }
                        }
                    }
                }
                files += count
            }
        }
    }

    // ---------------- Armazenamento ----------------
    private fun scanStorage() {
        val root = Environment.getExternalStorageDirectory()
        val deadline = System.currentTimeMillis() + 40_000
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.addLast(root to 0)
        while (stack.isNotEmpty()) {
            if (System.currentTimeMillis() > deadline) {
                notes.add("Tempo limite de 40s atingido: parte do armazenamento não foi verificada.")
                break
            }
            val (dir, depth) = stack.removeLast()
            val kids = dir.listFiles() ?: continue
            for (f in kids) {
                files++
                if (files % 500 == 0) progress("Verificando arquivos… $files")
                val n = Rules.norm(f.name)
                if (f.isDirectory) {
                    if (dir.name == "Android" && (f.name == "data" || f.name == "obb")) continue
                    when {
                        Rules.high.containsMatchIn(n) -> add(Level.HIGH, "Pasta suspeita", f.path, 25)
                        Rules.medium.containsMatchIn(n) -> add(Level.MEDIUM, "Pasta com nome suspeito", f.path, 10)
                    }
                    if (depth < 8 && !Files.isSymbolicLink(f.toPath())) stack.addLast(f to depth + 1)
                } else {
                    val ext = f.extension.lowercase()
                    if (ext in Rules.mediaExt) continue
                    when {
                        Rules.high.containsMatchIn(n) ->
                            add(Level.HIGH, "Arquivo suspeito", f.path, if (ext == "apk") 30 else 25)
                        ext in Rules.suspiciousExt && Rules.medium.containsMatchIn(n) ->
                            add(Level.MEDIUM, "Arquivo com nome suspeito", f.path, 12)
                    }
                }
            }
        }
    }
}

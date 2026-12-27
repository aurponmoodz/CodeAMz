package com.codeamz.app

import android.content.Context
import android.os.Build
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class BootstrapManager(private val context: Context) {

    val prefixDir: File = File(context.filesDir, "usr")
    val homeDir: File = File(context.filesDir, "home")
    val tmpDir: File = File(prefixDir, "tmp")

    fun isInstalled(): Boolean {
        return File(prefixDir, "bin/bash").exists()
    }

    private fun getArch(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        return when {
            abi.contains("arm64") -> "aarch64"
            abi.contains("armeabi") -> "arm"
            abi.contains("x86_64") -> "x86_64"
            else -> "i686"
        }
    }

    suspend fun installBootstrap(onProgress: (String) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val arch = getArch()
            val urlStr = "https://github.com/termux/termux-packages/releases/latest/download/bootstrap-$arch.zip"
            onProgress("Downloading bootstrap ($arch)...")

            val zipFile = File(context.cacheDir, "bootstrap.zip")
            val connection = URL(urlStr).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = true
            connection.connect()

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext Result.failure(Exception("HTTP ${connection.responseCode}: Failed to download bootstrap"))
            }

            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(zipFile).use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                    }
                }
            }

            onProgress("Extracting Linux environment...")
            if (prefixDir.exists()) prefixDir.deleteRecursively()
            prefixDir.mkdirs()
            homeDir.mkdirs()
            tmpDir.mkdirs()

            val symlinks = mutableListOf<Pair<String, String>>()

            ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "SYMLINKS.txt") {
                        val content = zis.bufferedReader().readText()
                        content.lines().forEach { line ->
                            val parts = line.split("←")
                            if (parts.size == 2) {
                                symlinks.add(parts[0].trim() to parts[1].trim())
                            }
                        }
                    } else {
                        val outFile = File(prefixDir, entry.name)
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                zis.copyTo(fos)
                            }
                            if (entry.name.startsWith("bin/") || entry.name.startsWith("libexec/")) {
                                outFile.setExecutable(true, false)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            onProgress("Creating symlinks...")
            for ((target, linkPath) in symlinks) {
                val linkFile = File(prefixDir, linkPath)
                linkFile.parentFile?.mkdirs()
                if (linkFile.exists()) linkFile.delete()
                try {
                    Os.symlink(target, linkFile.absolutePath)
                } catch (_: Exception) {
                }
            }

            zipFile.delete()
            onProgress("Bootstrap ready!")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun runInEnv(command: String, workingDir: File): String = withContext(Dispatchers.IO) {
        try {
            val shell = if (isInstalled()) File(prefixDir, "bin/bash").absolutePath else "sh"
            val pb = ProcessBuilder(shell, "-c", command)
                .directory(workingDir)
                .redirectErrorStream(true)

            if (isInstalled()) {
                val env = pb.environment()
                env["HOME"] = homeDir.absolutePath
                env["PREFIX"] = prefixDir.absolutePath
                env["TMPDIR"] = tmpDir.absolutePath
                env["PATH"] = "${prefixDir.absolutePath}/bin:${env["PATH"] ?: "/system/bin"}"
                env["LD_LIBRARY_PATH"] = "${prefixDir.absolutePath}/lib"
            }

            val process = pb.start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            if (output.isBlank()) "Exit code: $exitCode" else output.trimEnd()
        } catch (e: Exception) {
            "Error: ${e.message}"
        }
    }

    suspend fun installNodeAndTools(): String {
        if (!isInstalled()) return "Please install Linux bootstrap first (CLI & updates)."
        return runInEnv("pkg update -y && pkg install -y nodejs git", homeDir)
    }

    suspend fun runAgentPrompt(agentId: String, prompt: String, workingDir: File): String {
        if (!isInstalled()) {
            return "Linux environment not installed. Go to Accounts → Settings → CLI & updates first."
        }
        val escaped = prompt.replace("\"", "\\\"")
        val cmd = when (agentId) {
            "antigravity" -> "if command -v antigravity >/dev/null 2>&1; then antigravity -p \"$escaped\"; else echo 'Antigravity CLI not found. Install it in Terminal first.'; fi"
            "claude" -> "if command -v claude >/dev/null 2>&1; then claude -p \"$escaped\"; else echo 'Claude Code CLI not found. Run: npm install -g @anthropic-ai/claude-code'; fi"
            "opencode" -> "if command -v opencode >/dev/null 2>&1; then opencode run \"$escaped\"; else echo 'OpenCode CLI not found. Install it in Terminal first.'; fi"
            "codex" -> "if command -v codex >/dev/null 2>&1; then codex \"$escaped\"; else echo 'Codex CLI not found. Run: npm install -g @openai/codex'; fi"
            else -> "echo 'On-device mode: $escaped'"
        }
        return runInEnv(cmd, workingDir)
    }
}

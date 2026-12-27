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

            onProgress("Patching paths for CodeAMz...")
            val oldPrefix = "/data/data/com.termux/files/usr"
            val newPrefix = prefixDir.absolutePath
            listOf("bin", "etc").forEach { dirName ->
                File(prefixDir, dirName).walkTopDown().forEach { file ->
                    if (file.isFile && !file.name.endsWith(".so") && file.length() < 512_000) {
                        try {
                            val bytes = file.readBytes()
                            val text = String(bytes, Charsets.UTF_8)
                            if (text.contains(oldPrefix) && !text.contains('\u0000')) {
                                file.writeText(text.replace(oldPrefix, newPrefix))
                            }
                        } catch (_: Exception) {
                        }
                    }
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
                env["PATH"] = "${homeDir.absolutePath}/.local/bin:${prefixDir.absolutePath}/bin:${env["PATH"] ?: "/system/bin"}"
                env["LD_LIBRARY_PATH"] = "${prefixDir.absolutePath}/lib"
                env["CURL_CA_BUNDLE"] = "${prefixDir.absolutePath}/etc/tls/cert.pem"
                env["SSL_CERT_FILE"] = "${prefixDir.absolutePath}/etc/tls/cert.pem"
            }

            val process = pb.start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            if (output.isBlank()) "Exit code: $exitCode" else output.trimEnd()
        } catch (e: Exception) {
            "Error: ${e.message}"
        }
    }

    fun isAgyInstalled(): Boolean {
        return File(homeDir, ".local/bin/agy").exists()
    }

    suspend fun installAgyCli(): String {
        if (!isInstalled()) return "Please install Linux bootstrap first."
        return runInEnv("curl -fsSL https://antigravity.google/cli/install.sh | bash", homeDir)
    }

    suspend fun startAgyLogin(
        onUrlFound: (String) -> Unit,
        onOutput: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!isInstalled() || !isAgyInstalled()) {
            withContext(Dispatchers.Main) {
                onOutput("Please install Antigravity CLI first.")
            }
            return@withContext
        }
        try {
            val shell = File(prefixDir, "bin/bash").absolutePath
            val pb = ProcessBuilder(shell, "-c", "agy login || agy")
                .directory(homeDir)
                .redirectErrorStream(true)
            val env = pb.environment()
            env["HOME"] = homeDir.absolutePath
            env["PREFIX"] = prefixDir.absolutePath
            env["TMPDIR"] = tmpDir.absolutePath
            env["PATH"] = "${homeDir.absolutePath}/.local/bin:${prefixDir.absolutePath}/bin:${env["PATH"] ?: "/system/bin"}"
            env["LD_LIBRARY_PATH"] = "${prefixDir.absolutePath}/lib"
            env["CURL_CA_BUNDLE"] = "${prefixDir.absolutePath}/etc/tls/cert.pem"
            env["SSL_CERT_FILE"] = "${prefixDir.absolutePath}/etc/tls/cert.pem"

            val process = pb.start()
            val urlRegex = Regex("https://[^\\s]+")
            var opened = false
            process.inputStream.bufferedReader().forEachLine { line ->
                val match = urlRegex.find(line)
                if (match != null && !opened) {
                    opened = true
                    val url = match.value
                    kotlinx.coroutines.runBlocking(Dispatchers.Main) {
                        onUrlFound(url)
                    }
                }
                kotlinx.coroutines.runBlocking(Dispatchers.Main) {
                    onOutput(line)
                }
            }
            process.waitFor()
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                onOutput("Login error: ${e.message}")
            }
        }
    }

    suspend fun runAgentPrompt(agentId: String, prompt: String, workingDir: File): String {
        if (!isInstalled()) {
            return "Linux environment not installed. Go to Accounts → Settings → CLI & updates first."
        }
        val escaped = prompt.replace("\"", "\\\"")
        val cmd = "if command -v agy >/dev/null 2>&1; then agy -p \"$escaped\"; else echo 'agy CLI not installed. Tap CLI & updates in Settings to install.'; fi"
        val raw = runInEnv(cmd, workingDir)
        return raw.lines()
            .filterNot { it.contains("logging before google.Init") || it.contains("Initialized Android local timezone") }
            .joinToString("\n")
            .trim()
    }
}

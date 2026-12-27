package com.codeamz.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class AgentItem(
    val id: String,
    val name: String,
    val status: String,
    val isReady: Boolean
)

data class ChatMessage(
    val sender: String,
    val text: String,
    val isUser: Boolean
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleAuthIntent(intent)
        setContent {
            CodeAMzApp()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAuthIntent(intent)
    }

    private fun handleAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "codeamz" && data.host == "auth") {
            val token = data.getQueryParameter("token") ?: data.getQueryParameter("code") ?: "authenticated"
            getSharedPreferences("codeamz_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("auth_token", token)
                .putBoolean("is_signed_in", true)
                .apply()
        }
    }
}

fun hasAllFilesAccess(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        true
    }
}

fun requestAllFilesAccess(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        context.startActivity(intent)
    }
}

fun openCustomTabLogin(context: Context, url: String) {
    val customTabsIntent = CustomTabsIntent.Builder()
        .setShowTitle(true)
        .build()
    customTabsIntent.launchUrl(context, Uri.parse(url))
}

suspend fun runShellCommand(command: String, workingDir: File): String = withContext(Dispatchers.IO) {
    try {
        val process = ProcessBuilder("sh", "-c", command)
            .directory(workingDir)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()
        if (output.isBlank()) "Exit code: $exitCode" else output.trimEnd()
    } catch (e: Exception) {
        "Error: ${e.message}"
    }
}

@Composable
fun CodeAMzApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bootstrapManager = remember { BootstrapManager(context) }
    val prefs = remember { context.getSharedPreferences("codeamz_prefs", Context.MODE_PRIVATE) }
    var isSignedIn by remember { mutableStateOf(prefs.getBoolean("is_signed_in", false)) }
    var envInstalled by remember { mutableStateOf(bootstrapManager.isInstalled()) }
    var agyInstalled by remember { mutableStateOf(bootstrapManager.isAgyInstalled()) }
    var installStatus by remember { mutableStateOf<String?>(null) }
    var permissionMode by remember { mutableStateOf("Turbo") }
    var thinkingLevel by remember { mutableStateOf("Low") }

    val agents = remember(isSignedIn) {
        listOf(
            AgentItem("antigravity", "Antigravity", if (isSignedIn) "Ready" else "Sign in required", isSignedIn)
        )
    }

    var selectedAgent by remember { mutableStateOf(agents.first()) }
    var promptText by remember { mutableStateOf("") }
    var isTerminalMode by remember { mutableStateOf(false) }
    var showStorageDialog by remember { mutableStateOf(false) }
    var showAccountsSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var currentDir by remember { mutableStateOf(Environment.getExternalStorageDirectory()) }
    var storageGranted by remember { mutableStateOf(hasAllFilesAccess()) }

    val messages = remember { mutableStateListOf<ChatMessage>() }
    val terminalLines = remember {
        mutableStateListOf(
            "CodeAMz Terminal v1.0",
            "Working dir: ${Environment.getExternalStorageDirectory().absolutePath}",
            "Type any shell command (e.g. ls, pwd, uname -a)..."
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0A0A0C)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        storageGranted = hasAllFilesAccess()
                        showStorageDialog = true
                    }) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = "Storage",
                            tint = if (storageGranted) Color(0xFF4CD964) else Color(0xFFFFCC00)
                        )
                    }
                    IconButton(onClick = { isTerminalMode = !isTerminalMode }) {
                        Icon(
                            Icons.Default.Terminal,
                            contentDescription = "Terminal",
                            tint = if (isTerminalMode) Color(0xFF4CD964) else Color.White
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "CodeAMz",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (isTerminalMode) "Terminal • ${currentDir.name}" else selectedAgent.name,
                        color = Color(0xFF8E8E93),
                        fontSize = 12.sp
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showAccountsSheet = true }) {
                        Icon(
                            Icons.Default.AccountCircle,
                            contentDescription = "Accounts",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = {
                        messages.clear()
                    }) {
                        Icon(Icons.Default.Add, contentDescription = "New Chat", tint = Color.White)
                    }
                }
            }

            // Middle Content
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            ) {
                if (isTerminalMode) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF111115))
                            .border(1.dp, Color(0xFF26262C), RoundedCornerShape(16.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(terminalLines) { line ->
                            Text(
                                text = line,
                                color = if (line.startsWith("$ ")) Color(0xFF4CD964) else Color(0xFFE5E5EA),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp
                            )
                        }
                    }
                } else if (messages.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "What are we building?",
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(bottom = 24.dp)
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xFF16161A))
                                .border(1.dp, Color(0xFF26262C), RoundedCornerShape(20.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (!envInstalled || !agyInstalled) {
                                Button(
                                    onClick = {
                                        isTerminalMode = true
                                        scope.launch {
                                            if (!envInstalled) {
                                                terminalLines.add("Starting Linux bootstrap installation...")
                                                val res = bootstrapManager.installBootstrap { status ->
                                                    terminalLines.add(status)
                                                }
                                                envInstalled = bootstrapManager.isInstalled()
                                                res.onFailure {
                                                    terminalLines.add("Bootstrap failed: ${it.message}")
                                                    return@launch
                                                }
                                            }
                                            if (!agyInstalled) {
                                                terminalLines.add("Installing official Antigravity CLI (agy)...")
                                                val agyOut = bootstrapManager.installAgyCli()
                                                terminalLines.add(agyOut)
                                                agyInstalled = bootstrapManager.isAgyInstalled()
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4CD964)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Install Antigravity CLI (First-Time Setup)", color = Color.Black, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            agents.forEach { agent ->
                                val isSelected = agent.id == selectedAgent.id
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            if (isSelected) Color(0xFF222E26) else Color.Transparent
                                        )
                                        .clickable { selectedAgent = agent }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = agent.name,
                                            color = Color.White,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (agent.isReady) Color(0xFF34C759)
                                                        else Color(0xFFAF52DE)
                                                    )
                                            )
                                            Text(
                                                text = agent.status,
                                                color = Color(0xFF98989F),
                                                fontSize = 12.sp
                                            )
                                        }
                                    }

                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Selected",
                                            tint = Color(0xFF4CD964),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(messages) { msg ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (msg.isUser) Color(0xFF1F2A22) else Color(0xFF16161A)
                                    )
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = msg.sender,
                                    color = if (msg.isUser) Color(0xFF4CD964) else Color(0xFF8E8E93),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = msg.text,
                                    color = Color.White,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Input Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF16161A))
                    .border(1.dp, Color(0xFF26262C), RoundedCornerShape(24.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    placeholder = {
                        Text(
                            text = if (isTerminalMode) "Run shell command..." else "Reply to ${selectedAgent.name}...",
                            color = Color(0xFF7A7A82)
                        )
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                IconButton(
                    onClick = {
                        val input = promptText.trim()
                        if (input.isNotEmpty()) {
                            promptText = ""
                            if (isTerminalMode) {
                                terminalLines.add("$ $input")
                                scope.launch {
                                    val result = bootstrapManager.runInEnv(input, currentDir)
                                    terminalLines.add(result)
                                }
                            } else {
                                messages.add(ChatMessage("You", input, true))
                                scope.launch {
                                    val reply = bootstrapManager.runAgentPrompt(
                                        selectedAgent.id,
                                        input,
                                        currentDir
                                    )
                                    if (!reply.contains("authentication required", ignoreCase = true) && !reply.contains("not installed", ignoreCase = true)) {
                                        prefs.edit().putBoolean("is_signed_in", true).apply()
                                        isSignedIn = true
                                    }
                                    messages.add(ChatMessage(selectedAgent.name, reply, false))
                                }
                            }
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = "Send",
                        tint = Color(0xFF4CD964)
                    )
                }
            }
        }
    }

    if (showStorageDialog) {
        val folders = remember(currentDir, storageGranted) {
            if (storageGranted) {
                currentDir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()
            } else {
                emptyList()
            }
        }

        AlertDialog(
            onDismissRequest = { showStorageDialog = false },
            containerColor = Color(0xFF16161A),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFE5E5EA),
            title = { Text("Phone Storage") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Current: ${currentDir.absolutePath}",
                        fontSize = 12.sp,
                        color = Color(0xFF8E8E93)
                    )
                    if (!storageGranted) {
                        Text("All Files Access permission is required to browse /sdcard.")
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
                            items(folders.take(20)) { dir ->
                                Text(
                                    text = "📁 ${dir.name}",
                                    color = Color.White,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            currentDir = dir
                                            showStorageDialog = false
                                        }
                                        .padding(vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (!storageGranted) {
                    TextButton(onClick = {
                        requestAllFilesAccess(context)
                        showStorageDialog = false
                    }) {
                        Text("Grant Permission", color = Color(0xFF4CD964))
                    }
                } else {
                    TextButton(onClick = { showStorageDialog = false }) {
                        Text("Done", color = Color(0xFF4CD964))
                    }
                }
            }
        )
    }

    if (showAccountsSheet) {
        AlertDialog(
            onDismissRequest = { showAccountsSheet = false },
            containerColor = Color(0xFF16161A),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFE5E5EA),
            title = { Text("Accounts") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    agents.forEach { agent ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF1F1F25))
                                .padding(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(agent.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(
                                    agent.status,
                                    color = if (agent.isReady) Color(0xFF4CD964) else Color(0xFFAF52DE),
                                    fontSize = 12.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        selectedAgent = agent
                                        showAccountsSheet = false
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("Switch", fontSize = 12.sp, color = Color(0xFF4CD964))
                                }
                                OutlinedButton(
                                    onClick = {
                                        showAccountsSheet = false
                                        showSettingsSheet = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("Settings", fontSize = 12.sp, color = Color.White)
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (isSignedIn) {
                                            prefs.edit().putBoolean("is_signed_in", false).remove("auth_token").apply()
                                            isSignedIn = false
                                        } else {
                                            showAccountsSheet = false
                                            isTerminalMode = true
                                            terminalLines.add("Starting Antigravity Google login...")
                                            scope.launch {
                                                bootstrapManager.startAgyLogin(
                                                    onUrlFound = { url ->
                                                        terminalLines.add("Opening Google login: $url")
                                                        openCustomTabLogin(context, url)
                                                    },
                                                    onOutput = { line ->
                                                        terminalLines.add(line)
                                                    }
                                                )
                                            }
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        if (isSignedIn) "Sign out" else "Sign in with Google",
                                        fontSize = 12.sp,
                                        color = if (isSignedIn) Color(0xFFFF453A) else Color(0xFF4CD964)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAccountsSheet = false }) {
                    Text("Close", color = Color(0xFF4CD964))
                }
            }
        )
    }

    if (showSettingsSheet) {
        val settingsItems = listOf(
            "CLI & updates",
            "Google account",
            "Saved accounts",
            "Cloud agents",
            "Connection & privacy",
            "Commands & Permissions",
            "MCP Servers",
            "Skills",
            "Plugins"
        )
        AlertDialog(
            onDismissRequest = { showSettingsSheet = false },
            containerColor = Color(0xFF16161A),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFE5E5EA),
            title = { Text("${selectedAgent.name} Settings") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(settingsItems) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1F1F25))
                                .clickable {
                                    if (item == "CLI & updates") {
                                        showSettingsSheet = false
                                        isTerminalMode = true
                                        scope.launch {
                                            if (!envInstalled) {
                                                terminalLines.add("Starting Linux bootstrap installation...")
                                                val res = bootstrapManager.installBootstrap { status ->
                                                    installStatus = status
                                                    terminalLines.add(status)
                                                }
                                                envInstalled = bootstrapManager.isInstalled()
                                                res.onFailure {
                                                    terminalLines.add("Bootstrap failed: ${it.message}")
                                                    return@launch
                                                }
                                            }
                                            if (!agyInstalled) {
                                                terminalLines.add("Installing official Antigravity CLI (agy)...")
                                                val agyOut = bootstrapManager.installAgyCli()
                                                terminalLines.add(agyOut)
                                                agyInstalled = bootstrapManager.isAgyInstalled()
                                            } else {
                                                terminalLines.add("Antigravity CLI (agy) is already installed!")
                                            }
                                        }
                                    } else if (item == "Google account") {
                                        openCustomTabLogin(context, "https://accounts.google.com")
                                    } else if (item == "Commands & Permissions") {
                                        showSettingsSheet = false
                                        showStorageDialog = true
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(item, color = Color.White, fontSize = 14.sp)
                            Text("›", color = Color(0xFF8E8E93), fontSize = 16.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettingsSheet = false }) {
                    Text("Done", color = Color(0xFF4CD964))
                }
            }
        )
    }
}

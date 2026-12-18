package com.hemanth.claudecodebridge

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : Activity() {

    private val termuxPrefix = "/data/data/com.termux/files/usr"
    private val termuxHome = "/data/data/com.termux/files/home"
    private val claudePath = "$termuxPrefix/bin/claude"
    private val testPath = "$termuxPrefix/bin/test"

    private lateinit var statusView: TextView
    private lateinit var outputView: TextView
    private lateinit var promptInput: EditText
    private lateinit var workspaceInput: EditText
    private lateinit var sessionInput: EditText
    private lateinit var runButton: Button
    private lateinit var stopButton: Button
    private lateinit var logsButton: Button

    private var pendingOperation = Operation.NONE
    private var waitingForClaudeCheck = false
    private var receiverRegistered = false

    private enum class Operation {
        NONE,
        CHECK_CLAUDE,
        RUN,
        LOGS,
        STOP
    }

    private val resultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return

            val stdout = intent.getStringExtra("stdout").orEmpty()
            val stderr = intent.getStringExtra("stderr").orEmpty()
            val exitCode = intent.getIntExtra("exitCode", -999)
            val termuxError = intent.getIntExtra("termuxError", -999)
            val errorMessage = intent.getStringExtra("errorMessage").orEmpty()

            val operation = pendingOperation
            pendingOperation = Operation.NONE

            if (termuxError != -1) {
                setStatus("Termux execution error: $termuxError")
                appendOutput(errorMessage.ifBlank { stderr.ifBlank { "Termux could not execute the command." } })
                setBusy(false)
                return
            }

            when (operation) {
                Operation.CHECK_CLAUDE -> {
                    if (exitCode == 0) {
                        appendOutput("Claude Code executable verified.")
                        launchClaude()
                    } else {
                        setStatus("Claude Code not found")
                        appendOutput("Claude executable is missing or not executable at:\n$claudePath")
                        setBusy(false)
                    }
                }

                Operation.RUN -> {
                    appendOutput(stdout)
                    if (stderr.isNotBlank()) appendOutput(stderr)
                    if (exitCode == 0) {
                        val sessionId = findSessionId(stdout)
                        if (sessionId != null) {
                            sessionInput.setText(sessionId)
                            setStatus("Background session started")
                        } else {
                            setStatus("Run command finished; session ID not detected")
                            appendOutput("If Claude printed a session ID, copy it into the Session ID field.")
                        }
                    } else {
                        setStatus("Claude launch failed (exit $exitCode)")
                    }
                    setBusy(false)
                }

                Operation.LOGS -> {
                    appendOutput(stdout)
                    if (stderr.isNotBlank()) appendOutput(stderr)
                    setStatus(if (exitCode == 0) "Logs refreshed" else "Logs command failed (exit $exitCode)")
                    setBusy(false)
                }

                Operation.STOP -> {
                    appendOutput(stdout)
                    if (stderr.isNotBlank()) appendOutput(stderr)
                    setStatus(if (exitCode == 0) "Stop command completed" else "Stop command failed (exit $exitCode)")
                    setBusy(false)
                }

                Operation.NONE -> {
                    appendOutput(stdout)
                    if (stderr.isNotBlank()) appendOutput(stderr)
                    setStatus("Command completed (exit $exitCode)")
                    setBusy(false)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildInterface()
        registerResultReceiver()
        setStatus("Checking Termux connection")
        checkTermuxSetup()
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(resultReceiver)
            receiverRegistered = false
        }
        super.onDestroy()
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            setBackgroundColor(Color.rgb(8, 13, 25))
        }

        val title = TextView(this).apply {
            text = "CLAUDE CODE"
            textSize = 25f
            setTextColor(Color.rgb(95, 210, 255))
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(title)

        val subtitle = TextView(this).apply {
            text = "TERMUX NATIVE BRIDGE"
            textSize = 11f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(3), 0, dp(16))
        }
        root.addView(subtitle)

        statusView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.rgb(120, 230, 170))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(Color.rgb(20, 32, 48))
        }
        root.addView(statusView, matchWidth())

        addLabel(root, "WORKSPACE DIRECTORY")
        workspaceInput = createInput(
            "$termuxHome/claude-code-android/workspace",
            false
        )
        root.addView(workspaceInput, matchWidth())

        addLabel(root, "PROMPT")
        promptInput = createInput(
            "",
            true
        ).apply {
            hint = "Tell Claude Code what to do..."
            minLines = 4
            maxLines = 7
        }
        root.addView(promptInput, matchWidth())

        val runRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        runButton = createButton("RUN") {
            startRun()
        }
        runRow.addView(runButton, weightedWidth())

        stopButton = createButton("STOP") {
            stopSession()
        }
        runRow.addView(stopButton, weightedWidth())

        root.addView(runRow, matchWidth())

        addLabel(root, "BACKGROUND SESSION ID")
        sessionInput = createInput("", false).apply {
            hint = "Session ID from Claude"
        }
        root.addView(sessionInput, matchWidth())

        logsButton = createButton("REFRESH LOGS") {
            refreshLogs()
        }
        root.addView(logsButton, matchWidth())

        val clearButton = createButton("CLEAR OUTPUT") {
            outputView.text = "Output cleared from this screen."
        }
        root.addView(clearButton, matchWidth())

        addLabel(root, "SESSION OUTPUT")

        val outputScroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(3, 7, 15))
            isFillViewport = true
        }

        outputView = TextView(this).apply {
            text = "Waiting for Termux connection..."
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(190, 220, 235))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
        }

        outputScroll.addView(
            outputView,
            android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        root.addView(
            outputScroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        val footer = TextView(this).apply {
            text = "Commands execute in Termux. Interactive attach remains in Termux terminal."
            textSize = 10f
            setTextColor(Color.GRAY)
            setPadding(0, dp(10), 0, 0)
        }
        root.addView(footer)

        setContentView(root)
        setBusy(false)
    }

    private fun checkTermuxSetup() {
        if (!isTermuxInstalled()) {
            setStatus("Termux is not installed")
            appendOutput("Install the F-Droid version of Termux and open it once.")
            return
        }

        if (checkSelfPermission("com.termux.permission.RUN_COMMAND") !=
            PackageManager.PERMISSION_GRANTED
        ) {
            setStatus("Termux permission required")
            appendOutput(
                "Open Android Settings → Apps → Claude Code → Permissions → Additional permissions → Run commands in Termux environment. Grant permission, then reopen this app."
            )
            return
        }

        setStatus("Termux connected. Ready.")
        appendOutput("Termux package detected.")
        appendOutput("Workspace: ${workspaceInput.text}")
    }

    private fun isTermuxInstalled(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                packageManager.getPackageInfo(
                    "com.termux",
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo("com.termux", 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun registerResultReceiver() {
        val filter = IntentFilter(PluginResultsService.ACTION_RESULT)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(resultReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(resultReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun startRun() {
        val prompt = promptInput.text.toString().trim()
        if (prompt.isEmpty()) {
            promptInput.error = "Enter a prompt"
            return
        }

        if (!validateWorkspace()) return
        if (!checkPermissionBeforeCommand()) return

        setBusy(true)
        setStatus("Checking Claude Code installation")
        pendingOperation = Operation.CHECK_CLAUDE

        sendTermuxCommand(
            testPath,
            arrayOf("-x", claudePath),
            workspaceInput.text.toString().trim()
        )
    }

    private fun launchClaude() {
        val prompt = promptInput.text.toString().trim()
        if (prompt.isEmpty()) {
            setBusy(false)
            setStatus("Prompt is empty")
            return
        }

        setStatus("Starting Claude Code background session")
        pendingOperation = Operation.RUN

        sendTermuxCommand(
            claudePath,
            arrayOf("--bg", prompt),
            workspaceInput.text.toString().trim()
        )
    }

    private fun refreshLogs() {
        val sessionId = sessionInput.text.toString().trim()
        if (sessionId.isEmpty()) {
            sessionInput.error = "Enter a session ID"
            return
        }
        if (!checkPermissionBeforeCommand()) return
        if (!validateWorkspace()) return

        setBusy(true)
        setStatus("Fetching Claude session logs")
        pendingOperation = Operation.LOGS

        sendTermuxCommand(
            claudePath,
            arrayOf("logs", sessionId),
            workspaceInput.text.toString().trim()
        )
    }

    private fun stopSession() {
        val sessionId = sessionInput.text.toString().trim()
        if (sessionId.isEmpty()) {
            sessionInput.error = "Enter a session ID"
            return
        }
        if (!checkPermissionBeforeCommand()) return
        if (!validateWorkspace()) return

        setBusy(true)
        setStatus("Sending stop request")
        pendingOperation = Operation.STOP

        sendTermuxCommand(
            claudePath,
            arrayOf("stop", sessionId),
            workspaceInput.text.toString().trim()
        )
    }

    private fun sendTermuxCommand(
        commandPath: String,
        arguments: Array<String>,
        workingDirectory: String
    ) {
        val intent = Intent().apply {
            setClassName(
                "com.termux",
                "com.termux.app.RunCommandService"
            )
            action = "com.termux.RUN_COMMAND"
            putExtra("com.termux.RUN_COMMAND_PATH", commandPath)
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arguments)
            putExtra("com.termux.RUN_COMMAND_WORKDIR", workingDirectory)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", "Claude Code")
        }

        val executionId = nextExecutionId.incrementAndGet()
        val callbackIntent = Intent(this, PluginResultsService::class.java)

        val pendingIntent = PendingIntent.getService(
            this,
            executionId,
            callbackIntent,
            PendingIntent.FLAG_ONE_SHOT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_MUTABLE
                } else {
                    0
                }
        )

        intent.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pendingIntent)

        try {
            startService(intent)
        } catch (exception: Exception) {
            pendingOperation = Operation.NONE
            setBusy(false)
            setStatus("Could not start Termux command")
            appendOutput(exception.message ?: "Unknown Android service error")
        }
    }

    private fun validateWorkspace(): Boolean {
        val path = workspaceInput.text.toString().trim()
        if (!path.startsWith(termuxHome + "/") || path.contains("..")) {
            workspaceInput.error =
                "Workspace must be a subdirectory inside Termux home"
            return false
        }
        return true
    }

    private fun checkPermissionBeforeCommand(): Boolean {
        if (!isTermuxInstalled()) {
            setStatus("Termux is not installed")
            return false
        }

        if (checkSelfPermission("com.termux.permission.RUN_COMMAND") !=
            PackageManager.PERMISSION_GRANTED
        ) {
            setStatus("Grant Termux RUN_COMMAND permission")
            appendOutput(
                "Android Settings → Apps → Claude Code → Permissions → Additional permissions → Run commands in Termux environment."
            )
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {
                Toast.makeText(this, "Open app permissions in Settings", Toast.LENGTH_LONG).show()
            }
            return false
        }
        return true
    }

    private fun findSessionId(output: String): String? {
        val uuidPattern =
            Regex("""[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""")
        return uuidPattern.find(output)?.value
    }

    private fun setBusy(busy: Boolean) {
        runButton.isEnabled = !busy
        stopButton.isEnabled = !busy
        logsButton.isEnabled = !busy
        runButton.alpha = if (busy) 0.5f else 1f
        stopButton.alpha = if (busy) 0.5f else 1f
        logsButton.alpha = if (busy) 0.5f else 1f
    }

    private fun setStatus(message: String) {
        statusView.text = "STATUS: $message"
    }

    private fun appendOutput(message: String) {
        if (message.isBlank()) return
        val safeMessage = redactSecrets(message)
        outputView.append("\n\n$safeMessage")
    }

    private fun redactSecrets(value: String): String {
        return value
            .replace(
                Regex("""(?i)(api[_-]?key|access[_-]?token|refresh[_-]?token|password)\s*[:=]\s*[^\s,;]+"""),
                "$1=[REDACTED]"
            )
            .replace(
                Regex("""sk-ant-[A-Za-z0-9_-]{10,}"""),
                "[REDACTED_ANTHROPIC_KEY]"
            )
    }

    private fun addLabel(parent: LinearLayout, label: String) {
        val view = TextView(this).apply {
            text = label
            textSize = 11f
            setTextColor(Color.rgb(120, 190, 220))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14), 0, dp(6))
        }
        parent.addView(view)
    }

    private fun createInput(value: String, multiline: Boolean): EditText {
        return EditText(this).apply {
            setText(value)
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(Color.rgb(25, 35, 50))
            isSingleLine = !multiline
            if (multiline) {
                gravity = Gravity.TOP
            }
        }
    }

    private fun createButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(20, 105, 145))
            setOnClickListener { action() }
        }
    }

    private fun matchWidth(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(8)
        }
    }

    private fun weightedWidth(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1f
        ).apply {
            marginEnd = dp(5)
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    companion object {
        private val nextExecutionId = AtomicInteger(1000)
    }
}

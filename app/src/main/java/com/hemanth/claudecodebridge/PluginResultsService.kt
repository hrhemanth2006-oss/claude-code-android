package com.hemanth.claudecodebridge

import android.app.IntentService
import android.content.Intent

class PluginResultsService : IntentService("PluginResultsService") {

    override fun onHandleIntent(intent: Intent?) {
        val result = intent?.getBundleExtra("result") ?: return

        val output = result.getString("stdout").orEmpty()
        val errorOutput = result.getString("stderr").orEmpty()
        val exitCode = result.getInt("exitCode", -999)
        val termuxError = result.getInt("err", -999)
        val errorMessage = result.getString("errmsg").orEmpty()

        val stdoutLength = result
            .getString("stdout_original_length")
            ?.toIntOrNull() ?: output.length

        val stderrLength = result
            .getString("stderr_original_length")
            ?.toIntOrNull() ?: errorOutput.length

        val update = Intent(ACTION_RESULT).apply {
            setPackage(packageName)
            putExtra("stdout", output)
            putExtra("stderr", errorOutput)
            putExtra("exitCode", exitCode)
            putExtra("termuxError", termuxError)
            putExtra("errorMessage", errorMessage)
            putExtra("stdoutOriginalLength", stdoutLength)
            putExtra("stderrOriginalLength", stderrLength)
        }

        sendBroadcast(update)
    }

    companion object {
        const val ACTION_RESULT =
            "com.hemanth.claudecodebridge.TERMUX_RESULT"
    }
}

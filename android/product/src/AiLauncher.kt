package org.thaibridge.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle

internal object AiLauncher {
    fun copySensitive(context: Context, label: String, text: String) {
        val clip = ClipData.newPlainText(label, text)
        if (Build.VERSION.SDK_INT >= 24) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    fun installedLaunchIntent(context: Context, target: AiTargetApp): Intent? {
        val pm = context.packageManager
        for (pkg in target.packageNames) {
            val intent = pm.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return intent
            }
        }
        return null
    }

    fun isInstalled(context: Context, target: AiTargetApp): Boolean =
        installedLaunchIntent(context, target) != null

    fun launchApp(context: Context, target: AiTargetApp): Boolean {
        val intent = installedLaunchIntent(context, target) ?: return false
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openWebsite(context: Context, target: AiTargetApp): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target.webUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val canResolve = intent.resolveActivity(context.packageManager) != null
        if (!canResolve) return false
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun sharePlainText(context: Context, subject: String, payload: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, payload)
        }
        val chooser = Intent.createChooser(send, "Share transcript")
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}

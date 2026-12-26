package io.github.srxnvseid.goodbyedpi

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

object Links {
    const val HANDLE = "@zambalovvladimir32-hub"
    const val GITHUB = "https://github.com/zambalovladimir32-hub"
    const val LINKEDIN = "https://github.com/zambalovladimir32-hub/delopusk"
    const val REPO = "https://github.com/zambalovladimir32-hub/delopusk"
    const val ISSUES = "https://github.com/zambalovladimir32-hub/delopusk/issues"
    const val DOWNLOAD = "https://github.com/zambalovladimir32-hub/delopusk/releases/latest"
    const val CREDITS = "https://github.com/zambalovladimir32-hub/delopusk/blob/main/UPSTREAM_NOTICE.md"
}

fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: ActivityNotFoundException) {
    }
}

fun shareApp(context: Context) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, context.getString(R.string.share_text, Links.DOWNLOAD))
    context.startActivity(Intent.createChooser(send, null))
}

fun appVersionName(context: Context): String {
    return try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.versionName ?: "?"
    } catch (_: Exception) {
        "?"
    }
}

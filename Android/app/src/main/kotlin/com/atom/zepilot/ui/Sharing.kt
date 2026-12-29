package com.atom.zepilot.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Lets the owner choose where [text] goes. */
fun Context.shareText(title: String, text: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, title)
        .putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, title))
}

/** Shares a copy of [file] called [name]: the other app never sees the original. */
suspend fun Context.shareCsv(file: File, name: String) {
    val folder = File(cacheDir, "shared")
    val copy = File(folder, name)
    try {
        withContext(Dispatchers.IO) {
            folder.deleteRecursively()
            file.copyTo(copy, overwrite = true)
        }
    } catch (_: IOException) {
        // Deleted meanwhile, or no room left: there is nothing to share.
        return
    }
    val uri = FileProvider.getUriForFile(this, "$packageName.shared", copy)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/csv")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The preview of the system reads the file too.
    send.clipData = ClipData.newRawUri(name, uri)
    startActivity(Intent.createChooser(send, name))
}

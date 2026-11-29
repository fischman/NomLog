package org.fischman.m2fp.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.materialIcon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.core.content.FileProvider
import org.fischman.m2fp.FoodJson
import java.io.File

/** The Claude app, which gets the photos when it is installed; otherwise the system's share sheet asks. */
private const val CLAUDE = "com.anthropic.claude"

/**
 * Photos of a food's package for an assistant to read, taken with the system's camera app (so the app needs no
 * camera permission) and shared with the [FoodJson.prompt]. State for the "New food" screen.
 */
class LabelPhotos(private val context: Context) {
    private val dir = File(context.cacheDir, "photos")
    var photos by mutableStateOf(listOf<Uri>())

    /** The photo being taken. */
    var pending: Uri? = null

    /** Whether photos were sent, so the answer can be pasted. */
    var sent by mutableStateOf(false)

    /** A file for the next photo; the first photo of a set clears out the last set. */
    fun next(): Uri {
        if (photos.isEmpty()) dir.deleteRecursively()
        dir.mkdirs()
        val f = File(dir, "label-${photos.size + 1}.jpg")
        return FileProvider.getUriForFile(context, context.packageName + ".photos", f).also { pending = it }
    }

    fun discard() {
        photos = emptyList()
        dir.deleteRecursively()
    }

    /** Shares the photos and the prompt: with Claude if it is installed, else through the share sheet. */
    fun send() {
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(photos))
            putExtra(Intent.EXTRA_TEXT, FoodJson.prompt)
            clipData = ClipData.newRawUri(null, photos[0]).also { c -> photos.drop(1).forEach { c.addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        // Also on the clipboard, for an app that takes the photos but not the text.
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("m2fp prompt", FoodJson.prompt))
        try {
            context.startActivity(Intent(send).setPackage(CLAUDE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            context.startActivity(Intent.createChooser(send, "Send photos to").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        sent = true
    }

    companion object {
        /**
         * Deletes photos left behind by a set that was never finished (the app was killed while the camera or Claude
         * was open). Only those older than an hour: a start of the app can be Claude reading this set.
         */
        fun deleteLeftovers(context: Context) {
            val before = System.currentTimeMillis() - 3_600_000
            File(context.cacheDir, "photos").listFiles()?.filter { it.lastModified() < before }?.forEach { it.delete() }
        }
    }

    /** The clipboard's text, for pasting the answer. */
    fun clipboardText(): String? = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf {
        it.itemCount > 0
    }?.getItemAt(0)?.coerceToText(context)?.toString()
}

/**
 * The camera button for the top bar, and the dialog after each photo: take another (the name and the label are
 * usually on different sides) or send them.
 */
@Composable
fun LabelPhotoButton(photos: LabelPhotos) {
    var asking by remember { mutableStateOf(false) }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = photos.pending
        if (ok && uri != null) photos.photos += uri
        asking = photos.photos.isNotEmpty()
    }
    DisposableEffect(Unit) { onDispose { photos.discard() } }
    IconButton(onClick = { take.launch(photos.next()) }) {
        Icon(CameraIcon, contentDescription = "Photograph the label", tint = MaterialTheme.colorScheme.primary)
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = {},
            title = {
                Text(
                    "${photos.photos.size} photo" + if (photos.photos.size == 1) {
                        ""
                    } else {
                        "s"
                    },
                )
            },
            text = {
                Text(
                    "Take another (the name and the nutrition label are often on different sides), or send them to Claude. " +
                        "Sending also copies a request to describe the food as JSON: paste it into Claude's message. Then copy " +
                        "Claude's JSON and come back here to paste it.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    photos.send()
                }) { Text("Send") }
            },
            dismissButton = {
                TextButton(onClick = {
                    asking = false
                    take.launch(photos.next())
                }) { Text("Another photo") }
                TextButton(onClick = {
                    asking = false
                    photos.discard()
                }) { Text("Discard") }
            },
        )
    }
}

/** A camera: a body with a raised top and a lens. */
private val CameraIcon: ImageVector = materialIcon(name = "m2fp.Camera") {
    // A path has no fill unless given one; the Icon tints this black.
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        moveTo(9f, 3f)
        lineTo(15f, 3f)
        lineTo(17f, 5f)
        lineTo(20f, 5f)
        curveTo(21.1f, 5f, 22f, 5.9f, 22f, 7f)
        lineTo(22f, 19f)
        curveTo(22f, 20.1f, 21.1f, 21f, 20f, 21f)
        lineTo(4f, 21f)
        curveTo(2.9f, 21f, 2f, 20.1f, 2f, 19f)
        lineTo(2f, 7f)
        curveTo(2f, 5.9f, 2.9f, 5f, 4f, 5f)
        lineTo(7f, 5f)
        close()
        // The lens, a hole.
        moveTo(12f, 8f)
        arcTo(5f, 5f, 0f, true, true, 11.99f, 8f)
        close()
        moveTo(12f, 10f)
        arcTo(3f, 3f, 0f, true, false, 12.01f, 10f)
        close()
    }
}

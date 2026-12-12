package org.fischman.nomlog.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import org.fischman.nomlog.FoodJson
import java.io.File

/**
 * Google Lens, in the Google app: it takes one image, shared to it. Named, because the Google app has another share
 * target for images ("Save"), and the system would ask which. Without it the share sheet asks.
 */
private val LENS =
    ComponentName("com.google.android.googlequicksearchbox", "com.google.android.apps.search.lens.LensShareEntryPointActivity")

/** The width the photos are scaled to when they are put together into one image for Lens. */
private const val STACK_WIDTH = 1200

/**
 * Photos of a food's package for Google Lens to read, taken with the system's camera app (so the app needs no
 * camera permission). Lens takes one image, so they are sent as one, one above the other, and Lens ignores text
 * shared with an image, so [FoodJson.PHOTO_QUERY] goes to the clipboard, for the user to paste into "Ask about this
 * image" (user, 2026-12-12). State for the "New food" screen.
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

    /**
     * Sends the photos, as one image, to Google Lens, or through the share sheet without the Google app; the query
     * goes to the clipboard. The image is made off the main thread.
     */
    fun send() {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("NomLog query", FoodJson.PHOTO_QUERY))
        sent = true
        val taken = photos
        Thread {
            val image = stack(taken)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, image)
                putExtra(Intent.EXTRA_TEXT, FoodJson.PHOTO_QUERY)
                clipData = ClipData.newRawUri(null, image)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(Intent(send).setComponent(LENS))
            } catch (e: ActivityNotFoundException) {
                context.startActivity(Intent.createChooser(send, "Send photo to").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }.start()
    }

    /** One photo as it is; more, one above the other, each upright (as its EXIF orientation says) and as wide. */
    private fun stack(uris: List<Uri>): Uri {
        if (uris.size == 1) return uris[0]
        val bitmaps = uris.map { upright(it) }
        val out = Bitmap.createBitmap(STACK_WIDTH, bitmaps.sumOf { it.height }, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        var top = 0f
        for (b in bitmaps) {
            canvas.drawBitmap(b, 0f, top, null)
            top += b.height
            b.recycle()
        }
        val f = File(dir, "label-all.jpg")
        f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        out.recycle()
        return FileProvider.getUriForFile(context, context.packageName + ".photos", f)
    }

    /** A photo [STACK_WIDTH] wide, upright. Decoded at a reduced size: a phone camera's photo is far wider. */
    private fun upright(uri: Uri): Bitmap {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        val turns = when (resolver.openInputStream(uri)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) }) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
        val wide = if (turns % 180 == 0) bounds.outWidth else bounds.outHeight
        var sample = 1
        while (wide / (sample * 2) >= STACK_WIDTH) sample *= 2
        val decoded = resolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(
                it,
                null,
                BitmapFactory.Options().apply {
                    inSampleSize =
                        sample
                },
            )
        }!!
        val m = Matrix().apply {
            postRotate(turns.toFloat())
            val w = if (turns % 180 == 0) decoded.width else decoded.height
            postScale(STACK_WIDTH.toFloat() / w, STACK_WIDTH.toFloat() / w)
        }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also { if (it !== decoded) decoded.recycle() }
    }

    companion object {
        /**
         * Deletes photos left behind by a set that was never finished (the app was killed while the camera or Lens
         * was open). Only those older than an hour: a start of the app can be Lens reading this set.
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
 * usually on different sides) or send them. [startNow] opens the camera when the screen first shows.
 */
@Composable
fun LabelPhotoButton(photos: LabelPhotos, startNow: Boolean = false) {
    var asking by remember { mutableStateOf(false) }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = photos.pending
        if (ok && uri != null) photos.photos += uri
        asking = photos.photos.isNotEmpty()
    }
    DisposableEffect(Unit) { onDispose { photos.discard() } }
    // Saved, so that it is not opened again when the screen is shown again (after the camera, or a rotation).
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (startNow && !started) {
            started = true
            take.launch(photos.next())
        }
    }
    IconButton(onClick = { take.launch(photos.next()) }) {
        Icon(AppIcons.Camera, contentDescription = "Photograph the label", tint = MaterialTheme.colorScheme.primary)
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
                    "Take another (the name and the nutrition label are often on different sides), or send them to Google " +
                        "Lens. Sending also copies a request for the food as JSON: in Lens, tap \"Ask about this image\", paste " +
                        "it and search. Then copy the JSON from the AI Overview (or the AI Mode tab) and come back here to paste it.",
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

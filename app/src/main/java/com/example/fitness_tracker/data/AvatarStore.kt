package com.example.fitness_tracker.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import kotlin.math.roundToInt

// Keep profile photos in encrypted files in the app's private directory.
internal class AvatarStore(private val context: Context) {

    // Check the file belongs to the avatar directory and decrypt it for display.
    fun decode(path: String): Bitmap? {
        val file = File(path)
        require(file.parentFile == context.filesDir && file.name.startsWith("avatar-"))
        val bytes = StorageKey.cipher().decrypt(file.readBytes(), file.name)
        return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
    fun encryptLegacy(source: File): String {
        val file = File(context.filesDir, source.nameWithoutExtension + ".sealed")
        file.writeBytes(StorageKey.cipher().encrypt(source.readBytes(), file.name))
        return file.absolutePath
    }
    // Scale the selected photo to fit within 512 pixels on each side before encrypting the PNG.
    fun importPhoto(uri: Uri): String {
        val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = minOf(1f, 512f / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val file = File(context.filesDir, "avatar-${System.nanoTime()}.sealed")
        try {
            val bytes = java.io.ByteArrayOutputStream().use { output ->
                check(image.compress(Bitmap.CompressFormat.PNG, 100, output)); output.toByteArray()
            }
            file.writeBytes(StorageKey.cipher().encrypt(bytes, file.name))
        } catch (error: Exception) { file.delete(); throw error }
        finally { image.recycle() }
        return file.absolutePath
    }
}

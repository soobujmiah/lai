package dev.lai.runtime.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.serialization.json.Json

/**
 * The theme engine's private asset store.
 *
 * Images come only from the system photo picker or a theme file the user chose, so LAI needs no
 * storage permission. Every image is fully decoded, scaled down to at most [MAX_EDGE_PX] on its
 * longer side and re-encoded into LAI's private folder: this proves the file really is an image,
 * strips camera metadata such as location, and bounds memory use. Nothing leaves the phone.
 */
class ThemeAssets(context: Context) {
    private val dir = File(context.applicationContext.filesDir, DIR).apply { mkdirs() }
    private val resolver = context.applicationContext.contentResolver

    fun file(name: String?): File? =
        name?.takeIf(::isValidAssetName)?.let { File(dir, it) }?.takeIf { it.isFile }

    /** Copies a picked image into the theme folder and returns its new asset name. */
    @Throws(IOException::class)
    fun importImage(uri: Uri): String {
        val type = resolver.getType(uri)
        if (type != null && type !in ACCEPTED_TYPES) throw ThemeAssetException(ThemeAssetError.UNSUPPORTED_TYPE)
        val bytes = resolver.openInputStream(uri)?.use { readBounded(it) }
            ?: throw ThemeAssetException(ThemeAssetError.UNREADABLE)
        return storeImage(bytes)
    }

    /** Writes the exported theme file. The chat image travels inside it. */
    @Throws(IOException::class)
    fun exportTheme(appearance: Appearance, target: Uri) {
        val image = file(appearance.chatBackground)?.readBytes()
        val themeFile = ThemeFile(
            appearance = appearance.copy(chatBackground = null),
            chatBackgroundImage = image?.let { Base64.encodeToString(it, Base64.NO_WRAP) },
        )
        val text = json.encodeToString(ThemeFile.serializer(), themeFile)
        resolver.openOutputStream(target, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            ?: throw ThemeAssetException(ThemeAssetError.UNREADABLE)
    }

    /** Reads a theme file. Unknown fields are ignored and every value is clamped. */
    @Throws(IOException::class)
    fun importTheme(source: Uri): Appearance {
        val bytes = resolver.openInputStream(source)?.use { readBounded(it, MAX_THEME_FILE_BYTES) }
            ?: throw ThemeAssetException(ThemeAssetError.UNREADABLE)
        val themeFile = runCatching {
            json.decodeFromString(ThemeFile.serializer(), bytes.toString(Charsets.UTF_8))
        }.getOrNull()
        if (themeFile == null || themeFile.format != ThemeFile.FORMAT || themeFile.version > ThemeFile.VERSION) {
            throw ThemeAssetException(ThemeAssetError.NOT_A_THEME)
        }
        val imageName = themeFile.chatBackgroundImage?.let { encoded ->
            val image = runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull()
                ?: throw ThemeAssetException(ThemeAssetError.NOT_A_THEME)
            storeImage(image)
        }
        return themeFile.appearance.copy(chatBackground = imageName).sanitized()
    }

    /** Removes every image that the current appearance no longer uses. */
    fun prune(keep: String?) {
        dir.listFiles()?.forEach { file ->
            if (file.name != keep) file.delete()
        }
    }

    private fun storeImage(bytes: ByteArray): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw ThemeAssetException(ThemeAssetError.NOT_AN_IMAGE)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE_PX) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: throw ThemeAssetException(ThemeAssetError.NOT_AN_IMAGE)
        val scaled = scaleToFit(decoded)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        val name = "bg-${System.currentTimeMillis()}.jpg"
        val temp = File(dir, "$name.tmp")
        temp.outputStream().use { it.write(out.toByteArray()); it.fd.sync() }
        if (!temp.renameTo(File(dir, name))) {
            temp.delete()
            throw ThemeAssetException(ThemeAssetError.UNREADABLE)
        }
        return name
    }

    private fun scaleToFit(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_EDGE_PX) return bitmap
        val ratio = MAX_EDGE_PX.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun readBounded(input: InputStream, limit: Int = MAX_IMAGE_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw ThemeAssetException(ThemeAssetError.TOO_LARGE)
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        private const val DIR = "theme"
        const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
        const val MAX_THEME_FILE_BYTES = 12 * 1024 * 1024
        const val MAX_EDGE_PX = 2048
        private const val JPEG_QUALITY = 88
        private val ACCEPTED_TYPES = setOf("image/png", "image/jpeg", "image/jpg", "image/webp", "image/heic", "image/heif")
        private val ASSET_NAME = Regex("^bg-[0-9]{1,19}\\.jpg$")
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Only names this class produced are accepted, so a theme value can never point elsewhere. */
        fun isValidAssetName(name: String): Boolean = ASSET_NAME.matches(name)
    }
}

enum class ThemeAssetError { UNSUPPORTED_TYPE, TOO_LARGE, NOT_AN_IMAGE, NOT_A_THEME, UNREADABLE }

class ThemeAssetException(val error: ThemeAssetError) : IOException(error.name)

package com.business.shopcart.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

sealed class ImageSource {
    data class FileSource(val file: File) : ImageSource()
    data class AssetSource(val path: String) : ImageSource()
    data class UrlSource(val url: String) : ImageSource()
    object Placeholder : ImageSource()
}

/** 商品图片存储：运行时文件存 files/images（外部私有目录），预置图走 assets；resolve 统一四级回退解析来源 */
object ImageStorage {
    private const val ASSET_PREFIX = "screens/assets/image/"
    const val NO_PIC_ASSET = "screens/assets/image/no_pic.jpg"
    private val gson = Gson()

    fun imagesDir(context: Context): File {
        return File(context.getExternalFilesDir(null), "images").apply { mkdirs() }
    }

    fun firstImageOrEmpty(imagesJson: String): String {
        if (imagesJson.isBlank()) return ""
        val type = object : TypeToken<List<String>>() {}.type
        val list: List<String> = try {
            gson.fromJson(imagesJson, type) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        return list.firstOrNull() ?: ""
    }

    fun parseImages(imagesJson: String): List<String> {
        if (imagesJson.isBlank()) return emptyList()
        val type = object : TypeToken<List<String>>() {}.type
        return try {
            gson.fromJson<List<String>>(imagesJson, type) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun toJson(images: List<String>): String = gson.toJson(images)

    /**
     * 解析链：files/images/ 下找 → assets 内置 → http(s) → 占位图
     * 兼容 Python 相对路径 "./screens/assets/image/..." 和 "./assets/image/..."
     */
    fun resolve(context: Context, rawPath: String?): ImageSource {
        if (rawPath.isNullOrBlank()) return ImageSource.Placeholder
        var path = rawPath.trim()
        if (path.startsWith("http://") || path.startsWith("https://")) return ImageSource.UrlSource(path)
        if (path.startsWith("./")) path = path.substring(2)

        // 运行时保存的图片：先按相对路径（含子目录）查找，再按文件名平铺查找
        val name = path.substringAfterLast('/')
        if (name.isNotBlank()) {
            val relative = File(imagesDir(context), path)
            if (relative.exists()) return ImageSource.FileSource(relative)
            val flat = File(imagesDir(context), name)
            if (flat.exists()) return ImageSource.FileSource(flat)
        }

        // 预打包 assets：python 路径去 ./ 后即以 screens/ 或 assets/ 开头
        val assetCandidates = listOf(path, ASSET_PREFIX + name, "screens/$path")
        for (candidate in assetCandidates) {
            if (candidate.isBlank()) continue
            if (existsInAssets(context, candidate)) return ImageSource.AssetSource(candidate)
        }
        return ImageSource.Placeholder
    }

    private fun existsInAssets(context: Context, path: String): Boolean {
        return try {
            context.assets.open(path).close()
            true
        } catch (e: Exception) {
            false
        }
    }

    fun saveBitmap(context: Context, bitmap: Bitmap): String {
        val name = "img_${UUID.randomUUID().toString().replace("-", "").take(12)}.jpg"
        val file = File(imagesDir(context), name)
        FileOutputStream(file).use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
        return name
    }

    fun saveBytes(context: Context, bytes: ByteArray, ext: String): String {
        val safeExt = if (ext.startsWith(".")) ext else ".$ext"
        val name = "img_${UUID.randomUUID().toString().replace("-", "").take(12)}$safeExt"
        val file = File(imagesDir(context), name)
        FileOutputStream(file).use { it.write(bytes) }
        return name
    }

    fun copyIntoImages(context: Context, source: File): String {
        val name = "img_${UUID.randomUUID().toString().replace("-", "").take(12)}_${source.name}"
        val target = File(imagesDir(context), name)
        source.inputStream().use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        }
        return name
    }

    /** 复制到 files/images 下的分类子目录，返回 Python 风格引用路径 "./screens/assets/image/<cat>/<file>" */
    fun saveProductImage(context: Context, source: File, categoryDirName: String, fileName: String): String {
        val dir = File(imagesDir(context), categoryDirName)
        dir.mkdirs()
        val target = File(dir, fileName)
        source.inputStream().use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        }
        return "./screens/assets/image/$categoryDirName/$fileName"
    }

    fun loadBitmap(context: Context, source: ImageSource): Bitmap? {
        return when (source) {
            is ImageSource.FileSource -> BitmapFactory.decodeFile(source.file.absolutePath)
            is ImageSource.AssetSource -> try {
                context.assets.open(source.path).use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                null
            }
            else -> null
        }
    }

    fun displayUri(source: ImageSource): Any = when (source) {
        is ImageSource.FileSource -> Uri.fromFile(source.file)
        is ImageSource.AssetSource -> "file:///android_asset/${source.path}"
        is ImageSource.UrlSource -> source.url
        ImageSource.Placeholder -> "file:///android_asset/$NO_PIC_ASSET"
    }

    fun deleteIfLocal(context: Context, rawPath: String?) {
        if (rawPath.isNullOrBlank()) return
        if (rawPath.startsWith("http")) return
        if (rawPath.contains("no_pic")) return
        val name = rawPath.trim().substringAfterLast('/')
        if (name.isBlank()) return
        val relative = File(imagesDir(context), rawPath.trim())
        if (relative.exists()) relative.delete()
        val flat = File(imagesDir(context), name)
        if (flat.exists()) flat.delete()
    }
}

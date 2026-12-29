package com.business.shopcart.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.ImageView
import com.business.shopcart.util.ImageSource.AssetSource
import com.business.shopcart.util.ImageSource.FileSource
import com.business.shopcart.util.ImageSource.Placeholder
import com.business.shopcart.util.ImageSource.UrlSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import android.util.LruCache

/** 异步图片加载：20MB LruCache + 协程解码，view.tag 记录 Job 避免列表滚动时错位加载 */
object ImageLoader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cache = LruCache<String, Bitmap>(20 * 1024 * 1024)

    fun load(view: ImageView, rawPath: String?) {
        val context = view.context
        val source = ImageStorage.resolve(context, rawPath)
        val key = when (source) {
            is FileSource -> "file:" + source.file.absolutePath
            is AssetSource -> "asset:" + source.path
            is UrlSource -> "url:" + source.url
            Placeholder -> "asset:" + ImageStorage.NO_PIC_ASSET
        }
        (view.tag as? Job)?.cancel()
        cache.get(key)?.let {
            view.setImageBitmap(it)
            return
        }
        view.setImageBitmap(null)
        val job = scope.launch {
            val bmp = withContext(Dispatchers.IO) { decode(context, source) }
            if (bmp != null) {
                cache.put(key, bmp)
                view.setImageBitmap(bmp)
            }
        }
        view.tag = job
    }

    private fun decode(context: Context, source: ImageSource): Bitmap? {
        return when (source) {
            is FileSource -> BitmapFactory.decodeFile(source.file.absolutePath)
            is AssetSource -> try {
                context.assets.open(source.path).use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                null
            }
            is UrlSource -> try {
                val conn = URL(source.url).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                null
            }
            Placeholder -> try {
                context.assets.open(ImageStorage.NO_PIC_ASSET).use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                null
            }
        } ?: try {
            context.assets.open(ImageStorage.NO_PIC_ASSET).use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            null
        }
    }
}

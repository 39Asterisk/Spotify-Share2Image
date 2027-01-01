package app.share2image.android

import app.share2image.core.TextKey
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.share2image.core.SpotifyLink
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/** 图片的两个出口都在后台运行。保存产生相册文件，分享只提供受限的临时读取地址。 */
internal object ImageOutput {
    private const val FOLDER = "Share2Image"
    const val MIME = "image/png"
    val directory = "${Environment.DIRECTORY_PICTURES}/$FOLDER"

    /** 把已经预览过的位图原样编码。PNG 是无损格式，质量参数不会降低画质。 */
    private fun encode(image: Bitmap, stream: OutputStream) {
        if (!image.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
            throw IOException(TextKey.PNG_FAILED.id)
        }
        stream.flush()
    }

    /** Android 10 及以上通过系统相册写文件，不申请整个存储空间的读写权限。 */
    suspend fun save(context: Context, image: Bitmap, link: SpotifyLink) {
        val resolver = context.contentResolver
        // insert 创建新条目，重名由系统分配新文件名，不会覆盖已有图片。
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "${link.id}.${link.fileTag}.png")
            put(MediaStore.Images.Media.MIME_TYPE, MIME)
            put(MediaStore.Images.Media.RELATIVE_PATH, directory)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException(TextKey.GALLERY_CREATE.id)

        // 图片写完之前对其他应用不可见。只有流已成功关闭，才将它发布给相册。
        var published = false
        try {
            currentCoroutineContext().ensureActive()
            val stream = resolver.openOutputStream(uri, "w") ?: throw IOException(TextKey.GALLERY_OPEN.id)
            stream.use { encode(image, it) }
            currentCoroutineContext().ensureActive()
            val complete = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            if (resolver.update(uri, complete, null, null) != 1) throw IOException(TextKey.GALLERY_WRITE.id)
            published = true
        } finally {
            // 只撤销本次 insert 产生的空条目。清理失败也不要覆盖原来的错误原因。
            if (!published) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: RuntimeException) {
                    // 存储服务暂时不可用时，该记录仍处于系统的待处理状态。
                }
            }
        }
    }

    /** 只清理应用专用分享目录里超过一天的旧图片，避免影响仍在读取的接收应用。 */
    private fun removeExpiredFiles(folder: File) {
        val threshold = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        folder.listFiles()?.forEach { file ->
            if (file.isFile && file.extension == "png" && file.lastModified() < threshold) {
                file.delete()
            }
        }
    }

    /** 使用随机文件名避免两次分享互相覆盖。返回 content:// 地址，不向接收方暴露本机路径。 */
    suspend fun prepareShare(context: Context, image: Bitmap, link: SpotifyLink): Uri {
        val folder = File(context.cacheDir, "share-images")
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException(TextKey.CACHE_CREATE.id)
        removeExpiredFiles(folder)
        val target = File(folder, "${link.id}-${UUID.randomUUID()}.${link.fileTag}.png")
        var ready = false
        try {
            currentCoroutineContext().ensureActive()
            target.outputStream().buffered().use { encode(image, it) }
            currentCoroutineContext().ensureActive()
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.images", target)
            ready = true
            return uri
        } finally {
            // 中途取消或文件写入失败时，只删掉本次请求留下的半成品。
            if (!ready) target.delete()
        }
    }
}

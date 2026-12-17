package app.share2image.android

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.net.toUri
import java.io.File

/**
 * 一个只模拟相册写入过程的接收器。不会安装为系统组件，也不会访问手机相册。
 * 实际 PNG 写入测试自己的临时文件。通过记录调用顺序，验证成功发布和失败清理。
 */
internal class RecordingGallery(
    private val file: File,
    private val expectedName: String,
    private val failPublish: Boolean
) : ContentProvider() {
    private val entry = "content://share2image-test/pending/1".toUri()
    val calls = mutableListOf<String>()

    /** 把生产代码原本会发给系统相册的所有请求交给这个测试对象。 */
    fun isolatedContext(app: Context): Context {
        val isolated = ContentResolver.wrap(this)
        return object : ContextWrapper(app) {
            /** 返回仅连接本测试接收器的解析器，绝不回退到真实相册。 */
            override fun getContentResolver(): ContentResolver = isolated
        }
    }

    /** 测试接收器不需要初始化数据库。 */
    override fun onCreate(): Boolean = true

    /** 只接收 PNG。 */
    override fun getType(uri: Uri): String = "image/png"

    /** 验证新图片处于「尚未发布」状态，且位置和类型都符合界面显示的约定。 */
    override fun insert(uri: Uri, values: ContentValues?): Uri {
        check(uri == MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        checkNotNull(values)
        check(values.getAsInteger(MediaStore.Images.Media.IS_PENDING) == 1)
        check(values.getAsString(MediaStore.Images.Media.RELATIVE_PATH) == "Pictures/Share2Image")
        check(values.getAsString(MediaStore.Images.Media.MIME_TYPE) == "image/png")
        check(values.getAsString(MediaStore.Images.Media.DISPLAY_NAME) == expectedName)
        calls += "创建"
        return entry
    }

    /** 返回临时文件的写入句柄，实际编码和关闭文件仍由应用完成。 */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        check(uri == entry && mode == "w")
        calls += "写入"
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    /** 模拟发布成功或失败。返回零代表没有一条图片记录更新成功。 */
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?
    ): Int {
        check(uri == entry && file.length() > 0)
        check(values?.getAsInteger(MediaStore.Images.Media.IS_PENDING) == 0)
        calls += "发布"
        return if (failPublish) 0 else 1
    }

    /** 任何撤销操作都只能针对本次测试创建的记录。 */
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        check(uri == entry)
        calls += "撤销"
        return if (file.delete()) 1 else 0
    }

    /** 保存图片无需扫描用户相册，若出现额外查询，直接让本次测试失败。 */
    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? = error("不需要查询用户的图片")
}

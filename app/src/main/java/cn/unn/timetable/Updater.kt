package cn.unn.timetable

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 应用内更新：查仓库根目录 version.json（与 versionCode 一起递增提交），
 * 有新版就在 App 内下载 Releases 的 APK 并拉起安装，不用去网页下载。
 * 下载完先校验 APK 的 versionCode 确实比当前新（防止新版还在打包、
 * Releases 里还是旧包时装了个寂寞），校验不过提示稍后再试。
 */
object Updater {

    private const val VERSION_URL =
        "https://raw.githubusercontent.com/822782226-ship-it/unn-timetable/main/version.json"
    private const val DEFAULT_APK_URL =
        "https://github.com/822782226-ship-it/unn-timetable/releases/latest/download/unn-timetable.apk"

    fun currentVersionCode(activity: Activity): Long {
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    }

    fun currentVersionName(activity: Activity): String =
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: ""

    /** manual=false 时静默检查，只有发现新版才弹窗。 */
    fun check(activity: Activity, manual: Boolean) {
        thread {
            try {
                val conn = URL("$VERSION_URL?t=${System.currentTimeMillis()}")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                conn.setRequestProperty("User-Agent", "unn-timetable")
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(text)
                val remoteCode = json.optLong("versionCode", 0)
                val remoteName = json.optString("versionName", "")
                val apkUrl = json.optString("apkUrl", DEFAULT_APK_URL)
                val notes = json.optString("notes", "")
                val localCode = currentVersionCode(activity)
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    when {
                        remoteCode > localCode -> AlertDialog.Builder(activity)
                            .setTitle("发现新版 v$remoteName")
                            .setMessage(
                                (if (notes.isNotEmpty()) notes + "\n\n" else "") +
                                    "点「立即更新」在应用内下载安装，不用去网页。"
                            )
                            .setPositiveButton("立即更新") { _, _ ->
                                downloadAndInstall(activity, apkUrl, remoteCode)
                            }
                            .setNegativeButton("以后再说", null)
                            .show()
                        manual -> Toast.makeText(
                            activity,
                            "已是最新版 v${currentVersionName(activity)}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: Exception) {
                if (manual) activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) Toast.makeText(
                        activity, "检查更新失败，看看网络再试", Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun downloadAndInstall(activity: Activity, apkUrl: String, remoteCode: Long) {
        if (Build.VERSION.SDK_INT >= 26 &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            AlertDialog.Builder(activity)
                .setTitle("需要允许安装")
                .setMessage("先允许南院课表安装应用，回来再点一次「检查更新」。")
                .setPositiveButton("去设置") { _, _ ->
                    activity.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")
                        )
                    )
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        val progress = TextView(activity).apply {
            text = "正在下载新版… 0%"
            textSize = 15f
            setPadding(60, 40, 60, 40)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("应用内更新")
            .setView(progress)
            .setCancelable(false)
            .show()
        thread {
            try {
                val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                val tmp = File(dir, "unn-timetable.apk.tmp")
                val apk = File(dir, "unn-timetable.apk")
                val conn = URL(apkUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "unn-timetable")
                val total = conn.contentLengthLong
                var done = 0L
                conn.inputStream.use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                activity.runOnUiThread { progress.text = "正在下载新版… $pct%" }
                            }
                        }
                    }
                }
                if (apk.exists()) apk.delete()
                tmp.renameTo(apk)
                // 校验下载到的确实是新版（新版可能还在打包，Releases 里暂时是旧包）
                val archive = activity.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
                val archiveCode = when {
                    archive == null -> 0L
                    Build.VERSION.SDK_INT >= 28 -> archive.longVersionCode
                    else -> @Suppress("DEPRECATION") archive.versionCode.toLong()
                }
                activity.runOnUiThread {
                    dialog.dismiss()
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (archiveCode <= currentVersionCode(activity)) {
                        AlertDialog.Builder(activity)
                            .setTitle("新版还在打包")
                            .setMessage("安装包还没打包好，等几分钟再点「检查更新」。")
                            .setPositiveButton("知道了", null)
                            .show()
                        return@runOnUiThread
                    }
                    val uri = Uri.parse("content://${activity.packageName}.fileprovider/unn-timetable.apk")
                    activity.startActivity(
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                    Intent.FLAG_ACTIVITY_NEW_TASK
                            )
                        }
                    )
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    dialog.dismiss()
                    if (!activity.isFinishing && !activity.isDestroyed) Toast.makeText(
                        activity, "下载失败：${e.message}", Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
}

/** 把 cacheDir/updates 里的 APK 以 content:// 形式给系统安装器（免 androidx FileProvider）。 */
class UpdateFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun fileFor(uri: Uri): File {
        val dir = File(context!!.cacheDir, "updates")
        val file = File(dir, uri.lastPathSegment ?: "")
        require(file.canonicalPath.startsWith(dir.canonicalPath)) { "bad path" }
        return file
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val file = fileFor(uri)
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf(file.name, file.length()))
        }
    }

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}

package haus.media.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import haus.media.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads inside the app's own process. Android 17 blocks the system download
 * service from reaching servers on the local network.
 */
internal class DownloadCoroutineWorker(
    context: Context,
    workerParameters: WorkerParameters,
) : CoroutineWorker(context, workerParameters) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val downloadUrl = inputData.getString(URL_KEY) ?: return@withContext Result.failure()
            val targetFile = File(inputData.getString(PATH_KEY) ?: return@withContext Result.failure())
            showProgressNotification(0)
            try {
                if (transferFile(downloadUrl, targetFile)) Result.success() else Result.failure()
            } catch (_: IOException) {
                Result.retry()
            }
        }

    private suspend fun transferFile(
        downloadUrl: String,
        targetFile: File,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val partialFile = partialFileFor(targetFile)
            val etagFile = etagFileFor(targetFile)
            val knownEtag = etagFile.takeIf { it.isFile }?.readText()
            val resumeOffset = if (knownEtag == null) 0 else partialFile.length()
            val connection = URL(downloadUrl).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = false
                if (knownEtag != null && resumeOffset > 0) {
                    connection.setRequestProperty("Range", "bytes=$resumeOffset-")
                    connection.setRequestProperty("If-Range", knownEtag)
                }
                val statusCode = connection.responseCode
                if (statusCode == 416) partialFile.delete()
                if (statusCode == 416 || statusCode >= 500) throw IOException("Try again")
                if (statusCode != 200 && statusCode != 206) return@withContext false
                val isResumed = statusCode == 206
                if (!isResumed) {
                    partialFile.delete()
                    val freshEtag = connection.getHeaderField("ETag")
                    if (freshEtag == null) etagFile.delete() else etagFile.writeText(freshEtag)
                }
                val contentLength = connection.contentLengthLong
                if (contentLength > targetFile.parentFile!!.usableSpace) return@withContext false
                var bytesDownloaded = if (isResumed) resumeOffset else 0
                val totalBytes = if (contentLength < 0) 0 else bytesDownloaded + contentLength
                var lastPercent = 0
                connection.inputStream.use { inputStream ->
                    FileOutputStream(partialFile, isResumed).use { outputStream ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            val bytesRead = inputStream.read(buffer)
                            // Checked after the blocking read so a cancelled download stops writing.
                            ensureActive()
                            if (bytesRead < 0) break
                            outputStream.write(buffer, 0, bytesRead)
                            bytesDownloaded += bytesRead
                            val nextPercent = if (totalBytes > 0) (bytesDownloaded * 100 / totalBytes).toInt() else 0
                            if (nextPercent != lastPercent) {
                                lastPercent = nextPercent
                                setProgress(workDataOf(PERCENT_KEY to lastPercent))
                                showProgressNotification(lastPercent)
                            }
                        }
                    }
                }
                if (bytesDownloaded < totalBytes || !partialFile.renameTo(targetFile)) {
                    throw IOException("Incomplete download")
                }
                etagFile.delete()
                true
            } finally {
                connection.disconnect()
            }
        }

    private suspend fun showProgressNotification(percent: Int) {
        val notificationManager = applicationContext.getSystemService(NotificationManager::class.java)!!
        val channelName = applicationContext.getString(R.string.download_channel_name)
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, channelName, NotificationManager.IMPORTANCE_LOW),
        )
        val notification =
            Notification
                .Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.haus_mono)
                .setContentTitle(inputData.getString(NAME_KEY))
                .setProgress(100, percent, percent == 0)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build()
        val notificationId = inputData.getString(PATH_KEY).hashCode()
        // Android can refuse a foreground start from the background. The download still runs and resumes.
        runCatching {
            setForeground(
                if (Build.VERSION.SDK_INT >= 29) {
                    ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    ForegroundInfo(notificationId, notification)
                },
            )
        }
    }

    companion object {
        const val URL_KEY = "url"
        const val PATH_KEY = "path"
        const val NAME_KEY = "name"
        const val PERCENT_KEY = "percent"
        private const val CHANNEL_ID = "downloads"

        fun partialFileFor(targetFile: File) = File(targetFile.path + ".part")

        fun etagFileFor(targetFile: File) = File(targetFile.path + ".etag")
    }
}

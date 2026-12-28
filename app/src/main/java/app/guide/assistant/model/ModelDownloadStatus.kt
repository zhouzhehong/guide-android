package app.guide.assistant.model

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context

data class ModelDownloadSnapshot(
    val status: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val error: String?
) {
    val progress: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }

    val isActive: Boolean
        get() = status == ModelDownloadStatus.QUEUED || status == ModelDownloadStatus.RUNNING
}

object ModelDownloadStatus {
    const val IDLE = "idle"
    const val QUEUED = "queued"
    const val RUNNING = "running"
    const val PAUSED = "paused"
    const val COMPLETED = "completed"
    const val FAILED = "failed"

    private const val PREFS = "guide_model_download"
    private const val KEY_STATUS = "status"
    private const val KEY_DOWNLOADED = "downloaded"
    private const val KEY_TOTAL = "total"
    private const val KEY_ERROR = "error"

    fun read(context: Context): ModelDownloadSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return ModelDownloadSnapshot(
            status = prefs.getString(KEY_STATUS, IDLE) ?: IDLE,
            downloadedBytes = prefs.getLong(KEY_DOWNLOADED, 0L),
            totalBytes = prefs.getLong(KEY_TOTAL, 0L),
            error = prefs.getString(KEY_ERROR, null)
        )
    }

    fun write(
        context: Context,
        status: String,
        downloadedBytes: Long = 0L,
        totalBytes: Long = 0L,
        error: String? = null
    ) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_STATUS, status)
            .putLong(KEY_DOWNLOADED, downloadedBytes.coerceAtLeast(0L))
            .putLong(KEY_TOTAL, totalBytes.coerceAtLeast(0L))
            .putString(KEY_ERROR, error?.take(240))
            .apply()
    }
}

object ModelDownloadScheduler {
    const val JOB_ID = 0x47554944 // "GUID"
    private const val ESTIMATED_DOWNLOAD_BYTES = 3_100_000_000L

    fun enqueue(context: Context): Int {
        val appContext = context.applicationContext
        val scheduler = appContext.getSystemService(JobScheduler::class.java)
            ?: throw IllegalStateException("JobScheduler is unavailable.")

        // Includes both waiting and currently executing jobs.
        val alreadyScheduled = scheduler.getPendingJobsInAllNamespaces()
            .values
            .asSequence()
            .flatten()
            .any { it.id == JOB_ID }
        val previous = ModelDownloadStatus.read(appContext)
        if (alreadyScheduled) {
            if (previous.status != ModelDownloadStatus.RUNNING) {
                ModelDownloadStatus.write(
                    appContext,
                    ModelDownloadStatus.QUEUED,
                    previous.downloadedBytes,
                    previous.totalBytes
                )
            }
            return JobScheduler.RESULT_SUCCESS
        }

        ModelDownloadStatus.write(
            appContext,
            ModelDownloadStatus.QUEUED,
            previous.downloadedBytes,
            previous.totalBytes
        )

        val job = JobInfo.Builder(
            JOB_ID,
            ComponentName(appContext, ModelDownloadJobService::class.java)
        )
            .setUserInitiated(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setEstimatedNetworkBytes(ESTIMATED_DOWNLOAD_BYTES, 0L)
            .build()

        val result = scheduler.schedule(job)
        if (result != JobScheduler.RESULT_SUCCESS) {
            ModelDownloadStatus.write(
                appContext,
                ModelDownloadStatus.FAILED,
                error = "Android did not accept the background download job."
            )
        }
        return result
    }
}

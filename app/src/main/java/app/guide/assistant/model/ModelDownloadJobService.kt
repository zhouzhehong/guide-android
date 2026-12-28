package app.guide.assistant.model

import android.app.NotificationManager
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ModelDownloadJobService : JobService() {
    @Volatile
    private var stopRequested = false

    private var workerScope: CoroutineScope? = null
    private var worker: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        stopRequested = false
        ModelDownloadNotifications.ensureChannel(this)

        val previous = ModelDownloadStatus.read(this)
        ModelDownloadStatus.write(
            this,
            ModelDownloadStatus.RUNNING,
            previous.downloadedBytes,
            previous.totalBytes
        )
        updateJobNotification(
            params,
            ModelDownloadNotifications.progress(
                this,
                previous.downloadedBytes,
                previous.totalBytes
            )
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        workerScope = scope
        worker = scope.launch {
            var lastDownloaded = previous.downloadedBytes
            var lastTotal = previous.totalBytes
            var lastPublishedAt = 0L
            var lastPublishedPercent = -1

            try {
                val installer = ModelScopeModelInstaller(applicationContext)
                if (installer.isInstalled()) {
                    lastDownloaded = lastTotal
                    ModelDownloadStatus.write(
                        applicationContext,
                        ModelDownloadStatus.COMPLETED,
                        lastDownloaded,
                        lastTotal
                    )
                    updateJobNotification(params, ModelDownloadNotifications.completed(this@ModelDownloadJobService))
                } else {
                    installer.install { downloaded, total ->
                        lastDownloaded = downloaded
                        lastTotal = total
                        val now = SystemClock.elapsedRealtime()
                        val percent = if (total > 0L) {
                            ((downloaded.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                        } else {
                            -1
                        }
                        if (percent != lastPublishedPercent || now - lastPublishedAt >= 1_000L) {
                            ModelDownloadStatus.write(
                                applicationContext,
                                ModelDownloadStatus.RUNNING,
                                downloaded,
                                total
                            )
                            updateJobNotification(
                                params,
                                ModelDownloadNotifications.progress(this@ModelDownloadJobService, downloaded, total)
                            )
                            lastPublishedAt = now
                            lastPublishedPercent = percent
                        }
                    }

                    if (!stopRequested) {
                        ModelDownloadStatus.write(
                            applicationContext,
                            ModelDownloadStatus.COMPLETED,
                            lastDownloaded,
                            lastTotal
                        )
                        updateJobNotification(
                            params,
                            ModelDownloadNotifications.completed(this@ModelDownloadJobService)
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                if (!stopRequested) {
                    val message = exception.message
                        ?.take(240)
                        ?.ifBlank { null }
                        ?: exception.javaClass.simpleName
                    ModelDownloadStatus.write(
                        applicationContext,
                        ModelDownloadStatus.FAILED,
                        lastDownloaded,
                        lastTotal,
                        message
                    )
                    updateJobNotification(
                        params,
                        ModelDownloadNotifications.failed(this@ModelDownloadJobService, message)
                    )
                }
            } finally {
                if (!stopRequested) {
                    jobFinished(params, false)
                }
                worker = null
                workerScope = null
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopRequested = true
        val snapshot = ModelDownloadStatus.read(this)
        if (snapshot.status != ModelDownloadStatus.COMPLETED) {
            ModelDownloadStatus.write(
                this,
                ModelDownloadStatus.PAUSED,
                snapshot.downloadedBytes,
                snapshot.totalBytes
            )
            runCatching {
                NotificationManager::class.java.let { managerClass ->
                    getSystemService(managerClass)?.notify(
                        ModelDownloadNotifications.NOTIFICATION_ID,
                        ModelDownloadNotifications.paused(
                            this,
                            snapshot.downloadedBytes,
                            snapshot.totalBytes
                        )
                    )
                }
            }
        }
        worker?.cancel()
        worker = null
        workerScope?.cancel()
        workerScope = null
        return true
    }

    override fun onDestroy() {
        stopRequested = true
        worker?.cancel()
        workerScope?.cancel()
        worker = null
        workerScope = null
        super.onDestroy()
    }

    private fun updateJobNotification(params: JobParameters, notification: android.app.Notification) {
        if (!stopRequested) {
            runCatching {
                setNotification(
                    params,
                    ModelDownloadNotifications.NOTIFICATION_ID,
                    notification,
                    JOB_END_NOTIFICATION_POLICY_DETACH
                )
            }
        }
    }
}

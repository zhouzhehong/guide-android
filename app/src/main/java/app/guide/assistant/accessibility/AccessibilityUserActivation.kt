package app.guide.assistant.accessibility

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Persisted user intent to keep Guide's accessibility stack available in the background.
 *
 * This flag is deliberately stored in a small file guarded by an OS file lock. The main UI and
 * the isolated :a11y process have separate SharedPreferences caches, so SharedPreferences is
 * not a reliable cross-process source of truth for this lifecycle gate.
 *
 * Missing, unreadable, or malformed state always means "not activated".
 */
internal object AccessibilityUserActivation {
    private const val STATE_FILE_NAME = "guide-accessibility-user-activation"
    private const val LOCK_FILE_NAME = "guide-accessibility-user-activation.lock"
    private const val ACTIVE_VALUE = 1
    private const val INACTIVE_VALUE = 0

    private val processLock = Any()

    fun isActivated(context: Context): Boolean = synchronized(processLock) {
        runCatching {
            withStateFileLock(context.applicationContext) { stateFile ->
                if (!stateFile.isFile || stateFile.length() != 1L) {
                    false
                } else {
                    RandomAccessFile(stateFile, "r").use { it.read() == ACTIVE_VALUE }
                }
            }
        }.getOrDefault(false)
    }

    /**
     * Returns false when the activation state could not be durably written. Callers must fail
     * closed and must not start the foreground service in that case.
     */
    fun setActivated(context: Context, activated: Boolean): Boolean = synchronized(processLock) {
        runCatching {
            withStateFileLock(context.applicationContext) { stateFile ->
                RandomAccessFile(stateFile, "rw").use { file ->
                    file.setLength(0L)
                    file.write(if (activated) ACTIVE_VALUE else INACTIVE_VALUE)
                    file.fd.sync()
                }
            }
            true
        }.getOrDefault(false)
    }

    private fun <T> withStateFileLock(context: Context, action: (File) -> T): T {
        val directory = context.filesDir
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Could not access Guide private files directory")
        }

        val lockFile = File(directory, LOCK_FILE_NAME)
        RandomAccessFile(lockFile, "rw").use { lockHandle ->
            val fileLock = lockHandle.channel.lock()
            try {
                return action(File(directory, STATE_FILE_NAME))
            } finally {
                fileLock.release()
            }
        }
    }
}

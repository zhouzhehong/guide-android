package app.guide.assistant.model

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/**
 * Downloads the official Qwen3.5-4B-MNN package from ModelScope.
 * Model files remain in app-private storage and are never bundled into the APK.
 * Each file uses HTTP Range resume and repository SHA-256 verification when available.
 */
class ModelScopeModelInstaller(context: Context) {
    private val modelRoot = File(context.filesDir, "models/qwen3.5-4b-mnn")
    private val marker = File(modelRoot, ".guide-model-complete")
    private val repositoryId = "MNN/Qwen3.5-4B-MNN"
    private val revision = "master"
    private val listingUrl =
        "https://modelscope.cn/api/v1/models/$repositoryId/repo/files?Revision=$revision&Recursive=true"

    private val requiredFiles = setOf(
        "config.json", "llm.mnn", "llm.mnn.json", "llm.mnn.weight", "llm_config.json",
        "tokenizer.txt", "visual.mnn", "visual.mnn.weight"
    )

    suspend fun isInstalled(): Boolean = withContext(Dispatchers.IO) {
        isInstalledBlocking()
    }

    suspend fun install(onProgress: (downloaded: Long, total: Long) -> Unit) =
        withContext(Dispatchers.IO) {
            modelRoot.mkdirs()
            val files = fetchFileList()
            val selected = files.filter { it.path != "README.md" && it.path != ".gitattributes" }
            val missing = requiredFiles - selected.map { it.path }.toSet()
            if (missing.isNotEmpty()) throw IOException("Missing required model files: $missing")

            val totalBytes = selected.sumOf { it.size }
            var completedBytes = 0L
            onProgress(0L, totalBytes)

            selected.forEach { remoteFile ->
                var attempt = 0
                while (true) {
                    try {
                        downloadOne(remoteFile) { current ->
                            onProgress(completedBytes + current, totalBytes)
                        }
                        break
                    } catch (failure: IOException) {
                        val message = failure.message.orEmpty()
                        val permanentHttpError = Regex("HTTP (400|401|403|404|410)")
                            .containsMatchIn(message)
                        if (permanentHttpError || attempt >= 3) {
                            throw IOException(
                                "Could not download ${remoteFile.path} after ${attempt + 1} attempt(s): ${message}",
                                failure
                            )
                        }
                        delay(1_000L shl attempt)
                        attempt += 1
                    }
                }
                completedBytes += remoteFile.size
                onProgress(completedBytes, totalBytes)
            }

            marker.writeText(
                JSONObject()
                    .put("repository", repositoryId)
                    .put("revision", revision)
                    .put("installedAt", System.currentTimeMillis())
                    .put("fileCount", selected.size)
                    .put("totalBytes", totalBytes)
                    .toString(),
                Charsets.UTF_8
            )
            if (!isInstalledBlocking()) {
                marker.delete()
                throw IOException("Model package verification failed.")
            }
        }

    suspend fun delete() = withContext(Dispatchers.IO) {
        modelRoot.deleteRecursively()
    }

    fun modelDirectoryPath(): String = modelRoot.absolutePath

    private fun isInstalledBlocking(): Boolean {
        if (!marker.isFile) return false
        return requiredFiles.all { name ->
            File(modelRoot, name).let { it.isFile && it.length() > 0L }
        }
    }

    private data class RemoteFile(val path: String, val size: Long, val sha256: String?)

    private fun fetchFileList(): List<RemoteFile> {
        val connection = openGet(listingUrl, requestLabel = "ModelScope file-list request")
        try {
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(body)
            val data = root.opt("Data")?.takeUnless { it == JSONObject.NULL }
                ?: root.opt("data")?.takeUnless { it == JSONObject.NULL }
                ?: throw IOException("ModelScope returned no file metadata.")
            val files = when (data) {
                is org.json.JSONArray -> data
                is JSONObject -> data.optJSONArray("Files") ?: data.optJSONArray("files")
                    ?: throw IOException("ModelScope returned an invalid file list.")
                else -> throw IOException("ModelScope returned an unsupported file-list format.")
            }

            val result = ArrayList<RemoteFile>(files.length())
            for (index in 0 until files.length()) {
                val item = files.optJSONObject(index) ?: continue
                val type = item.optString("Type", item.optString("type", "blob"))
                if (type.equals("tree", ignoreCase = true)) continue

                val path = item.optString("Path", item.optString("path", "")).trim()
                val size = item.optLong("Size", item.optLong("size", -1L))
                if (path.isEmpty() || size < 0L) continue
                if (path.contains('/') || path.contains('\\') || path == "." || path == "..") {
                    throw IOException("Unexpected model file path.")
                }

                val rawHash = item.optString("Sha256", item.optString("sha256", ""))
                val hash = rawHash.takeIf { it.matches(Regex("(?i)[0-9a-f]{64}")) }
                    ?.lowercase(Locale.ROOT)
                result += RemoteFile(path, size, hash)
            }
            if (result.isEmpty()) throw IOException("ModelScope returned an empty file list.")
            return result
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadOne(remote: RemoteFile, onFileProgress: (Long) -> Unit) {
        currentCoroutineContext().ensureActive()
        val target = File(modelRoot, remote.path)
        val partial = File(modelRoot, remote.path + ".part")

        if (target.isFile && target.length() == remote.size && hashMatches(target, remote.sha256)) {
            onFileProgress(remote.size)
            return
        }
        if (target.exists()) target.delete()
        if (partial.length() > remote.size) partial.delete()

        if (partial.isFile && partial.length() == remote.size) {
            if (hashMatches(partial, remote.sha256)) {
                if (target.exists()) target.delete()
                if (!partial.renameTo(target)) throw IOException("Could not finalize " + remote.path)
                onFileProgress(remote.size)
                return
            }
            partial.delete()
        }

        val offset = partial.length()
        val encodedPath = URLEncoder.encode(remote.path, "UTF-8")
        val downloadUrl = "https://modelscope.cn/api/v1/models/$repositoryId/repo" +
            "?Revision=$revision&FilePath=$encodedPath"
        val connection = openGet(
            downloadUrl,
            offset.takeIf { it > 0L },
            "ModelScope download for ${remote.path}"
        )
        try {
            val status = connection.responseCode
            val append = status == HttpURLConnection.HTTP_PARTIAL
            if (status != HttpURLConnection.HTTP_OK && !append) {
                throw IOException("ModelScope download failed (HTTP $status).")
            }
            if (offset > 0L && !append) partial.delete()
            val initialOffset = if (append) offset else 0L

            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(partial, append).use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var currentFileBytes = initialOffset
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        output.write(buffer, 0, count)
                        currentFileBytes += count
                        onFileProgress(currentFileBytes)
                    }
                    output.fd.sync()
                }
            }

            if (!partial.isFile || partial.length() != remote.size) {
                throw IOException("Downloaded file size mismatch: " + remote.path)
            }
            if (!hashMatches(partial, remote.sha256)) {
                partial.delete()
                throw IOException("SHA-256 verification failed: " + remote.path)
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) throw IOException("Could not finalize " + remote.path)
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun hashMatches(file: File, expected: String?): Boolean {
        if (expected.isNullOrBlank()) return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expected, ignoreCase = true)
    }

    private fun openGet(
        url: String,
        rangeStart: Long? = null,
        requestLabel: String = "ModelScope request"
    ): HttpURLConnection {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Guide-Android/0.2")
            setRequestProperty("Accept-Encoding", "identity")
            if (rangeStart != null) setRequestProperty("Range", "bytes=$rangeStart-")
        }
        val status = connection.responseCode
        if (status !in 200..299) {
            connection.disconnect()
            throw IOException("$requestLabel failed (HTTP $status).")
        }
        return connection
    }
}

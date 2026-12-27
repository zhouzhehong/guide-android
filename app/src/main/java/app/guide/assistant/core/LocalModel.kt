package app.guide.assistant.core

/** Metadata for a model offered by the future in-app catalogue. */
data class LocalModel(
    val id: String,
    val displayName: String,
    val version: String,
    val format: String,
    val downloadSizeBytes: Long,
    val sha256: String,
    val downloadUrl: String
)

/**
 * Model weights will live in app-private storage, outside the APK.
 * The repository implementation will add resumable downloads and SHA-256 verification.
 */
interface LocalModelRepository {
    suspend fun availableModels(): List<LocalModel>
    suspend fun installedModels(): List<LocalModel>
    suspend fun download(model: LocalModel, onProgress: (downloaded: Long, total: Long) -> Unit)
    suspend fun verify(model: LocalModel): Boolean
    suspend fun activate(modelId: String)
    suspend fun delete(modelId: String)
}

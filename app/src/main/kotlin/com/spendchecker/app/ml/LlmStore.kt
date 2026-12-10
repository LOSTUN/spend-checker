package com.spendchecker.app.ml

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.spendchecker.app.SafeLog
import com.spendchecker.core.llm.LlmModel
import com.spendchecker.core.llm.OnnxTextGenerator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The optional AI summary model (docs/LLM_BAKEOFF.md: Qwen3-0.6B). Not in the APK: a tester copies
 * `spendchecker-llm-qwen3-0.6b.zip` (made by scripts/fetch_llm.sh) to the phone and picks it with the system
 * file picker, so no storage permission is needed.
 *
 * Import is strict: only the four expected files are read from the zip (no paths, nothing else), and every
 * file's SHA-256 must equal the value pinned here. A different or damaged file is rejected before it is used.
 * The model lives in the app's private storage and goes away with "Remove" or an uninstall.
 */
@Singleton
class LlmStore @Inject constructor(@ApplicationContext private val context: Context) {
    sealed interface Status {
        data object None : Status
        data class Importing(val percent: Int) : Status
        data class Ready(val id: String, val bytes: Long) : Status
        data class Failed(val message: String) : Status
    }

    private val root = File(context.filesDir, "llm")
    private val current = File(root, "current")
    private val incoming = File(root, "incoming")
    private val mutex = Mutex()
    private val _status = MutableStateFlow(readStatus())
    val status: StateFlow<Status> = _status.asStateFlow()

    /** The installed model, or null. */
    fun installed(): Installed? = (status.value as? Status.Ready)?.let { Installed(it.id, LlmModel(current)) }
    data class Installed(val id: String, val model: LlmModel) {
        fun open(): OnnxTextGenerator = model.open(threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
    }

    private fun readStatus(): Status = runCatching {
        val manifest = File(current, MANIFEST)
        if (!manifest.exists()) return Status.None
        val id = Json.parseToJsonElement(manifest.readText()).jsonObject.getValue("id").jsonPrimitive.content
        if (id !in PINNED || FILES.any { !File(current, it).exists() }) Status.None
        else Status.Ready(id, current.listFiles().orEmpty().sumOf { it.length() })
    }.getOrDefault(Status.None)

    suspend fun import(uri: Uri) = mutex.withLock {
        withContext(Dispatchers.IO) {
            _status.value = Status.Importing(0)
            incoming.deleteRecursively(); incoming.mkdirs()
            val result = runCatching {
                // Android itself refuses zips with "../" paths (ZipException): same answer as any wrong file.
                try { unpackAndCheck(uri) } catch (e: java.util.zip.ZipException) { throw ImportProblem("That isn't the Spend Checker AI model file.") }
            }
            result.onSuccess { id ->
                current.deleteRecursively()
                check(incoming.renameTo(current)) { "could not move the model into place" }
                _status.value = readStatus()
                SafeLog.d("AI model imported: $id")
            }.onFailure { e ->
                incoming.deleteRecursively()
                _status.value = Status.Failed(e.message?.takeIf { e is ImportProblem } ?: "Couldn't add the AI model. Please try again.")
                SafeLog.d("AI model import failed (${e.javaClass.simpleName})")
            }
        }
    }

    suspend fun remove() = mutex.withLock {
        withContext(Dispatchers.IO) { root.deleteRecursively() }
        _status.value = Status.None
    }

    /** After an error, back to whatever is installed. */
    fun dismissError() { _status.value = readStatus() }

    private class ImportProblem(message: String) : Exception(message)

    private fun unpackAndCheck(uri: Uri): String {
        val resolver = context.contentResolver
        val total = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        } ?: 0L
        val free = context.filesDir.usableSpace
        if (total > 0 && free < total + SPACE_MARGIN) {
            throw ImportProblem("Not enough free space: the AI model needs about ${gb(total + SPACE_MARGIN)} GB, the phone has ${gb(free)} GB free.")
        }
        val hashes = HashMap<String, String>()
        var read = 0L
        val input = resolver.openInputStream(uri) ?: throw ImportProblem("Couldn't open that file.")
        ZipInputStream(input.buffered(1 shl 16)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory || name !in FILES) throw ImportProblem("That isn't the Spend Checker AI model file (unexpected \"${name.take(40)}\").")
                if (name in hashes) throw ImportProblem("That file is damaged (\"$name\" twice).")
                val digest = MessageDigest.getInstance("SHA-256")
                DigestOutputStream(File(incoming, name).outputStream().buffered(1 shl 16), digest).use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = zip.read(buf); if (n < 0) break
                        out.write(buf, 0, n); read += n
                        if (total > 0) _status.value = Status.Importing((read * 100 / total).toInt().coerceIn(0, 99))
                    }
                }
                hashes[name] = digest.digest().joinToString("") { "%02x".format(it) }
            }
        }
        if (!hashes.keys.containsAll(FILES)) throw ImportProblem("That file is incomplete. Copy the whole zip to the phone again.")
        val id = Json.parseToJsonElement(File(incoming, MANIFEST).readText()).jsonObject["id"]?.jsonPrimitive?.content
        val pinned = PINNED[id] ?: throw ImportProblem("This app version doesn't support that AI model.")
        pinned.forEach { (file, sha) -> if (hashes[file] != sha) throw ImportProblem("That file is damaged or changed (\"$file\" doesn't match). Copy it again.") }
        return id!!
    }

    private fun gb(bytes: Long) = "%.1f".format(bytes / 1e9)

    companion object {
        private const val MANIFEST = "manifest.json"
        private val FILES = setOf(MANIFEST, "model.onnx", "tokenizer.json", "config.json")
        private const val SPACE_MARGIN = 200_000_000L

        /** Models this version accepts, with SHA-256 per file (models/qwen3-0.6b.sha256). */
        val PINNED: Map<String, Map<String, String>> = mapOf(
            "qwen3-0.6b-int8" to mapOf(
                "model.onnx" to "d93222c672992a398eeea3a4a1ca025738efd9a18ba5f1691419ff8ae23a8e75",
                "tokenizer.json" to "e7a95fce95bf5b0946d0ddb3f9d7caa030b7e850bbe92b0edb26bcf563e9f3d5",
                "config.json" to "8a04114ba59cc42b47d804d35d1d5c61d746ae4634f41f796768c6e302d39b9e",
            ),
        )
    }
}

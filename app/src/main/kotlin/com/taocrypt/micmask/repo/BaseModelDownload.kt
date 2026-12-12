package com.taocrypt.micmask.repo

import android.content.Context
import com.taocrypt.micmask.ModelStore
import com.taocrypt.micmask.writeAtomic
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.DigestOutputStream
import java.security.MessageDigest

internal object BaseModelDownload {
    const val ID = "base-models"

    fun install(ctx: Context, progress: (Float, String) -> Unit) {
        val manifest = ctx.assets.open("base-models.json").bufferedReader().use { JSONObject(it.readText()) }
        val source = manifest.getString("source")
        val partSize = manifest.getLong("partSize")
        val entries = manifest.getJSONArray("models")
        val missing = (0 until entries.length()).map(entries::getJSONObject).filter {
            ModelStore.locate(ctx, it.getString("name")) == null
        }
        val total = missing.sumOf { it.getLong("size") }.coerceAtLeast(1L)
        val staging = File(ctx.filesDir, "base-model-downloads")
        var done = 0L

        for (model in missing) {
            val name = model.getString("name")
            require(name == ModelStore.HUBERT || name == ModelStore.RMVPE)
            val size = model.getLong("size")
            val parts = model.getJSONArray("parts")
            val files = (0 until parts.length()).map { index ->
                val digest = parts.getString(index)
                val bytes = minOf(partSize, size - index * partSize)
                val suffix = index.toString().padStart(2, '0')
                val file = File(staging, "$name.$suffix")
                ModelRepo.downloadDirect(listOf("$source/$digest?name=base__${name}.p$suffix"), file, digest, bytes) { fraction ->
                    progress((done + bytes * fraction) / total, name)
                }
                done += bytes
                file
            }

            writeAtomic(File(ModelStore.internalDir(ctx), name)) { temporary ->
                val digest = MessageDigest.getInstance("SHA-256")
                DigestOutputStream(temporary.outputStream(), digest).use { out ->
                    for (file in files) file.inputStream().use { it.copyTo(out) }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (temporary.length() != size || actual != model.getString("sha256")) {
                    throw IOException("$name: SHA-256 or size mismatch")
                }
            }
            files.forEach { it.delete() }
        }
        progress(1f, "")
    }
}

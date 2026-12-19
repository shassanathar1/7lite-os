package com.example.lite7  // TODO: change to your package

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads Wine/rootfs data on first run using the manifest.json
 * produced by the GitHub workflow. Resumable, SHA-256 verified.
 */
object FirstRunDownloader {

    // "latest" always points to the newest non-prerelease release.
    private const val MANIFEST_URL =
        "https://github.com/shassanathar1/7lite-os/releases/latest/download/manifest.json"

    fun dataDir(ctx: Context) = File(ctx.getExternalFilesDir(null), "contents")

    fun isInstalled(ctx: Context): Boolean =
        File(dataDir(ctx), ".complete").exists()

    /** onProgress(fileName, bytesDone, bytesTotal, fileIndex, fileCount) */
    suspend fun run(
        ctx: Context,
        onProgress: (String, Long, Long, Int, Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        val dir = dataDir(ctx).apply { mkdirs() }
        val manifest = JSONObject(fetchText(MANIFEST_URL))
        val assets = manifest.getJSONArray("assets")

        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val name = a.getString("fileName")
            val size = a.getLong("sizeBytes")
            val sha = a.getString("sha256")
            val url = a.getString("downloadUrl")
            val target = File(dir, name)

            if (target.exists() && target.length() == size && sha256(target) == sha) {
                onProgress(name, size, size, i + 1, assets.length())
                continue
            }

            download(url, File(dir, "$name.part"), size) { done ->
                onProgress(name, done, size, i + 1, assets.length())
            }
            val part = File(dir, "$name.part")
            check(sha256(part) == sha) { "Checksum mismatch for $name" }
            check(part.renameTo(target)) { "Could not finalize $name" }
        }
        File(dir, ".complete").writeText(manifest.getString("version"))
    }

    private fun fetchText(url: String): String {
        val c = open(url)
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun open(url: String, rangeFrom: Long = 0): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true   // GitHub redirects to a CDN
        if (rangeFrom > 0) c.setRequestProperty("Range", "bytes=$rangeFrom-")
        return c
    }

    private fun download(url: String, part: File, total: Long, onBytes: (Long) -> Unit) {
        var attempts = 0
        while (true) {
            try {
                var have = if (part.exists()) part.length() else 0L
                if (have > total) { part.delete(); have = 0 }
                if (have == total) return
                val c = open(url, have)
                val resumed = c.responseCode == 206
                if (!resumed) have = 0          // server ignored Range: restart
                RandomAccessFile(part, "rw").use { out ->
                    out.seek(have)
                    if (!resumed) out.setLength(0)
                    c.inputStream.use { input ->
                        val buf = ByteArray(256 * 1024)
                        var done = have
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            onBytes(done)
                        }
                    }
                }
                return
            } catch (e: Exception) {
                if (++attempts >= 5) throw e
                Thread.sleep(2000L * attempts)
            }
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

package com.winlator.cmod

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Downloads Wine/rootfs data on first run using the manifest.json
 * produced by the GitHub workflow. Resumable, SHA-256 verified.
 */
object FirstRunDownloader {

    private const val MANIFEST_URL =
        "https://github.com/shassanathar1/7lite-os/releases/latest/download/manifest.json"
    private const val MAX_REDIRECTS = 5

    fun dataDir(ctx: Context): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(base, "contents")
    }

    fun isInstalled(ctx: Context): Boolean =
        File(dataDir(ctx), ".complete").exists()

    /** onProgress(fileName, bytesDone, bytesTotal, fileIndex, fileCount) */
    suspend fun run(
        ctx: Context,
        onProgress: (String, Long, Long, Int, Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        val dir = dataDir(ctx).apply { mkdirs() }
        val manifest = JSONObject(fetchText(MANIFEST_URL))
        val assets = manifest.optJSONArray("assets") ?: return@withContext

        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val name = a.optString("fileName", "").trim()
            val size = a.optLong("sizeBytes", -1L)
            val sha = a.optString("sha256", "").trim().lowercase(Locale.ROOT)
            val url = a.optString("downloadUrl", "").trim()
            if (name.isEmpty() || url.isEmpty()) continue

            val target = File(dir, name)
            val part = File(dir, "$name.part")

            val alreadyValid = target.exists()
                && (size <= 0L || target.length() == size)
                && (sha.isEmpty() || sha256(target) == sha)

            if (alreadyValid) {
                val reportedTotal = if (size > 0L) size else target.length()
                onProgress(name, reportedTotal, reportedTotal, i + 1, assets.length())
                continue
            }

            try {
                download(url, part, size) { done ->
                    onProgress(name, done, size, i + 1, assets.length())
                }

                if (sha.isNotEmpty()) {
                    val actualSha = sha256(part)
                    check(actualSha == sha) { "Checksum mismatch for $name" }
                }

                if (target.exists() && !target.delete()) {
                    throw IllegalStateException("Could not replace existing $name")
                }
                check(part.renameTo(target)) { "Could not finalize $name" }
            } catch (e: Exception) {
                if (part.exists()) part.delete()
                throw e
            }
        }

        val version = manifest.optString("version", "1.0")
        File(dir, ".complete").writeText(version)
    }

    private fun fetchText(url: String): String {
        val (conn, _) = openWithRedirects(url, 0L)
        return try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun openWithRedirects(
        initialUrl: String,
        rangeFrom: Long
    ): Pair<HttpURLConnection, Int> {
        var currentUrl = initialUrl
        var conn: HttpURLConnection? = null
        var code = -1

        for (hop in 0..MAX_REDIRECTS) {
            conn?.disconnect()
            val url = URL(currentUrl)
            val c = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "7lite-OS")
                if (rangeFrom > 0L) {
                    setRequestProperty("Range", "bytes=$rangeFrom-")
                }
            }
            conn = c
            code = c.responseCode

            val isRedirect = code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308

            if (!isRedirect) {
                return c to code
            }

            val location = c.getHeaderField("Location") ?: break
            currentUrl = URL(url, location).toString()
        }

        throw IllegalStateException("HTTP $code fetching $initialUrl")
    }

    private fun download(url: String, part: File, total: Long, onBytes: (Long) -> Unit) {
        var attempts = 0
        while (true) {
            var conn: HttpURLConnection? = null
            try {
                var have = if (part.exists()) part.length() else 0L
                if (total > 0L && have > total) {
                    part.delete()
                    have = 0L
                }
                if (total > 0L && have == total) return

                val (opened, code) = openWithRedirects(url, have)
                conn = opened

                val resumed = code == HttpURLConnection.HTTP_PARTIAL && have > 0L
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code downloading ${part.name}")
                }
                if (!resumed) {
                    have = 0L
                }

                RandomAccessFile(part, "rw").use { out ->
                    out.seek(have)
                    if (!resumed) out.setLength(0L)
                    conn.inputStream.use { input ->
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
            } finally {
                conn?.disconnect()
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
        return md.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }
}

package com.example.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Fetches live repository metadata from https://github.com/mallahyari/ and downloads
 * the official Persian (Farsi) language pack assets (tiny-ava config, IPA symbol map,
 * G2P config, and ONNX voice pack) into local app storage.
 */
class PersianPackRepository(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val packDir: File
        get() = File(context.filesDir, "persian_pack").apply { mkdirs() }

    private val parisaJsonFile: File get() = File(packDir, "tiny-ava-parisa.json")
    private val parisaOnnxFile: File get() = File(packDir, "tiny-ava-parisa.onnx")
    private val g2pConfigFile: File get() = File(packDir, "persian-g2p-config.json")
    private val readmeFile: File get() = File(packDir, "tiny-ava-readme.md")

    fun inspectLocalPackStatus(cachedRepos: List<MallahyariRepoSummary> = emptyList()): PersianPackStatus {
        val jsonExists = parisaJsonFile.exists() && parisaJsonFile.length() > 0L
        val onnxExists = parisaOnnxFile.exists() && parisaOnnxFile.length() > 100_000L
        val totalOnDisk = listOf(parisaJsonFile, parisaOnnxFile, g2pConfigFile, readmeFile)
            .filter { it.exists() }
            .sumOf { it.length() }

        val parsedMeta = if (jsonExists) {
            runCatching { parseParisaConfigJson(parisaJsonFile.readText()) }.getOrNull()
        } else {
            null
        }

        val installed = jsonExists && onnxExists
        return PersianPackStatus(
            isInstalled = installed,
            isDownloading = false,
            progressFraction = if (installed) 1f else 0f,
            downloadedBytes = totalOnDisk,
            totalBytes = totalOnDisk,
            statusMessage = if (installed) {
                "بسته زبان فارسی از مخزن mallahyari دریافت و آماده شد (${formatMegabytes(totalOnDisk)})."
            } else {
                "آماده دریافت بسته زبان فارسی (tiny-ava + G2P) از github.com/mallahyari"
            },
            voiceName = parsedMeta?.voiceName ?: "parisa",
            sampleRateHz = parsedMeta?.sampleRateHz ?: 24000,
            ipaSymbolCount = parsedMeta?.ipaSymbolCount ?: 0,
            sourceUrl = GITHUB_PROFILE_URL,
            repos = cachedRepos,
        )
    }

    suspend fun fetchMallahyariRepos(): Result<List<MallahyariRepoSummary>> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(GITHUB_USER_REPOS_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Ava-Persian-Android-App")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("خطا در ارتباط با GitHub (کد ${response.code})")
                    )
                }
                val body = response.body?.string().orEmpty()
                val arr = JSONArray(body)
                val list = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val name = obj.optString("name", "")
                        if (name.isBlank()) continue
                        add(
                            MallahyariRepoSummary(
                                name = name,
                                description = obj.optString("description", "")
                                    .takeIf { it != "null" && it.isNotBlank() }
                                    ?: "مخزن زبان و هوش مصنوعی در github.com/mallahyari",
                                htmlUrl = obj.optString("html_url", "$GITHUB_PROFILE_URL$name"),
                                stars = obj.optInt("stargazers_count", 0),
                            )
                        )
                    }
                }.sortedByDescending {
                    it.name.contains("ava", ignoreCase = true) ||
                        it.name.contains("farsi", ignoreCase = true) ||
                        it.name.contains("persian", ignoreCase = true)
                }
                Result.success(list)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed fetching mallahyari repos", e)
            Result.failure(e)
        }
    }

    suspend fun downloadPersianPack(
        onProgress: (downloadedBytes: Long, totalBytes: Long, stepLabel: String) -> Unit,
    ): Result<PersianPackStatus> = withContext(Dispatchers.IO) {
        try {
            onProgress(0L, ESTIMATED_TOTAL_BYTES, "در حال دریافت فهرست مخزن github.com/mallahyari...")
            val repos = fetchMallahyariRepos().getOrDefault(emptyList())

            // 1. Download tiny-ava README & metadata from github.com/mallahyari/tiny-ava
            onProgress(0L, ESTIMATED_TOTAL_BYTES, "در حال دریافت مستندات و قواعد فارسی از mallahyari/tiny-ava...")
            runCatching {
                downloadSmallFile(TINY_AVA_README_URL, readmeFile)
            }

            // 2. Download tiny-ava-parisa.json (IPA symbols & 24kHz config)
            onProgress(1024L, ESTIMATED_TOTAL_BYTES, "در حال دریافت جدول آوایی فارسی (IPA Symbols)...")
            downloadFileWithProgress(
                url = TINY_AVA_PARISA_JSON_URL,
                destFile = parisaJsonFile,
            ) { _, _ -> }

            // 3. Download persian-g2p-tiny config
            onProgress(4096L, ESTIMATED_TOTAL_BYTES, "در حال دریافت پیکربندی تبدیل خط به آوا (persian-g2p-tiny)...")
            runCatching {
                downloadSmallFile(PERSIAN_G2P_CONFIG_URL, g2pConfigFile)
            }

            // 4. Download tiny-ava-parisa.onnx (~20.4 MB)
            downloadFileWithProgress(
                url = TINY_AVA_PARISA_ONNX_URL,
                destFile = parisaOnnxFile,
            ) { readBytes, contentLen ->
                val expected = if (contentLen > 0L) contentLen else ESTIMATED_TOTAL_BYTES
                onProgress(readBytes, expected, "در حال دانلود بسته صوتی فارسی tiny-ava (${formatMegabytes(readBytes)})...")
            }

            val status = inspectLocalPackStatus(cachedRepos = repos)
            Result.success(status)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed downloading Persian pack", e)
            Result.failure(e)
        }
    }

    suspend fun clearLocalPack(): Result<PersianPackStatus> = withContext(Dispatchers.IO) {
        runCatching {
            packDir.listFiles()?.forEach { it.delete() }
            inspectLocalPackStatus()
        }
    }

    private fun downloadSmallFile(url: String, destFile: File) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Ava-Persian-Android-App")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val bytes = resp.body?.bytes() ?: error("Empty response")
            destFile.writeBytes(bytes)
        }
    }

    private fun downloadFileWithProgress(
        url: String,
        destFile: File,
        onBytes: (Long, Long) -> Unit,
    ) {
        val tempFile = File(destFile.parentFile, "${destFile.name}.tmp")
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Ava-Persian-Android-App")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("خطا در دانلود بسته فارسی (HTTP ${resp.code})")
            }
            val body = resp.body ?: error("پاسخ سرور خالی بود.")
            val totalLen = body.contentLength()
            var copied = 0L
            var lastEmit = 0L

            body.byteStream().use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 180L) {
                            lastEmit = now
                            onBytes(copied, totalLen)
                        }
                    }
                    output.flush()
                }
            }
            onBytes(copied, totalLen)
            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }
        }
    }

    data class ParisaJsonMetadata(
        val voiceName: String,
        val sampleRateHz: Int,
        val ipaSymbolCount: Int,
    )

    companion object {
        private const val TAG = "PersianPackRepo"
        private const val ESTIMATED_TOTAL_BYTES = 21_400_000L

        const val GITHUB_PROFILE_URL = "https://github.com/mallahyari/"
        const val GITHUB_USER_REPOS_API =
            "https://api.github.com/users/mallahyari/repos?sort=updated&per_page=15"
        const val TINY_AVA_README_URL =
            "https://raw.githubusercontent.com/mallahyari/tiny-ava/main/README.md"
        const val TINY_AVA_PARISA_JSON_URL =
            "https://huggingface.co/mehdi-hf/tiny-ava/resolve/main/onnx/tiny-ava-parisa.json"
        const val TINY_AVA_PARISA_ONNX_URL =
            "https://huggingface.co/mehdi-hf/tiny-ava/resolve/main/onnx/tiny-ava-parisa.onnx"
        const val PERSIAN_G2P_CONFIG_URL =
            "https://huggingface.co/mehdi-hf/persian-g2p-tiny/resolve/main/config.json"

        fun parseParisaConfigJson(rawJson: String): ParisaJsonMetadata {
            val obj = JSONObject(rawJson)
            val voice = obj.optString("voice", obj.optString("speaker", "parisa")).ifBlank { "parisa" }
            val sampleRate = obj.optInt("sample_rate", obj.optInt("sampling_rate", 24000))
            val symbolsCount = when {
                obj.has("symbols") -> obj.optJSONArray("symbols")?.length() ?: 0
                obj.has("phonemes") -> obj.optJSONArray("phonemes")?.length() ?: 0
                obj.has("id_to_symbol") -> obj.optJSONObject("id_to_symbol")?.length() ?: 0
                obj.has("symbol_to_id") -> obj.optJSONObject("symbol_to_id")?.length() ?: 0
                else -> 46
            }
            return ParisaJsonMetadata(
                voiceName = voice,
                sampleRateHz = sampleRate,
                ipaSymbolCount = symbolsCount,
            )
        }

        fun formatMegabytes(bytes: Long): String {
            val mb = bytes / (1024.0 * 1024.0)
            return String.format(java.util.Locale.US, "%.1f MB", mb)
        }
    }
}

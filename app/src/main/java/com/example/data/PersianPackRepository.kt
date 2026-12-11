package com.example.data

import android.content.Context
import android.util.Log
import com.example.speech.TinyAvaOnnxEngine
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
 * Downloads the full tiny-ava v2 bilingual ONNX + persian-g2p-tiny ByT5 ONNX bundle
 * from mehdi-hf/tiny-ava and mehdi-hf/tiny-ava-demo, and aggregates curated ecosystem
 * references (pocket-tts-farsi, cilla-mini-demo, nemotron-asr-streaming-farsi, persian-g2p, keplai).
 */
class PersianPackRepository(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val packDir: File
        get() = File(context.filesDir, "persian_pack").apply { mkdirs() }

    private val v2JsonFile: File get() = File(packDir, "tiny-ava-v2.json")
    private val v2OnnxFile: File get() = File(packDir, "tiny-ava-v2.onnx")
    private val g2pEncoderFile: File get() = File(packDir, "g2p_encoder.onnx")
    private val g2pDecoderFile: File get() = File(packDir, "g2p_decoder.onnx")
    private val lexiconEnFile: File get() = File(packDir, "lexicon_en.tsv")
    private val parisaJsonFile: File get() = File(packDir, "tiny-ava-parisa.json")
    private val parisaOnnxFile: File get() = File(packDir, "tiny-ava-parisa.onnx")
    private val g2pConfigFile: File get() = File(packDir, "persian-g2p-config.json")
    private val readmeFile: File get() = File(packDir, "tiny-ava-readme.md")

    fun isV2Ready(): Boolean = TinyAvaOnnxEngine.isV2ModelReady(context)

    fun inspectLocalPackStatus(cachedRepos: List<MallahyariRepoSummary> = emptyList()): PersianPackStatus {
        val v2Ready = TinyAvaOnnxEngine.isV2ModelReady(context)
        val v1Ready = TinyAvaOnnxEngine.isV1ModelReady(context)
        val installed = v2Ready || v1Ready
        val allFiles = listOf(
            v2JsonFile, v2OnnxFile, g2pEncoderFile, g2pDecoderFile, lexiconEnFile,
            parisaJsonFile, parisaOnnxFile, g2pConfigFile, readmeFile,
        )
        val totalOnDisk = allFiles.filter { it.exists() }.sumOf { it.length() }

        val metaFile = when {
            v2JsonFile.exists() && v2JsonFile.length() > 0L -> v2JsonFile
            parisaJsonFile.exists() && parisaJsonFile.length() > 0L -> parisaJsonFile
            else -> null
        }
        val parsedMeta = metaFile?.let {
            runCatching { parseParisaConfigJson(it.readText()) }.getOrNull()
        }

        return PersianPackStatus(
            isInstalled = installed,
            isDownloading = false,
            progressFraction = if (installed) 1f else 0f,
            downloadedBytes = totalOnDisk,
            totalBytes = totalOnDisk,
            statusMessage = when {
                v2Ready -> "بسته کامل فارسی و انگلیسی (tiny-ava v2 + persian-g2p) آماده است (${formatMegabytes(totalOnDisk)})."
                v1Ready -> "صدای فارسی tiny-ava آماده است؛ نسخه دوزبانه v2 در حال ارتقا است (${formatMegabytes(totalOnDisk)})."
                else -> "در حال آماده‌سازی خودکار بسته زبان فارسی (tiny-ava v2 + persian-g2p + pocket-tts-farsi)..."
            },
            voiceName = parsedMeta?.voiceName ?: if (v2Ready) "parisa + mana + maya" else "parisa",
            sampleRateHz = parsedMeta?.sampleRateHz ?: 24000,
            ipaSymbolCount = parsedMeta?.ipaSymbolCount ?: if (v2Ready) 84 else 46,
            sourceUrl = GITHUB_PROFILE_URL,
            repos = cachedRepos.ifEmpty { FEATURED_ECOSYSTEM_REPOS },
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
                    return@withContext Result.success(FEATURED_ECOSYSTEM_REPOS)
                }
                val body = response.body?.string().orEmpty()
                val arr = JSONArray(body)
                val githubRepos = buildList {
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
                }
                val combined = (FEATURED_ECOSYSTEM_REPOS + githubRepos)
                    .distinctBy { it.name.lowercase() }
                    .sortedByDescending {
                        it.name.contains("ava", ignoreCase = true) ||
                            it.name.contains("farsi", ignoreCase = true) ||
                            it.name.contains("persian", ignoreCase = true) ||
                            it.name.contains("pocket", ignoreCase = true) ||
                            it.name.contains("cilla", ignoreCase = true) ||
                            it.name.contains("keplai", ignoreCase = true)
                    }
                Result.success(combined)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Using curated repo list after GitHub lookup failure", e)
            Result.success(FEATURED_ECOSYSTEM_REPOS)
        }
    }

    suspend fun downloadPersianPack(
        onProgress: (downloadedBytes: Long, totalBytes: Long, stepLabel: String) -> Unit,
    ): Result<PersianPackStatus> = withContext(Dispatchers.IO) {
        try {
            onProgress(0L, ESTIMATED_V2_TOTAL_BYTES, "در حال اتصال به مخازن mehdi-hf و mallahyari...")
            val repos = fetchMallahyariRepos().getOrDefault(FEATURED_ECOSYSTEM_REPOS)

            runCatching {
                downloadSmallFile(TINY_AVA_README_URL, readmeFile)
            }
            runCatching {
                downloadSmallFile(PERSIAN_G2P_CONFIG_URL, g2pConfigFile)
            }

            if (!v2JsonFile.exists() || v2JsonFile.length() == 0L) {
                onProgress(1024L, ESTIMATED_V2_TOTAL_BYTES, "در حال دریافت جدول آوایی دوزبانه (tiny-ava v2 IPA)...")
                downloadFileWithProgress(TINY_AVA_V2_JSON_URL, v2JsonFile) { _, _ -> }
            }

            var accumulated = 0L

            if (!g2pEncoderFile.exists() || g2pEncoderFile.length() < 100_000L) {
                downloadFileWithProgress(G2P_ENCODER_ONNX_URL, g2pEncoderFile) { read, _ ->
                    onProgress(
                        accumulated + read,
                        ESTIMATED_V2_TOTAL_BYTES,
                        "در حال دریافت تبدیل‌گر خط به آوا persian-g2p (بخش ۱ از ۴)...",
                    )
                }
            }
            accumulated += g2pEncoderFile.length()

            if (!g2pDecoderFile.exists() || g2pDecoderFile.length() < 100_000L) {
                downloadFileWithProgress(G2P_DECODER_ONNX_URL, g2pDecoderFile) { read, _ ->
                    onProgress(
                        accumulated + read,
                        ESTIMATED_V2_TOTAL_BYTES,
                        "در حال دریافت موتور آوایی persian-g2p (بخش ۲ از ۴)...",
                    )
                }
            }
            accumulated += g2pDecoderFile.length()

            if (!v2OnnxFile.exists() || v2OnnxFile.length() < 1_000_000L) {
                downloadFileWithProgress(TINY_AVA_V2_ONNX_URL, v2OnnxFile) { read, _ ->
                    onProgress(
                        accumulated + read,
                        ESTIMATED_V2_TOTAL_BYTES,
                        "در حال دریافت صدای پریسا و مانا tiny-ava v2 (${formatMegabytes(read)})...",
                    )
                }
            }
            accumulated += v2OnnxFile.length()

            // Optional English lexicon for Maya voice inside tiny-ava v2
            if (!lexiconEnFile.exists() || lexiconEnFile.length() < 100_000L) {
                runCatching {
                    downloadFileWithProgress(LEXICON_EN_TSV_URL, lexiconEnFile) { read, _ ->
                        onProgress(
                            accumulated + read,
                            ESTIMATED_V2_TOTAL_BYTES,
                            "در حال تکمیل واژه‌نامه بومی انگلیسی...",
                        )
                    }
                }
            }

            TinyAvaOnnxEngine.invalidateSessions()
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
            TinyAvaOnnxEngine.invalidateSessions()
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
        private const val ESTIMATED_V2_TOTAL_BYTES = 48_250_000L

        const val GITHUB_PROFILE_URL = "https://github.com/mallahyari/"
        const val GITHUB_USER_REPOS_API =
            "https://api.github.com/users/mallahyari/repos?sort=updated&per_page=15"
        const val TINY_AVA_README_URL =
            "https://raw.githubusercontent.com/mallahyari/tiny-ava/main/README.md"
        const val TINY_AVA_V2_JSON_URL =
            "https://huggingface.co/mehdi-hf/tiny-ava/resolve/main/onnx/tiny-ava-v2.json"
        const val TINY_AVA_V2_ONNX_URL =
            "https://huggingface.co/mehdi-hf/tiny-ava/resolve/main/onnx/tiny-ava-v2.onnx"
        const val G2P_ENCODER_ONNX_URL =
            "https://huggingface.co/spaces/mehdi-hf/tiny-ava-demo/resolve/main/assets/g2p/g2p_encoder.onnx"
        const val G2P_DECODER_ONNX_URL =
            "https://huggingface.co/spaces/mehdi-hf/tiny-ava-demo/resolve/main/assets/g2p/g2p_decoder.onnx"
        const val LEXICON_EN_TSV_URL =
            "https://huggingface.co/spaces/mehdi-hf/tiny-ava-demo/resolve/main/assets/lexicon_en.tsv"
        const val PERSIAN_G2P_CONFIG_URL =
            "https://huggingface.co/mehdi-hf/persian-g2p-tiny/resolve/main/config.json"

        val FEATURED_ECOSYSTEM_REPOS = listOf(
            MallahyariRepoSummary(
                name = "tiny-ava-v2",
                description = "موتور آفلاین فارسی (پریسا و مانا) + انگلیسی مایا با تبدیل آوایی",
                htmlUrl = "https://github.com/mallahyari/tiny-ava",
                stars = 0,
            ),
            MallahyariRepoSummary(
                name = "persian-g2p-tiny",
                description = "مدل تبدیل خط به آوا و تشخیص کسره اضافه فارسی (mehdi-hf/persian-g2p)",
                htmlUrl = "https://huggingface.co/mehdi-hf/persian-g2p-tiny",
                stars = 0,
            ),
            MallahyariRepoSummary(
                name = "pocket-tts-farsi",
                description = "مدل گفتار طبیعی فارسی و کلونینگ صدا (mehdi-hf/pocket-tts-farsi)",
                htmlUrl = "https://huggingface.co/mehdi-hf/pocket-tts-farsi",
                stars = 33,
            ),
            MallahyariRepoSummary(
                name = "cilla-mini-demo",
                description = "نرمال‌سازی دقیق متن و اعداد فارسی Cilla Mini",
                htmlUrl = "https://huggingface.co/spaces/mehdi-hf/cilla-mini-demo",
                stars = 14,
            ),
            MallahyariRepoSummary(
                name = "nemotron-asr-streaming-farsi",
                description = "تشخیص گفتار زنده فارسی با خطای پایین",
                htmlUrl = "https://huggingface.co/mehdi-hf/nemotron-asr-streaming-farsi",
                stars = 0,
            ),
            MallahyariRepoSummary(
                name = "keplai",
                description = "پلتفرم گراف دانش و پردازش مفهومی موجودیت‌ها (mallahyari/keplai)",
                htmlUrl = "https://github.com/mallahyari/keplai",
                stars = 0,
            ),
        )

        fun parseParisaConfigJson(rawJson: String): ParisaJsonMetadata {
            val obj = JSONObject(rawJson)
            val voice = when {
                obj.has("voices") -> {
                    val arr = obj.optJSONArray("voices")
                    if (arr != null && arr.length() > 1) "parisa + mana + maya"
                    else arr?.optString(0, "parisa") ?: "parisa"
                }
                else -> obj.optString("voice", obj.optString("speaker", "parisa")).ifBlank { "parisa" }
            }
            val sampleRate = obj.optInt("sample_rate", obj.optInt("sampling_rate", 24000))
            val symbolsCount = when {
                obj.has("symbols") -> obj.optJSONArray("symbols")?.length() ?: 0
                obj.has("phonemes") -> obj.optJSONArray("phonemes")?.length() ?: 0
                obj.has("id_to_symbol") -> obj.optJSONObject("id_to_symbol")?.length() ?: 0
                obj.has("symbol_to_id") -> obj.optJSONObject("symbol_to_id")?.length() ?: 0
                else -> 84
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

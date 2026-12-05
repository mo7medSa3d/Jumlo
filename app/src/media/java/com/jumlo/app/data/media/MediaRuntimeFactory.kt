package com.jumlo.app.data.media

import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.util.AtomicFile
import com.jumlo.app.core.media.AudioOutput
import com.jumlo.app.core.media.MediaArguments
import com.jumlo.app.core.media.MediaAsset
import com.jumlo.app.core.media.MediaChoice
import com.jumlo.app.core.media.MediaProcessRunner
import com.jumlo.app.core.media.MediaProcessSpec
import com.jumlo.app.core.media.MediaLinks
import com.jumlo.app.core.media.MediaNativeLibraries
import com.jumlo.app.core.media.MediaFailurePolicy
import com.jumlo.app.core.media.MediaProgress
import com.jumlo.app.core.media.MediaProgressParser
import com.jumlo.app.data.jobs.OperationFailure
import com.jumlo.app.diagnostics.AppDiagnostics
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * The APK-bundled multi-site engine.
 *
 * Public pages use the bundled local extractor. A user-configured service remains
 * available as an alternate; plain media links can also use the direct fetcher.
 */
object MediaRuntimeFactory {
    fun create(
        context: Context,
        client: OkHttpClient,
        sessions: MediaSessionStore,
        serviceUrl: () -> String = { "" },
        serviceToken: () -> String = { "" },
        serviceConfiguration: (() -> Pair<String, String>)? = null
    ): MediaRuntime {
        val engines = buildList {
            add(PackagedMediaRuntime(context.applicationContext,client))
            add(RemoteExtractorRuntime(serviceUrl, client, serviceToken,
                allowDebugLoopback = com.jumlo.app.BuildConfig.DEBUG, configurationProvider = serviceConfiguration))
            add(NativeDirectMediaRuntime(client, sessions))
        }
        return RoutingMediaRuntime(engines)
    }
}

/**
 * This is an APK-pinned GPL native-runtime adapter, not a site-coverage guarantee.
 * ProcessRunner provides bounded output, cancellation and process-group teardown.
 * No WebView cookies or extra authentication headers are exported to it.
 */
private class PackagedMediaRuntime(private val context: Context,private val client:OkHttpClient) : MediaRuntime {
    @Volatile private var initialized = false
    private val packages = File(context.noBackupFilesDir, "youtubedl-android/packages")
    private val launcher = File(context.noBackupFilesDir, "media-launcher")
    private val nativeDir get() = File(context.applicationInfo.nativeLibraryDir)
    private val runner = MediaProcessRunner { pid, force ->
        if (pid > 0) {
            runCatching { Os.kill(-pid, if (force) OsConstants.SIGKILL else OsConstants.SIGTERM) }
        }
    }

    /**
     * A stale or damaged extracted tree is the most common init failure: an
     * APK update or an interrupted first extraction can leave a regular-file
     * liblzma alias, a symlinked runtime dir, or a cache-skipped FFmpeg tree
     * behind. Those failures are self-healing: wipe the extracted trees and
     * retry once, so the upstream inits re-extract fresh. Diagnostic codes
     * (repair mismatch, missing repair asset, unavailable ABI) are NOT
     * retried — the same APK assets would fail identically — and neither
     * are cancellation or memory exhaustion.
     */
    @Synchronized private fun initialize() {
        if (initialized) return
        try {
            initializeOnce()
        } catch (error: Throwable) {
            if (error is OperationFailure && error.code in setOf(
                    "MEDIA_NATIVE_REPAIR_INVALID", "MEDIA_NATIVE_REPAIR_UNAVAILABLE",
                    "MEDIA_NATIVE_ABI_UNAVAILABLE")) throw error
            if (error is java.util.concurrent.CancellationException || error is OutOfMemoryError) throw error
            resetExtractedTree()
            initializeOnce()
        }
    }

    override fun warmup() {
        try {
            initialize()
            precompileExtractedPackage()
        } catch (cancel: java.util.concurrent.CancellationException) {
            throw cancel
        } catch (error: Error) {
            throw error
        } catch (_: Throwable) {
            // Background pre-warming is opportunistic
        }
    }

    private fun resetExtractedTree() {
        runCatching { File(context.noBackupFilesDir, "youtubedl-android").deleteRecursively() }
        runCatching { launcher.deleteRecursively() }
    }

    private fun initializeOnce() {
        try {
            YoutubeDL.getInstance().init(context)
            FFmpeg.getInstance().init(context)
            MediaNativeLibraries.removePlatformLzmaAliases(packages)
            // FFmpeg.init only extracts its dependency ZIP. Repair the known 64-bit
            // WebP alignment defect before Python can launch FFmpeg or ffprobe.
            BundledFfmpegLibraries.install(context)
            require(launcher.isDirectory || launcher.mkdirs()) { "MEDIA_RUNTIME_INITIALIZATION_FAILED" }
            // Never fetch a remote executable. Restore the vetted resource from the installed APK.
            val payloadUpdated = refreshBundledPayload()
            val scriptsMissing = listOf("bootstrap.py", "network_guard.py").any { !File(launcher, it).isFile }
            if (payloadUpdated || scriptsMissing) {
                for (name in listOf("bootstrap.py", "network_guard.py")) {
                    val file = File(launcher, name)
                    context.assets.open("media/$name").use { input ->
                        val sink = AtomicFile(file)
                        val output = sink.startWrite()
                        try { input.copyTo(output); sink.finishWrite(output) }
                        catch (error: Throwable) { sink.failWrite(output); throw error }
                    }
                }
            }
            for (name in listOf("libpython.so", "libffmpeg.so", "libffprobe.so", "libqjs.so")) {
                val file = File(nativeDir, name)
                if (!file.exists()) throw OperationFailure("MEDIA_NATIVE_ABI_UNAVAILABLE")
                if (!file.canExecute()) {
                    runCatching { file.setExecutable(true, false) }
                }
            }
            initialized = true
        } catch (cancel: java.util.concurrent.CancellationException) { throw cancel }
        catch (error: OperationFailure) { throw error }
        catch (error: Throwable) {
            AppDiagnostics.report("media_runtime_init", error)
            throw OperationFailure("MEDIA_RUNTIME_INITIALIZATION_FAILED")
        }
    }

    private fun sha256(input: java.io.InputStream): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest()
    }

    private fun refreshBundledPayload(forceVerify: Boolean = false): Boolean {
        val installed = File(context.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp")
        val stamp = File(context.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp.verified")
        val unpackedDir = File(context.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp-pkg")
        require(installed.parentFile?.isDirectory == true || installed.parentFile?.mkdirs() == true) {
            "MEDIA_RUNTIME_INITIALIZATION_FAILED"
        }
        // Native dependencies and the extractor have separate release cadences. Do not
        // restore the older extractor carried by the native runtime's Maven artifact.
        val properties = Properties().apply {
            context.assets.open("media/extractor.properties").use(::load)
        }
        val expected = properties.getProperty("sha256").orEmpty()
        require(expected.matches(Regex("[a-f0-9]{64}"))) { "MEDIA_RUNTIME_INITIALIZATION_FAILED" }
        val expectedStamp = "$expected:${installed.length()}"
        if (!forceVerify && installed.isFile && unpackedDir.isDirectory &&
            runCatching { stamp.readText().trim() == expectedStamp }.getOrDefault(false)) {
            return false
        }
        val bundledHash = context.assets.open("media/yt-dlp").use(::sha256)
        val hash = bundledHash.joinToString("") { "%02x".format(it.toInt() and 255) }
        require(hash == expected) { "MEDIA_RUNTIME_INITIALIZATION_FAILED" }
        val same = installed.isFile && runCatching { installed.inputStream().use(::sha256).contentEquals(bundledHash) }.getOrDefault(false)
        if (!same) {
            val sink = AtomicFile(installed)
            val output = sink.startWrite()
            try {
                context.assets.open("media/yt-dlp").use { it.copyTo(output) }
                sink.finishWrite(output)
            } catch (error: Throwable) { sink.failWrite(output); throw error }
        }
        unpackExtractorPackage(installed, unpackedDir)
        runCatching { stamp.writeText("$expected:${installed.length()}") }
        return !same
    }

    private fun unpackExtractorPackage(archive: File, targetDir: File) {
        val parent = archive.parentFile ?: return
        val staging = File(parent, "yt-dlp-pkg.staging-${UUID.randomUUID()}")
        try {
            staging.mkdirs()
            val stagingCanonical = staging.canonicalPath + File.separator
            val buffer = ByteArray(16384)
            ZipInputStream(archive.inputStream().buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name
                    if (name.isBlank() || entry.isDirectory) continue
                    val outFile = File(staging, name)
                    if (!outFile.canonicalPath.startsWith(stagingCanonical)) {
                        throw SecurityException("INVALID_ARCHIVE_ENTRY")
                    }
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val n = zis.read(buffer)
                            if (n < 0) break
                            fos.write(buffer, 0, n)
                        }
                    }
                }
            }
            targetDir.deleteRecursively()
            if (!staging.renameTo(targetDir)) {
                staging.copyRecursively(targetDir, overwrite = true)
            }
        } catch (cancel: java.util.concurrent.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Fall back cleanly to reading the verified ZIP archive if unpacking fails.
            runCatching { targetDir.deleteRecursively() }
        } finally {
            runCatching { staging.deleteRecursively() }
        }
    }

    private fun precompileExtractedPackage() {
        val pkg = File(context.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp-pkg")
        if (!pkg.isDirectory || File(pkg, "yt_dlp/__pycache__").isDirectory) return
        val python = File(nativeDir, "libpython.so")
        if (!python.exists()) return
        val env = mapOf(
            "PYTHONHOME" to File(packages, "python/usr").absolutePath,
            "PYTHONNOUSERSITE" to "1",
            "LD_LIBRARY_PATH" to "${File(packages, "python/usr/lib")}:${File(packages, "ffmpeg/usr/lib")}",
            "HOME" to pkg.absolutePath,
            "TMPDIR" to context.cacheDir.absolutePath
        )
        runCatching {
            runner.run(
                MediaProcessSpec(
                    command = listOf(python.absolutePath, "-c",
                        "import os,sys,compileall; os.setsid(); print('UU_PID:'+str(os.getpid()),flush=True); compileall.compile_dir(sys.argv[1],quiet=1)",
                        pkg.absolutePath),
                    directory = pkg,
                    environment = env,
                    timeoutMillis = 25_000L,
                    stdoutLimit = 64 * 1024,
                    tailOutput = true
                )
            )
        }
    }

    override fun refreshExtractor(): String {
        initialize()
        refreshBundledPayload(forceVerify = true)
        precompileExtractedPackage()
        return "EXTRACTOR_RESTORED_FROM_APK"
    }

    private fun execute(url: String, args: List<String>, directory: File, allowHttp: Boolean,
        probe: Boolean, check: () -> Unit, progress: (MediaProgress) -> Unit = {}): String {
        check(); initialize(); check()
        val normalized = MediaLinks.normalize(url, allowHttp)
        require(args.takeLast(2) == listOf("--", normalized)) { "INVALID_MEDIA_COMMAND" }
        require(directory.isDirectory && !java.nio.file.Files.isSymbolicLink(directory.toPath())) { "MEDIA_WORKSPACE_MISSING" }
        val python = File(nativeDir, "libpython.so")
        val ffmpeg = File(nativeDir, "libffmpeg.so")
        val quickJs = File(nativeDir, "libqjs.so")
        val archive = File(context.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp")
        val ytdlpCache = File(context.cacheDir, "ytdlp-cache").apply { if (!isDirectory) mkdirs() }
        val command = listOf(python.absolutePath, "-u", File(launcher, "bootstrap.py").absolutePath,
            archive.absolutePath, "--no-plugin-dirs", "--no-config-locations",
            "--cache-dir", ytdlpCache.absolutePath,
            "--js-runtimes", "quickjs:${quickJs.absolutePath}",
            "--ffmpeg-location", ffmpeg.absolutePath) + args
        val environment = mapOf(
            "PYTHONHOME" to File(packages, "python/usr").absolutePath,
            "PYTHONNOUSERSITE" to "1", "PYTHONUNBUFFERED" to "1",
            "LD_LIBRARY_PATH" to "${File(packages, "python/usr/lib")}:${File(packages,"ffmpeg/usr/lib")}",
            "SSL_CERT_FILE" to File(packages, "python/usr/etc/tls/cert.pem").absolutePath,
            "HOME" to directory.absolutePath, "TMPDIR" to directory.absolutePath,
            "XDG_CACHE_HOME" to ytdlpCache.absolutePath,
            "PATH" to "${System.getenv("PATH") ?: "/system/bin"}:${nativeDir.absolutePath}",
            "UU_ALLOW_HTTP" to if (allowHttp) "1" else "0"
        )
        val result = try {
            runner.run(MediaProcessSpec(command, directory, environment,
                timeoutMillis = if (probe) 45_000L else 6 * 60 * 60 * 1000L,
                stdoutLimit = if (probe) 12 * 1024 * 1024 else 64 * 1024, tailOutput = !probe), check) { line ->
                    MediaProgressParser.parse(line)?.let(progress)
                }
        } catch (error: com.jumlo.app.core.media.MediaProcessException) {
            throw OperationFailure(error.code)
        }
        if (result.exitCode != 0) {
            val code = MediaFailurePolicy.extractorMessage(result.stderr)
            AppDiagnostics.report("media_extractor_failure", IllegalStateException("$code: ${result.stderr.takeLast(400)}"))
            throw OperationFailure(code)
        }
        return result.stdout
    }

    private val retryableExtractorCodes = setOf(
        "MEDIA_EXTRACTION_FAILED", "MEDIA_EXTRACTOR_CHANGED", "MEDIA_SOURCE_REJECTED",
        "MEDIA_REANALYSIS_REQUIRED", "MEDIA_NO_USABLE_FORMAT"
    )

    override fun inspect(url: String, allowHttp: Boolean, check: () -> Unit): MediaAsset {
        val normalized = MediaLinks.normalize(url, allowHttp)
        FastMediaExtractor.inspectYouTube(normalized, client, check)?.let { return it }
        val root = File(context.cacheDir, "media-probes").apply { require(isDirectory || mkdirs()) }
        val dir = File(root, UUID.randomUUID().toString()).apply { require(mkdir()) }
        return try {
            val raw = try {
                execute(normalized, MediaArguments.probe(normalized, allowHttp), dir, allowHttp, true, check)
            } catch (primaryError: OperationFailure) {
                if (primaryError.code !in retryableExtractorCodes) throw primaryError
                val fallbackArgs = MediaArguments.probeFallback(normalized, allowHttp)
                if (fallbackArgs == MediaArguments.probe(normalized, allowHttp)) throw primaryError
                execute(normalized, fallbackArgs, dir, allowHttp, true, check)
            }
            val asset=MediaMetadata.parse(raw)
            val format=asset.formats.singleOrNull()
            if(asset.extractor.equals("generic",true) && format!=null && !format.hasVideo && !format.hasAudio) {
                val source=MediaMetadata.directProbeSource(raw,format.id) ?: throw OperationFailure("MEDIA_NO_USABLE_FORMAT")
                val sample=File(dir,"probe.sample")
                val bytes=MediaProbeSample(client).fetch(source.url,allowHttp,sample,source.headers,check)
                val python=File(nativeDir,"libpython.so")
                val ffprobe=File(nativeDir,"libffprobe.so")
                // The probe sees only a bounded local sample. OkHttp owns TLS,
                // redirects and cancellation; FFmpeg cannot fetch nested URLs.
                val command=listOf(python.absolutePath,"-u","-c",
                    "import os,sys; os.setsid(); print('UU_PID:'+str(os.getpid()),flush=True); os.execv(sys.argv[1],sys.argv[1:])",
                    ffprobe.absolutePath,"-v","error","-protocol_whitelist","file",
                    "-format_whitelist","mov,matroska,mp3,ogg,wav,flac,aac,mpegts",
                    "-probesize","2097152","-analyzeduration","1000000",
                    "-show_entries","stream=codec_type,codec_name,width,height,avg_frame_rate,bit_rate:stream_disposition=attached_pic:format=duration,bit_rate",
                    "-of","json","-i",sample.absolutePath)
                val environment=mapOf(
                    "PYTHONHOME" to File(packages,"python/usr").absolutePath,
                    "PYTHONNOUSERSITE" to "1","PYTHONDONTWRITEBYTECODE" to "1",
                    "LD_LIBRARY_PATH" to "${File(packages,"python/usr/lib")}:${File(packages,"ffmpeg/usr/lib")}",
                    "HOME" to dir.absolutePath,"TMPDIR" to dir.absolutePath)
                val result = try {
                    runner.run(MediaProcessSpec(command,dir,environment,timeoutMillis=20_000,stdoutLimit=262144),check)
                } catch (error: com.jumlo.app.core.media.MediaProcessException) {
                    throw OperationFailure(error.code)
                }
                if(result.exitCode!=0) throw OperationFailure("MEDIA_NO_USABLE_FORMAT")
                MediaProbeMetadata.enrich(asset,result.stdout,bytes)
            } else asset
        }
        finally { dir.deleteRecursively() }
    }

    private fun cleanStaleMediaFiles(directory: File) {
        directory.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith("media.")) {
                runCatching { file.delete() }
            }
        }
    }

    override fun download(url: String, choice: MediaChoice, audio: AudioOutput, bitrate: Int,
        allowHttp: Boolean, directory: File, check: () -> Unit, progress: (MediaProgress) -> Unit) {
        val normalized = MediaLinks.normalize(url, allowHttp)
        try {
            execute(normalized, MediaArguments.download(normalized, choice, audio, bitrate, allowHttp),
                directory, allowHttp, false, check, progress)
        } catch (primaryError: OperationFailure) {
            if (primaryError.code !in retryableExtractorCodes) throw primaryError
            // Primary format/client failed (e.g. rotating CDN or client restriction); wipe partials and retry with universal MP4/M4A ladder.
            cleanStaleMediaFiles(directory)
            execute(normalized, MediaArguments.downloadFallback(normalized, choice, audio, bitrate, allowHttp),
                directory, allowHttp, false, check, progress)
        }
    }

}

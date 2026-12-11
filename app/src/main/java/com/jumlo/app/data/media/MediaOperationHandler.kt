package com.jumlo.app.data.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.jumlo.app.core.media.*
import com.jumlo.app.data.jobs.*
import com.jumlo.app.data.processing.DownloadSettings
import com.jumlo.app.data.source.EphemeralSecretStore
import com.jumlo.app.model.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject

class MediaOperationHandler @Inject constructor(
    @ApplicationContext private val app: Context, private val runtime: MediaRuntime,
    private val secrets: EphemeralSecretStore
) : OperationHandler {
    private val lenientJson = Json { ignoreUnknownKeys = true }

    override suspend fun execute(request: JobRequest, context: ExecutionContext): List<ItemOutcome> = withContext(Dispatchers.IO) {
        val workerContext=currentCoroutineContext()
        val settings = lenientJson.decodeFromString<DownloadSettings>(request.settingsJson)
        val selection = settings.media ?: throw OperationFailure("MEDIA_SELECTION_REQUIRED")
        require(request.sourceIds.isEmpty() && request.toolId == "dl_media") { "INVALID_MEDIA_JOB" }
        val key = "media:0"
        context.outputs.find(request.id,key)?.let { return@withContext listOf(ItemOutcome(key,ItemStatus.CREATED,it.id)) }
        val secret = secrets.copy(settings.urlSecretHandle) ?: throw OperationFailure("SECRET_EXPIRED")
        val root = File(app.noBackupFilesDir,"media-transfers").apply { mkdirs() }
        val directory = File(root,request.id)
        var lastStorageCheck = 0L
        var completed = false
        fun checkLocal() {
            context.checkCancellation()
            if(root.usableSpace < context.budget.minFreeBytes) throw OperationFailure("INSUFFICIENT_STORAGE")
            val now = SystemClock.elapsedRealtime()
            if(now-lastStorageCheck>=500 && directory.exists()) {
                var size=0L; var count=0
                for(file in directory.walkTopDown()) {
                    if(++count>20000 || Files.isSymbolicLink(file.toPath())) throw OperationFailure("MEDIA_WORKSPACE_LIMIT")
                    if(file.isFile) {
                        val length=file.length()
                        if(length>context.budget.maxMediaWorkspaceBytes-size) throw OperationFailure("MEDIA_WORKSPACE_LIMIT")
                        size+=length
                    }
                }
                lastStorageCheck=now
            }
        }
        fun checkNetwork() {
            checkLocal()
            // A null capabilities snapshot (VPN, transient loss, some OEM ROMs) cannot answer
            // the Wi-Fi/unmetered question. Let the real transport I/O decide instead of
            // rejecting every inspection with a misleading NETWORK_UNAVAILABLE.
            val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
            val network = cm.getNetworkCapabilities(cm.activeNetwork) ?: return
            if(settings.wifiOnly && !network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) throw OperationFailure("WIFI_REQUIRED")
            if(settings.unmeteredOnly && !network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) throw OperationFailure("UNMETERED_NETWORK_REQUIRED")
        }
        try {
            checkNetwork()
            require(directory.canonicalFile.parentFile == root.canonicalFile) { "MEDIA_WORKSPACE_LIMIT" }
            if (!directory.exists()) require(directory.mkdir()) { "MEDIA_WORKSPACE_MISSING" }
            require(directory.isDirectory && !Files.isSymbolicLink(directory.toPath())) { "MEDIA_WORKSPACE_LIMIT" }
            checkLocal()
            val url = MediaLinks.normalize(String(secret),settings.cleartextConsent)
            val mode = MediaMode.valueOf(selection.mode)
            val audio = AudioOutput.valueOf(selection.audioOutput)
            val asset = runtime.inspect(url,settings.cleartextConsent,::checkNetwork)
            val availableChoices = MediaCatalog.choices(asset,mode)
            // Platforms like TikTok/Instagram/YouTube can rotate mirror IDs or extractors between inspect and download.
            // Prefer exact choiceKey + fingerprint match, then exact choiceKey, then best available in mode.
            val choice = availableChoices.firstOrNull { it.key == selection.choiceKey && MediaCatalog.fingerprint(it) == selection.fingerprint }
                ?: availableChoices.firstOrNull { it.key == selection.choiceKey }
                ?: MediaCatalog.preferred(availableChoices, mode)
                ?: throw OperationFailure("MEDIA_REANALYSIS_REQUIRED")
            choice.estimatedBytes?.let { if(it>context.budget.maxMediaWorkspaceBytes) throw OperationFailure("MEDIA_WORKSPACE_LIMIT") }
            val received = mutableMapOf<String,Long>()
            val streamTotals = mutableMapOf<String,Long>()
            var lastReport=0L
            // Transport I/O detects an interrupted connection. A connectivity snapshot must not
            // reject already received bytes while the runtime muxes or validates its local file.
            runtime.download(url,choice,audio,selection.audioBitrate,settings.cleartextConsent,directory,::checkLocal) { progress ->
                received[progress.streamId]=maxOf(received[progress.streamId] ?: 0,progress.downloadedBytes)
                val totalCandidate = progress.totalBytes ?: progress.estimatedBytes
                if (totalCandidate != null && totalCandidate > 0L) {
                    streamTotals[progress.streamId] = maxOf(streamTotals[progress.streamId] ?: 0L, totalCandidate)
                }
                val now=SystemClock.elapsedRealtime()
                if(now-lastReport>=250) {
                    val sum=received.values.fold(0L) { a,b -> if(b>Long.MAX_VALUE-a) Long.MAX_VALUE else a+b }
                    val computedTotal = if (streamTotals.isNotEmpty()) {
                        val totalSum = streamTotals.values.fold(0L) { a,b -> if(b>Long.MAX_VALUE-a) Long.MAX_VALUE else a+b }
                        totalSum.takeIf { it >= sum }
                    } else choice.estimatedBytes
                    runBlocking(workerContext) { context.report(JobProgress(JobStage.RUNNING,sum,computedTotal ?: choice.estimatedBytes)) }
                    lastReport=now
                }
            }
            checkLocal()
            val file=MediaOutputPolicy.finishedFile(directory)
            val info=MediaOutputPolicy.inspect(file)
            require(info.sizeBytes <= context.budget.maxMediaWorkspaceBytes) { "MEDIA_WORKSPACE_LIMIT" }
            context.report(JobProgress(JobStage.FINALIZING,info.sizeBytes,info.sizeBytes))
            val metadata=validateTracks(file,choice)
            val mime=if(mode==MediaMode.AUDIO && info.extension=="webm") "audio/webm" else info.mimeType
            val ticket=context.outputs.reserve(request.id,key,MediaOutputPolicy.displayName(settings.displayName,info.extension),mime)
            moveSafely(file, ticket.stageFile)
            checkLocal()
            val output=context.outputs.publish(ticket) { staged ->
                require(staged.length()==info.sizeBytes) { "MEDIA_PUBLICATION_MISMATCH" }
                metadata
            }
            // JobStore releases URL ownership after its durable terminal transition.
            completed = true
            listOf(ItemOutcome(key,ItemStatus.CREATED,output.id))
        } finally {
            secret.fill('\u0000')
            // The process runner stops child processes before returning. Preserve fragments
            // only for resumable pauses/retries; remove after successful publication.
            if (completed) directory.deleteRecursively()
        }
    }
    private fun moveSafely(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
    private fun validateTracks(file: File, choice: MediaChoice): OutputMetadata {
        // Container magic bytes and non-zero size were already verified by MediaOutputPolicy.inspect().
        // Extract track dimensions best-effort without rejecting valid silent Reels/TikToks or OEM-unparsed containers (e.g. WebM/Opus/AV1/MKV).
        val reader = MediaExtractor()
        return try {
            reader.setDataSource(file.absolutePath)
            var audio = false
            var video = false
            var width: Int? = null
            var height: Int? = null
            for (index in 0 until reader.trackCount) {
                val format = reader.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) audio = true
                if (mime.startsWith("video/")) {
                    video = true
                    var w = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else null
                    var h = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else null
                    val rot = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
                    if (rot % 180 != 0) { val tmp = w; w = h; h = tmp }
                    if (w != null) width = w
                    if (h != null) height = h
                }
            }
            if (choice.mode == MediaMode.AUDIO && reader.trackCount > 0 && !audio) {
                throw OperationFailure("MEDIA_AUDIO_EXTRACTION_FAILED")
            }
            if (choice.mode == MediaMode.VIDEO && reader.trackCount > 0 && !video) {
                throw OperationFailure("MEDIA_VIDEO_MISSING")
            }
            OutputMetadata(width = width, height = height)
        } catch (failure: OperationFailure) {
            throw failure
        } catch (_: Exception) {
            OutputMetadata()
        } finally {
            runCatching { reader.release() }
        }
    }
}

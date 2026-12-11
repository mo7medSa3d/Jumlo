package com.jumlo.app.ui

import com.jumlo.app.data.pdf.PdfRendererFactory

import com.jumlo.app.diagnostics.AppDiagnostics
import com.jumlo.app.diagnostics.viewModelErrorBoundary

import android.app.Application
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Immutable
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import com.jumlo.app.core.ExternalIntakePolicy
import com.jumlo.app.printing.PrintSource
import com.jumlo.app.printing.PrintPage
import com.jumlo.app.core.AutoOutputName
import com.jumlo.app.core.DownloadLinkPolicy
import com.jumlo.app.core.Hashing
import com.jumlo.app.core.HttpPolicy
import com.jumlo.app.core.OutputFileChoice
import com.jumlo.app.core.OutputWorkflowPolicy
import com.jumlo.app.core.media.MediaLinks
import com.jumlo.app.data.files.*
import com.jumlo.app.data.jobs.*
import com.jumlo.app.data.output.OutputStore
import com.jumlo.app.data.preferences.UserPreferencesRepository
import com.jumlo.app.data.processing.DownloadSettings
import com.jumlo.app.data.source.*
import com.jumlo.app.model.*
import com.jumlo.app.ui.intake.Intake
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class DataLoadStatus { LOADING, READY, ERROR }
@Immutable data class RenameUndo(val id:String,val previousName:String?,val newName:String)

data class PreviewFrame(val bitmap:Bitmap,val page:Int,val count:Int,val width:Int,val height:Int)
@Immutable data class StorageUsage(val sources:Long=0,val outputs:Long=0,val partials:Long=0,val temporary:Long=0,val trash:Long=0)
/** What the compression slider needs to estimate the output size. */
@Immutable data class CompressionProfile(val originalBytes:Long,val imageBytes:Long,val measuredBytes:Long?=null)
/** Bounded text for an interactive result panel; the original output remains available for export. */
@Immutable data class TextOutputPreview(val text:String,val truncated:Boolean)

@OptIn(FlowPreview::class,ExperimentalCoroutinesApi::class)
@HiltViewModel class AppViewModel @Inject constructor(
    private val app:Application,
    private val preferences:UserPreferencesRepository,
    private val sources:SourceStore,
    private val outputStore:OutputStore,
    private val jobStore:JobStore,
    private val drafts:DraftStore,
    private val secrets:EphemeralSecretStore,
    private val treeStore:DocumentTreeStore,
    private val budget:WorkBudget,
    private val ocr:com.jumlo.app.data.ocr.MlKitOcrEngine,
    private val portraitSegmenter:com.jumlo.app.data.processing.LiteRtPortraitSegmenter,
    private val billing:com.jumlo.app.data.billing.JumloBillingManager,
    private val savedState:SavedStateHandle
):AndroidViewModel(app) {
    override fun onCleared() {
        super.onCleared()
    }
    private val _message=MutableStateFlow<String?>(null)
    // Reuse the ViewModel's SupervisorJob so all guarded work is still cancelled on clear.
    private val operationScope=CoroutineScope(viewModelScope.coroutineContext + viewModelErrorBoundary("workspace") { error ->
        _message.value=stableError(error)
    })
    private val reloadRecords=MutableStateFlow(0)
    private val _sourceLoad=MutableStateFlow(DataLoadStatus.LOADING)
    private val _outputLoad=MutableStateFlow(DataLoadStatus.LOADING)
    private val _jobLoad=MutableStateFlow(DataLoadStatus.LOADING)
    private val _trashLoad=MutableStateFlow(DataLoadStatus.LOADING)
    val sourceLoad=_sourceLoad.asStateFlow()
    val outputLoad=_outputLoad.asStateFlow()
    val jobLoad=_jobLoad.asStateFlow()
    val trashLoad=_trashLoad.asStateFlow()
    fun reloadTrash() { operationScope.launch {
        _trashLoad.value=DataLoadStatus.LOADING
        try { outputStore.refreshTrash(); _trashLoad.value=DataLoadStatus.READY }
        catch(cancel:CancellationException) { throw cancel }
        catch(error:Exception) { _trashLoad.value=DataLoadStatus.ERROR; _message.value=stableError(error) }
    } }
    fun reloadSavedData() {
        _sourceLoad.value=DataLoadStatus.LOADING; _outputLoad.value=DataLoadStatus.LOADING; _jobLoad.value=DataLoadStatus.LOADING
        reloadRecords.value++
    }
    val settings=preferences.settingsFlow.catch { error ->
        if (error is CancellationException || error !is Exception) throw error
        AppDiagnostics.report("workspace", error)
        _message.value="SETTINGS_READ_FAILED"
        emit(AppSettingsState(isLoaded=true))
    }.stateIn(operationScope,SharingStarted.Eagerly,AppSettingsState())
    val processingPresets=preferences.processingPresetsFlow.catch { error ->
        if(error is CancellationException || error !is Exception) throw error
        AppDiagnostics.report("workspace", error)
        _message.value="SETTINGS_READ_FAILED"
        emit(emptyList())
    }.stateIn(operationScope,SharingStarted.WhileSubscribed(5000),emptyList())

    val imported=reloadRecords.flatMapLatest { sources.records.onEach { _sourceLoad.value=DataLoadStatus.READY }
        .catch { error -> if(error is CancellationException || error !is Exception) throw error; AppDiagnostics.report("workspace",error); _sourceLoad.value=DataLoadStatus.ERROR; emit(emptyList()) }
    }.stateIn(operationScope,SharingStarted.WhileSubscribed(5000),emptyList())
    val outputs=reloadRecords.flatMapLatest {
        combine(outputStore.records,settings.map { it.outputNames }.distinctUntilChanged()) { records,outputNames ->
            records.map { record ->
                val label=outputNames[record.id]
                if(label==null) record else {
                    val payload=File(File(File(app.filesDir,"processing/results"),record.id),com.jumlo.app.core.SafeNames.basename(record.displayName))
                    record.copy(displayName=label,uri=androidx.core.content.FileProvider.getUriForFile(app,"${app.packageName}.fileprovider",payload,label).toString())
                }
            }
        }.onEach { _outputLoad.value=DataLoadStatus.READY }
            .catch { error -> if(error is CancellationException || error !is Exception) throw error; AppDiagnostics.report("workspace",error); _outputLoad.value=DataLoadStatus.ERROR; emit(emptyList()) }
    }.stateIn(operationScope,SharingStarted.WhileSubscribed(5000),emptyList())
    val trashed=outputStore.trashed
    val jobs=reloadRecords.flatMapLatest { jobStore.snapshots.onEach { _jobLoad.value=DataLoadStatus.READY }
        .catch { error -> if(error is CancellationException || error !is Exception) throw error; AppDiagnostics.report("workspace",error); _jobLoad.value=DataLoadStatus.ERROR; emit(emptyList()) }
    }.stateIn(operationScope,SharingStarted.WhileSubscribed(5000),emptyList())
    private val _form=MutableStateFlow(WorkspaceDraft())
    val form=_form.asStateFlow()
    private val _workspaceReady=MutableStateFlow(false)
    val workspaceReady=_workspaceReady.asStateFlow()
    private val _busy=MutableStateFlow(false)
    val busy=_busy.asStateFlow()
    private val busyLock=Any()
    private var activeOperations=0
    private fun beginBusy()=synchronized(busyLock) { activeOperations++; _busy.value=true }
    private fun endBusy()=synchronized(busyLock) { activeOperations=(activeOperations-1).coerceAtLeast(0); _busy.value=activeOperations>0 }
    val message=_message.asStateFlow()
    private val _undoTrashId=MutableStateFlow<String?>(null)
    val undoTrashId=_undoTrashId.asStateFlow()
    private val _urls=MutableStateFlow("")
    val urls=_urls.asStateFlow()
    // One-shot request survives intake before Navigation Compose starts collecting.
    private val sharedLinkChannel = Channel<Unit>(Channel.CONFLATED)
    val sharedLinkOpenRequests: Flow<Unit> = sharedLinkChannel.receiveAsFlow()
    private val printChannel = Channel<Unit>(Channel.CONFLATED)
    val openPrintRequests = printChannel.receiveAsFlow()
    private val _printSource = MutableStateFlow(
        savedState.get<String>("print_source")?.let { raw ->
            runCatching { Json.decodeFromString<PrintSource>(raw) }.getOrNull()
        })
    val printSource = _printSource.asStateFlow()
    private val jobOpenChannel = Channel<String>(Channel.CONFLATED)
    val jobOpenRequests = jobOpenChannel.receiveAsFlow()
    fun openNotificationJob(rawId:String?) {
        ExternalIntakePolicy.jobId(rawId)?.let { jobOpenChannel.trySend(it) }
    }
    fun clearPrintSource() { _printSource.value=null; savedState["print_source"]=null }
    private fun openPrint(source:PrintSource) {
        _printSource.value=source
        savedState["print_source"]=Json.encodeToString(source)
        printChannel.trySend(Unit)
    }
    private suspend fun printableSource(source:SourceRef,pages:List<Pair<Int,Int>> = emptyList()):PrintSource {
        require(source.mimeType.equals("application/pdf",true) || source.mimeType?.startsWith("image/",true)==true) { "PRINT_UNSUPPORTED_FORMAT" }
        require(pages.size<=com.jumlo.app.printing.PrintRanges.MAX_PAGES) { "PRINT_PAGE_COUNT" }
        return sources.withSeekable(source.id,UUID.randomUUID().toString()) { file ->
            // Legacy SAF-only sources may have a temporary seek file. Adopt a durable
            // snapshot before returning so the print UI never points at deleted bytes.
            val inbound=File(app.filesDir,"inbound").canonicalFile
            val stable=if(file.canonicalFile.parentFile==inbound) file else {
                val copy=sources.importLocalFile(file,source.displayName,source.mimeType)
                File(inbound,"${copy.id}.bin")
            }
            PrintSource(stable.absolutePath,source.displayName,source.mimeType.orEmpty(),pages.map { PrintPage(it.first,it.second) })
        }
    }
    fun printSource(sourceId:String,pages:List<Pair<Int,Int>> = emptyList()) {
        operationScope.launch {
            initialized.await(); beginBusy()
            try { openPrint(printableSource(sources.get(sourceId),pages.toList())) }
            catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)) }
            finally { endBusy() }
        }
    }
    fun printOutput(record:OutputRecord) {
        operationScope.launch {
            initialized.await(); beginBusy()
            try {
                val verified=outputStore.find(record.jobId,record.itemKey)
                require(verified?.id==record.id && verified.sha256==record.sha256) { "OUTPUT_NOT_AVAILABLE" }
                // Reuse private canonical bytes. The print repository takes its own
                // bounded lifetime snapshot when it starts a spooler job.
                val file=File(File(File(app.filesDir,"processing/results"),verified.id),com.jumlo.app.core.SafeNames.basename(verified.displayName))
                openPrint(PrintSource(file.absolutePath,record.displayName,verified.mimeType))
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)) }
            finally { endBusy() }
        }
    }
    fun importForPrint(intake:Intake) {
        val uri=intake.uris.singleOrNull() ?: return
        operationScope.launch {
            initialized.await(); beginBusy()
            try { openPrint(printableSource(sources.inspect(uri,intake.offeredFlags))) }
            catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)) }
            finally { endBusy() }
        }
    }
    private val savedWorkspace=MutableStateFlow(WorkspaceDraft())
    private val savedUrls=MutableStateFlow("")
    private val draftMutex=Mutex()
    val hasUnsavedWorkspace=combine(_form,savedWorkspace,_urls,savedUrls) { current,saved,links,savedLinks ->
        val default=smartDefaultsForTool(WorkspaceDraft.forTool(current.toolId,emptyList()).copy(wifiOnly=current.wifiOnly))
        (current!=saved || links!=savedLinks) &&
            (current.sourceIds.isNotEmpty() || saved.sourceIds.isNotEmpty() || links.isNotBlank() || current!=default)
    }.stateIn(operationScope,SharingStarted.Eagerly,false)
    private val _tree=MutableStateFlow<DocumentListing?>(null)
    val tree=_tree.asStateFlow()
    private val _treeLoad=MutableStateFlow(DataLoadStatus.LOADING)
    val treeLoad=_treeLoad.asStateFlow()
    private val treeOperations=Mutex()
    private val _storage=MutableStateFlow(StorageUsage())
    val storage=_storage.asStateFlow()
    private val initialized=CompletableDeferred<Unit>()
    private var openedSession=false
    private val _sessionEpoch=MutableStateFlow(0L)
    val sessionEpoch=_sessionEpoch.asStateFlow()
    private val _lastToolId=MutableStateFlow(savedState.get<String>("last_tool_id"))
    val lastToolId=_lastToolId.asStateFlow()
    private fun rememberLastTool(id:String) {
        _lastToolId.value=id
        savedState["last_tool_id"]=id
    }
    @Volatile private var suppressRecoverySave=false
    private val submitting=AtomicBoolean(false)
    private val storageRefresh=AtomicReference<Job?>(null)
    private var lastFingerprint:String?=null
    private var lastJobId:String?=null
    private val submissionReset=SubmissionResetGate(operationScope) {
        try { draftMutex.withLock { drafts.clearSubmission() } }
        catch(cancel:CancellationException) { throw cancel }
        catch(error:Exception) { notifyMessage("DRAFT_SAVE_FAILED");AppDiagnostics.report("workspace",error);throw error }
    }
    var pendingExport:OutputRecord?
        get()=savedState.get<String>("pending_export")?.let { runCatching { Json.decodeFromString<OutputRecord>(it) }.getOrNull() }
        set(value) { savedState["pending_export"]=value?.let { Json.encodeToString(it) } }
    private val errorLog=com.jumlo.app.core.ErrorLog(java.io.File(app.filesDir,"error-log.txt"))
    var pendingErrorLogExport:Boolean
        get()=savedState["pending_error_export"] ?: false
        private set(value) { savedState["pending_error_export"]=value }

    init {
        operationScope.launch {
            try {
                val checkpoint=drafts.loadWorkspace()?.takeIf { it.version==1 } ?: WorkspaceDraft()
                savedWorkspace.value=checkpoint
                val recovery = drafts.loadRecovery()?.takeIf { it.version==1 }
                if (!openedSession) {
                    _form.value = recovery ?: checkpoint
                }
            }
            catch(cancel:CancellationException) { throw cancel }
            catch(_:Exception) { _message.value="DRAFT_RESTORE_FAILED" }
            finally { initialized.complete(Unit); _workspaceReady.value=true }
            _form.debounce(300).collect { snapshot ->
                try { draftMutex.withLock { if(!suppressRecoverySave && snapshot==_form.value) drafts.saveRecovery(snapshot) } }
                catch(cancel:CancellationException) { throw cancel }
                catch(_:Exception) { _message.value="DRAFT_SAVE_FAILED" }
            }
        }
        operationScope.launch(Dispatchers.IO) {
            try {
                outputStore.reconcile()
                _trashLoad.value=DataLoadStatus.READY
                jobStore.recoverPending()
            }
            catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) {
                if(_trashLoad.value!=DataLoadStatus.READY) _trashLoad.value=DataLoadStatus.ERROR
                _message.value=stableError(error)
            }
        }
        reloadTree()
        refreshStorage()
        operationScope.launch {
            outputStore.records.map { rows -> rows.map { it.id to it.sizeBytes } }
                .distinctUntilChanged().catch { error ->
                    if(error is CancellationException || error !is Exception) throw error
                    AppDiagnostics.report("workspace",error)
                    _message.value=stableError(error)
                }
                .collect { refreshStorage() }
        }
        operationScope.launch {
            jobStore.snapshots.map { rows -> rows.map { it.request.id to it.progress.stage } }
                .distinctUntilChanged().catch { error ->
                    if(error is CancellationException || error !is Exception) throw error
                    AppDiagnostics.report("workspace",error)
                    _message.value=stableError(error)
                }
                .collect { refreshStorage() }
        }
    }
    fun dismissMessage() { _message.value=null; _undoRename.value=null; _undoTrashId.value=null; _undoTrashIds.value=emptyList() }
    fun notifyMessage(code:String) {
        _message.value=code
        val tool=form.value.toolId
        operationScope.launch(Dispatchers.IO) { runCatching { errorLog.record(code,tool) } }
    }
    fun saveWorkspaceDraft(onSaved:()->Unit) { operationScope.launch {
        initialized.await(); beginBusy()
        try {
            suppressRecoverySave=false
            val snapshot=form.value; val links=urls.value
            draftMutex.withLock { drafts.saveWorkspaceAndRecovery(snapshot);savedWorkspace.value=snapshot;savedUrls.value=links }
            _message.value="DRAFT_SAVED"
            if(form.value==snapshot && urls.value==links) onSaved()
        } catch(cancel:CancellationException) { throw cancel }
        catch(_:Exception) { _message.value="DRAFT_SAVE_FAILED" }
        finally { endBusy() }
    } }
    fun discardWorkspaceChanges(onDiscarded:()->Unit) { operationScope.launch {
        initialized.await(); beginBusy()
        try {
            suppressRecoverySave=false
            draftMutex.withLock {
                val checkpoint=savedWorkspace.value
                drafts.saveRecovery(checkpoint)
                _form.value=checkpoint;_urls.value=savedUrls.value
                lastFingerprint=null;lastJobId=null
            }
            onDiscarded()
        } catch(cancel:CancellationException) { throw cancel }
        catch(_:Exception) { _message.value="DRAFT_SAVE_FAILED" }
        finally { endBusy() }
    } }
    fun setUrls(value:String) {
        _urls.value=value.take(100000)
        val firstLine = value.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
        if (firstLine.isNotBlank() && DownloadLinkPolicy.isDirect(firstLine)) {
            val candidate = DownloadLinkPolicy.cleanName(firstLine)
            if (candidate.isNotBlank() && candidate != "download") {
                updateForm { it.copy(outputName = candidate) }
            }
        }
    }
    fun updateForm(change:(WorkspaceDraft)->WorkspaceDraft) { suppressRecoverySave=false; _form.update(change); lastFingerprint=null; lastJobId=null }

    private fun smartDefaultsForTool(draft: WorkspaceDraft): WorkspaceDraft = when (draft.toolId) {
        "pdf_stamp" -> draft.copy(flag1 = true)
        "img_watermark" -> draft.copy(text1 = "Jumlo", num1 = "40")
        // Defaults are part of the new session baseline, not edits made by UI composition.
        "img_02" -> if (draft.percentage.isBlank() && draft.longestEdge.isBlank() &&
            draft.width == "1600" && draft.height == "1600") draft.copy(percentage = "75") else draft
        "file_batch_rename" -> draft.copy(text1 = "{name}_{n}", num1 = "1")
        "pdf_05" -> draft.copy(flag1 = true, num1 = "1", pages = "all")
        else -> draft
    }

    /** Each entry is a new session. Never pass a previous tool's selected input IDs. */
    fun chooseTool(id:String):Boolean {
        if(!CapabilityRegistry.enabled(id)) { _message.value=CapabilityRegistry.reason(id); return false }
        openedSession=true
        suppressRecoverySave=false
        rememberLastTool(id)
        _sessionEpoch.value++
        recordToolOpen(id)
        _urls.value=""
        _form.value=smartDefaultsForTool(WorkspaceDraft.forTool(id,emptyList()))
        savedWorkspace.value=_form.value
        savedUrls.value=""
        lastFingerprint=null;lastJobId=null
        return true
    }
    /** Navigation-only catalogue entries count as use without replacing a working draft. */
    fun recordToolOpen(id:String) {
        if(id == "scan_doc" || id == "scan_id_card") rememberLastTool(id)
        if(CapabilityRegistry.enabled(id)) savePreference { preferences.recordToolOpen(id) }
    }
    /** Explicit handoff only, e.g. a result's "Use in another tool" action. */
    fun chooseToolWithSources(id:String,sourceIds:List<String>):Boolean {
        if(!chooseTool(id)) return false
        updateForm { it.copy(sourceIds=sourceIds.distinct().take(1000)) }
        return true
    }
    fun closeToolSession(preserveDraft:Boolean=false) {
        openedSession=true
        suppressRecoverySave=true
        _sessionEpoch.value++
        lastFingerprint=null;lastJobId=null
        if (preserveDraft) return
        _urls.value=""
        _form.value=smartDefaultsForTool(WorkspaceDraft.forTool(_lastToolId.value ?: "pdf_02",emptyList()))
        savedWorkspace.value=_form.value
        savedUrls.value=""
    }
    fun addSource(id:String,displayName:String?=null) { updateForm { draft ->
        val names=(draft.sourceIds+id).distinct().take(1000)
        val sourceName=displayName ?: imported.value.firstOrNull { it.id==id }?.displayName
        val output=if(draft.sourceIds.isEmpty() && sourceName!=null)
            AutoOutputName.fromSource(draft.toolId,sourceName) ?: draft.outputName else draft.outputName
        draft.copy(sourceIds=names,outputName=output)
    } }
    fun removeSource(id:String) { updateForm { it.copy(sourceIds=it.sourceIds-id) } }
    fun clearQueue() { updateForm { it.copy(sourceIds=emptyList()) } }
    fun moveSource(index:Int,delta:Int) { updateForm { old ->
        val list=old.sourceIds.toMutableList();val to=index+delta
        if(index in list.indices && to in list.indices) list.add(to,list.removeAt(index))
        old.copy(sourceIds=list)
    } }
    fun intake(intake:Intake, attachToWorkspace:Boolean=true, externalShare:Boolean=false, onFinished:()->Unit={}) {
        val receivingSession=_sessionEpoch.value
        operationScope.launch {
            try {
            initialized.await()
            if(intake.uris.isEmpty()) intake.sharedText?.takeIf { it.isNotBlank() }?.let { text ->
                // Social shares may include titles, captions and multiple URLs in one paragraph.
                // Extract only syntactically valid, non-local links; never guess a filename from text.
                val lines = try { MediaLinks.sharedUrls(text) } catch(error:Exception) {
                    notifyMessage(stableError(error)); return@let
                }
                if (lines.size > 1 && lines.any(DownloadLinkPolicy::prefersMediaAnalysis)) {
                    // A web page needs per-link format analysis; passing it to direct batch
                    // downloads would save HTML or fail after promising a working transfer.
                    notifyMessage("MEDIA_BATCH_ANALYSIS_REQUIRED")
                } else if (lines.isNotEmpty()) {
                    val tool = when {
                        lines.size > 1 -> "dl_03"
                        DownloadLinkPolicy.prefersMediaAnalysis(lines.single()) -> "dl_media"
                        else -> "dl_02"
                    }
                    if (chooseTool(tool)) {
                        setUrls(lines.joinToString("\n"))
                        sharedLinkChannel.trySend(Unit)
                    } else notifyMessage("CAPABILITY_UNAVAILABLE")
                } else notifyMessage("INVALID_DOWNLOAD_LIST")
            }
            if(intake.uris.isEmpty()) return@launch
            beginBusy()
            try {
                val received=mutableListOf<SourceRef>()
                for(uri in intake.uris) {
                    try {
                        val source=sources.inspect(uri,intake.offeredFlags)
                        received.add(source)
                        if(attachToWorkspace && !externalShare && receivingSession==_sessionEpoch.value) addSource(source.id,source.displayName)
                    }
                    catch(cancel:CancellationException) { throw cancel }
                    catch(error:Exception) { _message.value=stableError(error) }
                }
                if(externalShare && received.isNotEmpty() && receivingSession==_sessionEpoch.value) {
                    val tool=ExternalIntakePolicy.toolFor(received.map { it.mimeType })
                    if(tool!=null && chooseToolWithSources(tool,received.map { it.id })) sharedLinkChannel.trySend(Unit)
                }
                refreshStorage()
            } finally { endBusy() }
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error));AppDiagnostics.report("workspace",error) }
            finally { onFinished() }
        }
    }

    /** Imports device files directly into the app's Files library (OutputStore) so they appear alongside tool outputs. */
    fun importToLibrary(intake:Intake,targetFolderId:String?=null,onFinished:()->Unit={}) {
        if(intake.uris.isEmpty()) { onFinished(); return }
        operationScope.launch {
            val jobId = UUID.randomUUID().toString()
            beginBusy()
            try {
                initialized.await()
                val publishedIds = mutableListOf<String>()
                var anySaveFailed = false
                for((index, uri) in intake.uris.withIndex()) {
                    var sourceId:String? = null
                    try {
                        val source = sources.inspect(uri, intake.offeredFlags)
                        sourceId = source.id
                        val safeMime = source.mimeType?.takeIf(String::isNotBlank) ?: "application/octet-stream"
                        val safeDisplay = com.jumlo.app.core.SafeNames.fromDisplayName(source.displayName, "Imported")
                        val ticket = outputStore.reserve(jobId, "import_$index", safeDisplay, safeMime)
                        withContext(Dispatchers.IO) {
                            val coroutine = currentCoroutineContext()
                            sources.openRead(source.id).use { input ->
                                ticket.stageFile.outputStream().use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    while(true) {
                                        coroutine.ensureActive()
                                        val read = input.read(buffer)
                                        if(read < 0) break
                                        output.write(buffer, 0, read)
                                    }
                                }
                            }
                        }
                        val record = outputStore.publish(ticket) { outputStore.inspect(it, safeMime) }
                        publishedIds += record.id
                        if(record.publicSaveError != null) anySaveFailed = true
                    } catch(cancel:CancellationException) { throw cancel }
                    catch(error:Exception) { _message.value = stableError(error) }
                    finally {
                        sourceId?.let { id -> withContext(NonCancellable + Dispatchers.IO) { runCatching { sources.discardNewImport(id) } } }
                    }
                }
                if(targetFolderId != null && publishedIds.isNotEmpty()) {
                    runCatching { preferences.moveOutputsToFolder(publishedIds, targetFolderId) }
                }
                if(anySaveFailed) notifyMessage("DESTINATION_SAVE_FAILED")
                refreshStorage()
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)); AppDiagnostics.report("files-import", error) }
            finally {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { outputStore.discardIncomplete(jobId) } }
                endBusy()
                onFinished()
            }
        }
    }

    /** Flattens interactive viewer markup (ink, highlights, Arabic text, checkmarks, signatures) into a new verified PDF. */
    fun flattenPdfMarkup(
        sourceUri:String,
        displayName:String,
        items:List<com.jumlo.app.core.PdfMarkupItem>,
        onFinished:()->Unit={},
        onResult:((com.jumlo.app.ui.viewer.MarkupSaveResult?)->Unit)?=null
    ) {
        if(items.isEmpty()) { onResult?.invoke(null); onFinished(); return }
        operationScope.launch {
            val jobId = UUID.randomUUID().toString()
            val tempIn = File(app.cacheDir, "jumlo-markup-$jobId.pdf")
            var savedResult: com.jumlo.app.ui.viewer.MarkupSaveResult? = null
            beginBusy()
            try {
                initialized.await()
                val parsedUri = Uri.parse(sourceUri)
                require(parsedUri.scheme.equals("content", ignoreCase = true)) { "CONTENT_URI_REQUIRED" }
                withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(parsedUri)?.use { input ->
                        tempIn.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalArgumentException("ACCESS_LOST")
                }
                val base = com.jumlo.app.core.AutoOutputName.cleanBaseName(displayName, "Document")
                val outName = com.jumlo.app.core.SafeNames.basename("$base - Annotated.pdf")
                val ticket = outputStore.reserve(jobId, "markup", outName, "application/pdf")
                val coroutine = currentCoroutineContext()
                withContext(Dispatchers.IO) {
                    com.jumlo.app.data.pdf.PdfMarkupFlattener.flatten(tempIn, ticket.stageFile, items) { coroutine.ensureActive() }
                }
                val record = outputStore.publish(ticket) { outputStore.inspect(it, "application/pdf", originalSizeBytes = tempIn.length()) }
                refreshStorage()
                if(record.publicSaveError != null) notifyMessage("DESTINATION_SAVE_FAILED")
                else notifyMessage("MARKUP_SAVED_AS_COPY")
                savedResult = com.jumlo.app.ui.viewer.MarkupSaveResult(
                    uri = record.uri,
                    displayName = record.displayName,
                    sizeBytes = record.sizeBytes,
                    locationLabel = record.metadata.subfolder,
                    savedInPlace = false
                )
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)); AppDiagnostics.report("pdf-markup", error) }
            finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    tempIn.delete()
                    runCatching { outputStore.discardIncomplete(jobId) }
                }
                endBusy()
                onResult?.invoke(savedResult)
                onFinished()
            }
        }
    }

    /** Flattens interactive viewer markup in place via a temp file + atomic stream copy when writable,
     *  falling back cleanly to a verified new copy when the source URI is read-only or app-immutable. */
    fun flattenPdfMarkupInPlace(
        sourceUri:String,
        displayName:String,
        items:List<com.jumlo.app.core.PdfMarkupItem>,
        onFinished:()->Unit={},
        onResult:((com.jumlo.app.ui.viewer.MarkupSaveResult?)->Unit)?=null
    ) {
        if(items.isEmpty()) { onResult?.invoke(null); onFinished(); return }
        operationScope.launch {
            val jobId = UUID.randomUUID().toString()
            val tempIn = File(app.cacheDir, "jumlo-markup-in-$jobId.pdf")
            val tempOut = File(app.cacheDir, "jumlo-markup-out-$jobId.pdf")
            var savedResult: com.jumlo.app.ui.viewer.MarkupSaveResult? = null
            beginBusy()
            try {
                initialized.await()
                val parsedUri = Uri.parse(sourceUri)
                require(parsedUri.scheme.equals("content", ignoreCase = true)) { "CONTENT_URI_REQUIRED" }
                withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(parsedUri)?.use { input ->
                        tempIn.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalArgumentException("ACCESS_LOST")
                }
                val coroutine = currentCoroutineContext()
                withContext(Dispatchers.IO) {
                    com.jumlo.app.data.pdf.PdfMarkupFlattener.flatten(tempIn, tempOut, items) { coroutine.ensureActive() }
                }
                require(tempOut.isFile && tempOut.length() > 0L) { "MARKUP_SAVE_FAILED" }
                val replacedManaged = outputStore.replaceInPlace(sourceUri, tempOut) {
                    outputStore.inspect(it, "application/pdf", originalSizeBytes = tempIn.length())
                }
                val isAppFileProvider = parsedUri.authority == "${app.packageName}.fileprovider"
                val wroteExternalInPlace = if (replacedManaged == null && !isAppFileProvider && parsedUri.scheme == "content") {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            app.contentResolver.openOutputStream(parsedUri, "wt")?.use { out ->
                                tempOut.inputStream().use { input -> input.copyTo(out) }
                                out.flush()
                                true
                            } ?: false
                        }.getOrDefault(false)
                    }
                } else false
                if (replacedManaged != null) {
                    refreshStorage()
                    if (replacedManaged.publicSaveError != null) notifyMessage("DESTINATION_SAVE_FAILED")
                    else notifyMessage("MARKUP_SAVED_IN_PLACE")
                    savedResult = com.jumlo.app.ui.viewer.MarkupSaveResult(
                        uri = replacedManaged.uri,
                        displayName = replacedManaged.displayName,
                        sizeBytes = replacedManaged.sizeBytes,
                        locationLabel = replacedManaged.metadata.subfolder,
                        savedInPlace = true
                    )
                } else if (wroteExternalInPlace) {
                    notifyMessage("MARKUP_SAVED_IN_PLACE")
                    savedResult = com.jumlo.app.ui.viewer.MarkupSaveResult(
                        uri = sourceUri,
                        displayName = displayName,
                        sizeBytes = tempOut.length(),
                        locationLabel = null,
                        savedInPlace = true
                    )
                } else {
                    val base = com.jumlo.app.core.AutoOutputName.cleanBaseName(displayName, "Document")
                    val outName = com.jumlo.app.core.SafeNames.basename("$base - Annotated.pdf")
                    val ticket = outputStore.reserve(jobId, "markup", outName, "application/pdf")
                    withContext(Dispatchers.IO) {
                        tempOut.inputStream().use { input ->
                            ticket.stageFile.outputStream().use { out -> input.copyTo(out) }
                        }
                    }
                    val record = outputStore.publish(ticket) { outputStore.inspect(it, "application/pdf", originalSizeBytes = tempIn.length()) }
                    refreshStorage()
                    if (record.publicSaveError != null) notifyMessage("DESTINATION_SAVE_FAILED")
                    else notifyMessage("MARKUP_SAVED_AS_COPY")
                    savedResult = com.jumlo.app.ui.viewer.MarkupSaveResult(
                        uri = record.uri,
                        displayName = record.displayName,
                        sizeBytes = record.sizeBytes,
                        locationLabel = record.metadata.subfolder,
                        savedInPlace = false
                    )
                }
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)); AppDiagnostics.report("pdf-markup-inplace", error) }
            finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    tempIn.delete()
                    tempOut.delete()
                    runCatching { outputStore.discardIncomplete(jobId) }
                }
                endBusy()
                onResult?.invoke(savedResult)
                onFinished()
            }
        }
    }

    /** The scanner returns an owned cache file; publish it through the same verified save path as tools. */
    fun publishScannedPdf(file:File,onFinished:()->Unit={},onPublished:(OutputRecord)->Unit) {
        operationScope.launch {
            val owned = runCatching { file.canonicalFile.parentFile == app.cacheDir.canonicalFile && file.name.startsWith("jumlo-scan-") }.getOrDefault(false)
            val jobId = UUID.randomUUID().toString()
            beginBusy()
            try {
                require(owned && file.isFile) { "SCAN_PDF_INVALID" }
                initialized.await()
                val stamp=java.text.SimpleDateFormat("yyyyMMdd-HHmmss",java.util.Locale.ROOT).format(java.util.Date())
                val ticket=outputStore.reserve(jobId,"scan","Scan-$stamp.pdf","application/pdf")
                withContext(Dispatchers.IO) {
                    val coroutine=currentCoroutineContext()
                    file.inputStream().use { input -> ticket.stageFile.outputStream().use { output ->
                        val buffer=ByteArray(64*1024)
                        while(true) { coroutine.ensureActive();val read=input.read(buffer);if(read<0) break;output.write(buffer,0,read) }
                    } }
                }
                val record=outputStore.publish(ticket) { outputStore.inspect(it,"application/pdf") }
                refreshStorage()
                if(record.publicSaveError!=null) notifyMessage("DESTINATION_SAVE_FAILED")
                else if(record.publicUri==null) notifyMessage("SAVED_IN_APP_ONLY")
                onPublished(record)
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)) }
            finally {
                withContext(NonCancellable+Dispatchers.IO) {
                    if(owned) file.delete()
                    runCatching { outputStore.discardIncomplete(jobId) }
                }
                endBusy()
                onFinished()
            }
        }
    }

    /** Publish scanned JPEG pages as individual outputs. Mirrors publishScannedPdf:
     *  only owned cache files (jumlo-scan-*) are accepted, each page is verified
     *  on publish, and owned files are deleted afterwards. Partial success keeps
     *  the pages that did publish; the caller receives exactly those records. */
    fun publishScannedImages(files: List<File>, onFinished: () -> Unit = {}, onPublished: (List<OutputRecord>) -> Unit = {}) {
        operationScope.launch {
            val owned = files.filter {
                runCatching { it.canonicalFile.parentFile == app.cacheDir.canonicalFile && it.name.startsWith("jumlo-scan-") }.getOrDefault(false)
            }
            val published = mutableListOf<OutputRecord>()
            beginBusy()
            try {
                require(owned.size == files.size && owned.isNotEmpty()) { "SCAN_IMAGE_UNREADABLE" }
                initialized.await()
                val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date())
                owned.forEachIndexed { index, file ->
                    val jobId = UUID.randomUUID().toString()
                    try {
                        val ticket = outputStore.reserve(jobId, "scan", "Scan-$stamp-p${index + 1}.jpg", "image/jpeg")
                        withContext(Dispatchers.IO) {
                            val coroutine = currentCoroutineContext()
                            file.inputStream().use { input -> ticket.stageFile.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    coroutine.ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                }
                            } }
                        }
                        val record = outputStore.publish(ticket) { outputStore.inspect(it, "image/jpeg") }
                        if (record.publicSaveError != null) notifyMessage("DESTINATION_SAVE_FAILED")
                        published += record
                    } finally {
                        withContext(NonCancellable + Dispatchers.IO) { runCatching { outputStore.discardIncomplete(jobId) } }
                    }
                }
                refreshStorage()
                onPublished(published)
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { notifyMessage(stableError(error)) }
            finally {
                withContext(NonCancellable + Dispatchers.IO) { owned.forEach { it.delete() } }
                endBusy()
                onFinished()
            }
        }
    }

    /** A viewer receives the immutable imported bytes, never an expired original provider URI. */
    suspend fun viewerUri(sourceId:String):String=withContext(Dispatchers.IO) {
        val source=sources.get(sourceId)
        val printable=printableSource(source)
        androidx.core.content.FileProvider.getUriForFile(app,"${app.packageName}.fileprovider",File(printable.path)).toString()
    }
    /** Imports a SAF provider entry and opens the matching tool only after true MIME inspection finishes. */
    fun importProviderEntryToWorkspace(uri:String,offeredFlags:Int,targetTool:String?=null,onReady:()->Unit) {
        operationScope.launch {
            initialized.await()
            beginBusy()
            try {
                val source=sources.inspect(uri,offeredFlags)
                val tool=targetTool ?: OutputWorkflowPolicy.reuseTool(source.mimeType.orEmpty(), source.displayName)
                require(chooseToolWithSources(tool,listOf(source.id))) { "CAPABILITY_UNAVAILABLE" }
                refreshStorage()
                onReady()
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)) }
            finally { endBusy() }
        }
    }
    fun intakeLocalFile(file:java.io.File,displayName:String,mimeType:String?,replaceId:String?=null) {
        val receivingSession=_sessionEpoch.value
        operationScope.launch { initialized.await();beginBusy();try {
            val source=sources.importLocalFile(file,displayName,mimeType)
            if(receivingSession==_sessionEpoch.value) {
                if(replaceId!=null) {
                    removeSource(replaceId)
                }
                addSource(source.id,source.displayName)
            }
            refreshStorage()
        } catch(cancel:CancellationException) { throw cancel } catch(error:Exception) { _message.value=stableError(error) } finally {endBusy()} }
    }
    /** Import a multi-page scanner result in capture order, with rollback and cache cleanup.
     * Each page is copied to immutable SourceStore before deleting the scanner-owned temp.
     */
    fun intakeLocalFiles(files:List<java.io.File>) {
        val receivingSession=_sessionEpoch.value
        val selected=files.toList()
        if(selected.isEmpty()) return
        operationScope.launch {
            initialized.await()
            beginBusy()
            val copied=mutableListOf<String>()
            suspend fun rollback() = withContext(NonCancellable) {
                copied.forEach { id ->
                    removeSource(id)
                    try { sources.discardNewImport(id) } catch (_: Exception) { }
                }
            }
            try {
                selected.forEachIndexed { index,file ->
                    currentCoroutineContext().ensureActive()
                    val source=sources.importLocalFile(file,"Scan ${index+1}.jpg","image/jpeg",
                        onCommitted = { committed -> copied.add(committed.id) })
                    if(receivingSession==_sessionEpoch.value) addSource(source.id,source.displayName)
                }
                refreshStorage()
            } catch(cancel:CancellationException) {
                rollback()
                throw cancel
            } catch(error:Exception) {
                rollback()
                _message.value=stableError(error)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { selected.forEach { it.delete() } }
                endBusy()
            }
        }
    }

    fun importOutput(record:OutputRecord) { intake(Intake(listOf(record.uri),Intent.FLAG_GRANT_READ_URI_PERMISSION,null)) }

    private val _undoRename=MutableStateFlow<RenameUndo?>(null)
    val undoRename=_undoRename.asStateFlow()
    fun renameOutput(record:OutputRecord,newName:String) {
        operationScope.launch {
            try {
                val verified=outputStore.find(record.jobId,record.itemKey) ?: error("OUTPUT_NOT_AVAILABLE")
                require(verified.id==record.id) { "OUTPUT_NOT_AVAILABLE" }
                val name=com.jumlo.app.core.DocumentNamePolicy.rename(verified.displayName,newName)
                val before=settings.value.outputNames[record.id]
                preferences.setOutputName(record.id,name)
                _undoTrashIds.value=emptyList(); _undoTrashId.value=null
                _undoRename.value=RenameUndo(record.id,before,name)
                _message.value="OUTPUT_RENAMED"
            } catch(cancel:CancellationException) { throw cancel }
            catch(_:Exception) { notifyMessage("OUTPUT_RENAME_FAILED") }
        }
    }
    fun undoOutputRename(action:RenameUndo) {
        operationScope.launch {
            try {
                if(settings.value.outputNames[action.id]==action.newName) preferences.setOutputName(action.id,action.previousName)
                dismissMessage()
            } catch(cancel:CancellationException) { throw cancel }
            catch(_:Exception) { notifyMessage("OUTPUT_RENAME_FAILED") }
        }
    }

    fun toggleOutputFavorite(id:String) = savePreference { preferences.toggleFavoriteOutput(id) }
    fun createFileFolder(name:String, parentId:String?=null) = savePreference { preferences.createFileFolder(name, parentId) }
    fun renameFileFolder(folderId:String,name:String) = savePreference { preferences.renameFileFolder(folderId,name) }
    fun deleteFileFolder(folderId:String) = savePreference { preferences.deleteFileFolder(folderId) }
    fun moveOutputsToFolder(outputIds:Collection<String>,folderId:String?) = savePreference { preferences.moveOutputsToFolder(outputIds,folderId) }
    fun toggleFolderLock(folderId:String) = savePreference { preferences.toggleFolderLock(folderId) }
    val proEntitlement = billing.entitlement
    fun connectBilling() = billing.connect()
    fun refreshBillingOnResume() = billing.refreshOnResume()
    fun clearBillingStatus() = billing.clearStatusMessage()
    fun launchProPurchase(activity:android.app.Activity,sku:String): Boolean = billing.launchPurchase(activity, sku)
    fun restoreProPurchases() { billing.restorePurchases(userInitiated = true) }
    fun recordProTrialUse() {
        if (com.jumlo.app.data.billing.ProFeaturePolicy.FREE_PRO_TRIAL_USES > 0) {
            savePreference { preferences.incrementProTrialsUsed() }
        }
    }
    fun setProGoldThemeEnabled(enabled: Boolean) = savePreference { preferences.setProGoldThemeEnabled(enabled) }

    /** Reuse an immutable imported source in an operation that actually accepts its MIME type. */
    fun prepareSourceWorkflow(sourceId:String,onReady:()->Unit) { operationScope.launch {
        try {
            initialized.await()
            val source=sources.get(sourceId)
            val tool=OutputWorkflowPolicy.reuseTool(source.mimeType.orEmpty(), source.displayName)
            require(chooseToolWithSources(tool,listOf(sourceId))) { "CAPABILITY_UNAVAILABLE" }
            onReady()
        } catch(cancel:CancellationException) { throw cancel }
        catch(error:Exception) { notifyMessage(stableError(error)) }
    } }

    /** Imported sources already are immutable app-owned snapshots. Reuse their IDs directly,
     * without duplicating bytes or silently changing the selected order. */
    fun prepareSourceBatchWorkflow(targetTool:String,chosen:List<SourceRef>,onReady:()->Unit) {
        val captured=chosen.toList()
        operationScope.launch {
            initialized.await()
            beginBusy()
            try {
                OutputWorkflowPolicy.validate(captured.map {
                    OutputFileChoice(it.id,it.displayName,it.mimeType.orEmpty(),it.sizeBytes ?: -1L)
                },targetTool)
                require(CapabilityRegistry.canProcess(targetTool)) { "CAPABILITY_UNAVAILABLE" }
                withContext(Dispatchers.IO) {
                    captured.forEach { expected ->
                        currentCoroutineContext().ensureActive()
                        val source=sources.get(expected.id)
                        require(source.readable && source.id==expected.id &&
                            source.mimeType==expected.mimeType && source.sizeBytes==expected.sizeBytes) {
                            "SOURCE_NOT_FOUND"
                        }
                        sources.openRead(source.id).use { it.read() } // Verify each snapshot still opens.
                    }
                }
                require(chooseToolWithSources(targetTool,captured.map { it.id })) { "CAPABILITY_UNAVAILABLE" }
                if(targetTool=="file_07") updateForm { it.copy(outputName="Jumlo_Collection.zip") }
                onReady()
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)) }
            finally { endBusy() }
        }
    }

    /** User-selected outputs become owned source snapshots, then use the existing durable job pipeline.
     * Original output bytes and records are never mutated. A failed multi-file handoff rolls back
     * only copies created by this call. The underlying source files are rechecked by SHA-256.
     */
    /** Attaches a verified recent Jumlo output directly into the current workspace queue without reopening SAF. */
    fun attachRecentOutput(record: OutputRecord) {
        val receivingSession = _sessionEpoch.value
        operationScope.launch {
            initialized.await()
            beginBusy()
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    val verified = outputStore.find(record.jobId, record.itemKey)
                    require(verified != null && verified.id == record.id && verified.sha256 == record.sha256 &&
                        verified.mimeType == record.mimeType) { "OUTPUT_NOT_AVAILABLE" }
                    sources.inspect(verified.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (receivingSession == _sessionEpoch.value) {
                    addSource(snapshot.id, snapshot.displayName)
                }
                refreshStorage()
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { notifyMessage(stableError(error)) }
            finally { endBusy() }
        }
    }

    fun prepareOutputWorkflow(targetTool:String, chosen:List<OutputRecord>,onReady:()->Unit) {
        val captured=chosen.toList() // Freeze the actual selection before any suspension.
        operationScope.launch {
            initialized.await()
            beginBusy()
            val staged=mutableListOf<String>()
            var attached=false
            try {
                OutputWorkflowPolicy.validate(captured.map {
                    OutputFileChoice(it.id,it.displayName,it.mimeType,it.sizeBytes)
                },targetTool)
                require(CapabilityRegistry.canProcess(targetTool)) { "CAPABILITY_UNAVAILABLE" }
                withContext(Dispatchers.IO) {
                    for(record in captured) {
                        currentCoroutineContext().ensureActive()
                        val verified=outputStore.find(record.jobId,record.itemKey)
                        require(verified!=null && verified.id==record.id && verified.sha256==record.sha256 &&
                            verified.mimeType==record.mimeType) { "OUTPUT_NOT_AVAILABLE" }
                        // The ContentProvider copies the private, verified published output.
                        // No original output is moved, renamed, overwritten or removed.
                        val snapshot=sources.inspect(verified.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        staged.add(snapshot.id)
                    }
                }
                require(chooseToolWithSources(targetTool,staged.toList())) { "CAPABILITY_UNAVAILABLE" }
                if(targetTool=="file_07") updateForm { it.copy(outputName="Jumlo_Collection.zip") }
                attached=true
                onReady()
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)) }
            finally {
                if(!attached) withContext(NonCancellable + Dispatchers.IO) {
                    staged.forEach { id -> runCatching { sources.discardNewImport(id) } }
                }
                endBusy()
            }
        }
    }
    private val _undoTrashIds=MutableStateFlow<List<String>>(emptyList())
    val undoTrashIds=_undoTrashIds.asStateFlow()
    /** Captured IDs only; a single Undo reverses the complete selection. */
    fun trashOutputs(records:List<OutputRecord>) {
        val captured=records.map {it.id}.distinct()
        if(captured.isEmpty()) return
        operationScope.launch {
            beginBusy()
            try {
                val moved=captured.mapNotNull { outputStore.moveToTrash(it) }.map {it.id}
                if(moved.isNotEmpty()) {
                    _undoTrashIds.value=moved
                    _undoTrashId.value=moved.last()
                    _undoRename.value=null; _message.value="MOVED_TO_TRASH"
                    refreshStorage()
                }
            } catch(cancel:CancellationException) {throw cancel}
            catch(error:Exception) {_message.value=stableError(error)}
            finally {endBusy()}
        }
    }
    fun restoreOutputs(ids:List<String>) {
        if(ids.isEmpty()) return
        operationScope.launch {
            beginBusy()
            try {
                ids.distinct().forEach {outputStore.restoreFromTrash(it)}
                _undoTrashIds.value=emptyList();_undoTrashId.value=null
                _message.value="RESTORED_FROM_TRASH"
                refreshStorage()
            } catch(cancel:CancellationException) {throw cancel}
            catch(error:Exception) {_message.value=stableError(error)}
            finally {endBusy()}
        }
    }
    fun trashOutput(record:OutputRecord) {
        operationScope.launch {
            try {
                val moved=outputStore.moveToTrash(record.id)
                if(moved!=null) { _undoTrashIds.value=listOf(moved.id);_undoTrashId.value=moved.id; _undoRename.value=null; _message.value="MOVED_TO_TRASH"; refreshStorage() }
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { _message.value=stableError(error) }
        }
    }
    fun restoreOutput(outputId:String) {
        operationScope.launch {
            try {
                outputStore.restoreFromTrash(outputId)
                _undoTrashId.value=null
                _undoTrashIds.value=emptyList()
                _message.value="RESTORED_FROM_TRASH"
                refreshStorage()
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { _message.value=stableError(error) }
        }
    }
    /** IDs are captured when the confirmation is shown, never expanded at deletion time. */
    fun purgeTrashIds(outputIds:Set<String>) {
        if(outputIds.isEmpty()) return
        operationScope.launch {
            beginBusy()
            try {
                outputStore.purgeTrashIds(outputIds.toSet())
                _message.value="TRASH_PURGED"
                refreshStorage()
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { _message.value=stableError(error) }
            finally { endBusy() }
        }
    }
    fun submit(onQueued:(String)->Unit) {
        if(!submitting.compareAndSet(false,true)) return
        beginBusy()
        operationScope.launch {
            var newHandle:String?=null
            var newHandleOwner:String?=null
            try {
                initialized.await()
                submissionReset.awaitLatest()
                val state=form.value
                rememberLastTool(state.toolId)
                require(CapabilityRegistry.canProcess(state.toolId)) { "CAPABILITY_UNAVAILABLE" }
                val download=state.toolId.startsWith("dl_")
                require(download || state.sourceIds.isNotEmpty()) { "NO_SOURCES" }
                if(state.toolId in setOf("pdf_07","file_08","pdf_to_docx","pdf_to_pptx","pdf_ocr")) require(state.sourceIds.size==1) { "ONE_SOURCE_REQUIRED" }
                val urlSnapshot=urls.value
                if(download) {
                    val lines=urlSnapshot.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                    require(lines.isNotEmpty() && lines.size<=100 && (state.toolId=="dl_03" || lines.size==1)) { "INVALID_DOWNLOAD_LIST" }
                    lines.forEach { line ->
                        if(DownloadLinkPolicy.requiresMediaExtractor(line)) throw OperationFailure("MEDIA_SELECTION_REQUIRED")
                        HttpPolicy.url(DownloadLinkPolicy.resolveDirectUrl(line),true)
                    }
                }
                // A batch must not fetch the same link twice.
                val effectiveUrlText=if(download){
                    val seen=mutableSetOf<String>()
                    val lines=urlSnapshot.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                    lines.filter { seen.add(it.lowercase()) }.joinToString("\n")
                } else urlSnapshot
                val fingerprint=Hashing.sha256(ByteArrayInputStream((Json.encodeToString(state)+"\n"+if(download) urlSnapshot else "").toByteArray()))
                val previousJobId=lastJobId; if(lastFingerprint==fingerprint && previousJobId!=null) { onQueued(previousJobId); return@launch }
                newHandle=when {
                    download -> effectiveUrlText.toCharArray().let { chars -> try { secrets.putDownload(chars) } finally { chars.fill('\u0000') } }
                    state.toolId=="pdf_protect" -> (state.secret1+"\n"+state.secret2).toCharArray().let { chars -> try { secrets.put(chars) } finally { chars.fill('\u0000') } }
                    state.toolId=="file_encrypted_zip" -> state.secret1.toCharArray().let { chars -> try { secrets.put(chars) } finally { chars.fill('\u0000') } }
                    (state.toolId=="file_07" || state.toolId=="file_08") && state.secret1.isNotBlank() -> state.secret1.toCharArray().let { chars -> try { secrets.put(chars) } finally { chars.fill('\u0000') } }
                    else -> null
                }
                val settings=state.executionSettings(newHandle)
                val candidate=JobRequest(UUID.randomUUID().toString(),state.toolId,if(download) emptyList() else state.sourceIds,1,settings,System.currentTimeMillis())
                val request=draftMutex.withLock { drafts.reserveSubmission(fingerprint,candidate,state) }
                if(request.id==candidate.id) newHandleOwner=request.id
                val reboundHandle=withContext(Dispatchers.IO) { rebindDownloadSubmissionSecret(request,candidate,secrets) }
                val id=jobStore.enqueue(request)
                if(reboundHandle!=null) {
                    when(jobStore.observe(id).first().progress.stage) {
                        JobStage.WAITING_FOR_INPUT -> jobStore.retryFailed(id)
                        JobStage.COMPLETED,JobStage.CANCELLED -> secrets.remove(reboundHandle)
                        else -> Unit
                    }
                }
                lastFingerprint=fingerprint;lastJobId=id
                if(request.id==candidate.id) newHandle=null
                onQueued(id)
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { notifyMessage(stableError(error)) }
            finally {
                withContext(NonCancellable+Dispatchers.IO) {
                    newHandle?.let { handle ->
                        // Room can commit before scheduling reports failure or cancellation.
                        val owner=newHandleOwner
                        if(owner==null || runCatching { jobStore.contains(owner) }.getOrNull()==false) secrets.remove(handle)
                    }
                }
                endBusy();submitting.set(false)
            }
        }
    }
    fun allowNewRun() {
        lastFingerprint=null;lastJobId=null
        submissionReset.request()
    }
    fun pause(job:String) { operationScope.launch {
        try { jobStore.pause(job) }
        catch(cancel:CancellationException) { throw cancel }
        catch(error:Exception) { notifyMessage(stableError(error)) }
    } }
    fun cancel(job:String) { operationScope.launch {
        try { jobStore.cancel(job) }
        catch(cancel:CancellationException) { throw cancel }
        catch(error:Exception) { notifyMessage(stableError(error)) }
    } }
    fun retry(job:JobSnapshot,replacementUrls:String?=null) { operationScope.launch {
        try {
            if(job.request.toolId.startsWith("dl_") && replacementUrls!=null) {
                val config=Json.decodeFromString<DownloadSettings>(job.request.settingsJson)
                val lines=replacementUrls.take(100000).lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                require(lines.isNotEmpty() && lines.size<=100 && (job.request.toolId=="dl_03" || lines.size==1)) { "INVALID_DOWNLOAD_LIST" }
                lines.forEach { line -> HttpPolicy.url(DownloadLinkPolicy.resolveDirectUrl(line), config.cleartextConsent) }
                lines.joinToString("\n").toCharArray().let { chars -> try { secrets.replaceDownload(config.urlSecretHandle,chars) } finally { chars.fill('\u0000') } }
            }
            jobStore.retryFailed(job.request.id)
        } catch(cancel:CancellationException) { throw cancel }
        catch(error:Exception) { _message.value=stableError(error) }
    } }
    fun saveProcessingPreset(name: String) = savePreference {
        val snapshot=form.value
        preferences.setProcessingPreset(ProcessingPreset.capture(name,snapshot))
    }
    fun applyProcessingPreset(preset: ProcessingPreset) {
        if(preset.toolId != form.value.toolId) {notifyMessage("CAPABILITY_UNAVAILABLE");return}
        updateForm { preset.apply(it) }
    }
    fun deleteProcessingPreset(preset: ProcessingPreset) = savePreference {
        preferences.removeProcessingPreset(preset.toolId,preset.name)
    }

    fun finishOnboarding() = savePreference { preferences.setOnboardingCompleted(true) }
    private fun savePreference(block:suspend ()->Unit) { operationScope.launch {
        try { block() } catch(cancel:CancellationException) { throw cancel }
        catch(error:Exception) { _message.value="SETTINGS_SAVE_FAILED";AppDiagnostics.report("workspace",error) }
    } }
    fun setQuickActionIds(ids:List<String>) = savePreference {
        val eligible=CapabilityRegistry.tools.filter {CapabilityRegistry.visible(it.id) && CapabilityRegistry.canProcess(it.id)}.map {it.id}
        // An explicit empty list means the user unpinned everything; do not refill defaults.
        preferences.setQuickActionIds(if (ids.isEmpty()) emptyList()
            else com.jumlo.app.ui.home.HomeActionPolicy.resolve(ids,eligible))
    }
    fun setThemeMode(mode:ThemeMode) = savePreference { preferences.setThemeMode(mode) }
    fun setLanguage(language:AppLanguage) = savePreference { preferences.setLanguage(language) }
    fun setDefaultVideoQuality(value:String) = savePreference { preferences.setDefaultVideoQuality(value) }
    fun setDefaultAudioQuality(value:Int) = savePreference { preferences.setDefaultAudioQuality(value) }
    fun setRespectReducedMotion(enabled:Boolean) = savePreference { preferences.setRespectReducedMotion(enabled) }
    fun setHapticFeedback(enabled:Boolean) = savePreference { preferences.setHapticOnCommit(enabled) }
    fun setHapticIntensity(intensity:com.jumlo.app.model.HapticIntensity) = savePreference { preferences.setHapticIntensity(intensity) }
    fun setSoundsEnabled(enabled:Boolean) = savePreference { preferences.setSoundsEnabled(enabled) }
    fun setFileViewMode(value:FileViewMode) = savePreference { preferences.setFileViewMode(value) }
    fun setColorSystem(value:String) = savePreference { preferences.setColorSystem(value) }
    fun setDynamicColorEnabled(enabled: Boolean) = savePreference { preferences.setDynamicColorEnabled(enabled) }
    fun setFontScale(value:String) = savePreference { preferences.setFontScale(value) }
    fun setMediaServiceUrl(url:String) = savePreference { preferences.setMediaServiceUrl(url) }
    fun setMediaServiceToken(token:String) = savePreference { preferences.setMediaServiceToken(token) }
    fun setDownloadDestinationFolder(treeUri:String,flags:Int) { operationScope.launch {
        try {
            val uri=Uri.parse(treeUri)
            require(uri.scheme=="content") { "INVALID_TREE_URI" }
            val writable=flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            require(writable and Intent.FLAG_GRANT_WRITE_URI_PERMISSION!=0) { "PROVIDER_READ_ONLY" }
            app.contentResolver.takePersistableUriPermission(uri,writable)
            preferences.setDownloadDestinationFolder(treeUri)
        } catch(cancel:CancellationException) { throw cancel }
        catch(error:Exception) { _message.value=stableError(error) }
    } }
    fun resetDownloadDestinationFolder() = savePreference { preferences.resetDownloadDestinationFolder() }
    private val _notificationPermissionEpoch = MutableStateFlow(0)
    val notificationPermissionEpoch: StateFlow<Int> = _notificationPermissionEpoch.asStateFlow()
    fun notificationsGranted(granted:Boolean) {
        _notificationPermissionEpoch.value += 1
        savePreference { preferences.setNotificationsGranted(granted) }
    }
    fun prepareExport(output:OutputRecord) { pendingExport=output }
    fun prepareErrorLogExport() { pendingErrorLogExport=true }
    fun exportErrorLog(target:String?) {
        if(!pendingErrorLogExport) return; pendingErrorLogExport=false
        if(target==null) return
        operationScope.launch(Dispatchers.IO) {
            try {
                val targetUri = Uri.parse(target)
                require(targetUri.scheme.equals("content", ignoreCase = true)) { "CONTENT_URI_REQUIRED" }
                app.contentResolver.openOutputStream(targetUri,"wt")?.use { it.write((errorLog.read()+AppDiagnostics.read()).toByteArray(Charsets.UTF_8)) }
                    ?: throw OperationFailure("EXPORT_WRITE_FAILED")
                _message.value="ERROR_LOG_EXPORTED"
            } catch(cancel:CancellationException) { throw cancel }
            catch(_:Exception) { _message.value="EXPORT_FAILED" }
        }
    }
    fun export(target:String?) {
        val output=pendingExport ?: return;pendingExport=null
        if(target==null) return
        operationScope.launch(Dispatchers.IO) {
            beginBusy()
            try {
                require(Uri.parse(target).scheme=="content") { "CONTENT_URI_REQUIRED" }
                require(Uri.parse(target)!=Uri.parse(output.uri)) { "EXPORT_SAME_DOCUMENT" }
                val resolver=app.contentResolver
                resolver.openInputStream(Uri.parse(output.uri))?.use { input ->
                    resolver.openOutputStream(Uri.parse(target),"wt")?.use { sink ->
                        val buffer=ByteArray(64*1024);var total=0L
                        while(true) { currentCoroutineContext().ensureActive();val n=input.read(buffer);if(n<0) break
                            if(n>0) { sink.write(buffer,0,n);total+=n }
                        };sink.flush();check(total==output.sizeBytes) { "EXPORT_LENGTH_MISMATCH" }
                    } ?: throw OperationFailure("EXPORT_WRITE_FAILED")
                } ?: throw OperationFailure("OUTPUT_MISSING")
                val actual=resolver.openInputStream(Uri.parse(target))?.use { Hashing.sha256(it) } ?: throw OperationFailure("EXPORT_UNVERIFIED")
                check(actual==output.sha256) { "EXPORT_HASH_MISMATCH" }
                _message.value="EXPORT_VERIFIED"
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) {
                val msg = error.message
                _message.value = when (msg) {
                    "CONTENT_URI_REQUIRED", "EXPORT_SAME_DOCUMENT", "OUTPUT_MISSING" -> msg
                    else -> "EXPORT_UNVERIFIED_TARGET_MAY_BE_PARTIAL"
                }
            }
            finally { endBusy() }
        }
    }
    fun reloadTree() { treeRequest { tree.value?.let { treeStore.list(it.treeUri) } ?: treeStore.restore() } }
    fun acceptTree(uri:String,flags:Int) { treeRequest { treeStore.accept(uri,flags) } }
    fun createFolder(name:String) { treeOperation { treeStore.createFolder(it.treeUri,name) } }
    fun renameFile(entry:DocumentEntry,name:String) { treeOperation { treeStore.rename(entry.uri,name) } }
    fun deleteFile(entry:DocumentEntry) { treeOperation { treeStore.deleteFile(entry.uri) } }
    fun copyOrMoveFile(entry:DocumentEntry,move:Boolean,policy:CollisionPolicy) {
        treeOperation { current ->
            val created=treeStore.copyOrMove(entry.uri,current.treeUri,entry.name,move,policy)
            _message.value=if(created==null) "COLLISION_SKIPPED" else if(move) "FILE_MOVED_VERIFIED" else "FILE_COPIED_VERIFIED"
        }
    }
    private fun treeOperation(block:suspend (DocumentListing)->Unit) { treeRequest {
        val current=tree.value ?: throw OperationFailure("NO_FOLDER_SELECTED")
        block(current)
        treeStore.list(current.treeUri)
    } }
    private fun treeRequest(load:suspend ()->DocumentListing?) { operationScope.launch {
        treeOperations.withLock {
            _treeLoad.value=DataLoadStatus.LOADING
            try { _tree.value=load(); _treeLoad.value=DataLoadStatus.READY }
            catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { _treeLoad.value=DataLoadStatus.ERROR; _message.value=stableError(error) }
        }
    } }
    /** Only old reproducible previews/extraction cache. Drafts, trash and resumable jobs stay intact. */
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun cleanTemporary() { operationScope.launch(Dispatchers.IO) {
        beginBusy()
        try {
            val cutoff=System.currentTimeMillis()-7L*24*3600*1000
            val context=currentCoroutineContext()
            com.jumlo.app.core.TemporaryCleanup.removeExpired(app.cacheDir,cutoff) { context.ensureActive() }
            app.imageLoader.memoryCache?.clear()
            app.imageLoader.diskCache?.clear()
            _message.value="CLEANUP_DONE";refreshStorage()
        } catch(cancel:CancellationException) { throw cancel }
        catch(_:Exception) { _message.value="CLEANUP_FAILED" }
        finally { endBusy() }
    } }
    fun refreshStorage() { storageRefresh.getAndSet(operationScope.launch(Dispatchers.IO) {
        val context=currentCoroutineContext()
        fun bytes(file:File):Long { var total=0L;file.walkTopDown().forEach { context.ensureActive();if(it.isFile) total+=it.length() };return total }
        _storage.value=StorageUsage(
            bytes(File(app.filesDir,"inbound")),
            bytes(File(app.filesDir,"processing/results")),
            bytes(File(app.filesDir,"transfers")) + bytes(File(app.noBackupFilesDir,"media-transfers")),
            bytes(app.cacheDir),
            bytes(File(app.filesDir,"processing/trash"))
        )
    })?.cancel() }
    suspend fun isPdfEncrypted(sourceId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            sources.withSeekable(sourceId, UUID.randomUUID().toString()) { file ->
                try {
                    com.jumlo.app.data.pdf.PdfBoxBackend.open(file, null).use { it.isEncrypted }
                } catch (_: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
                    true
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    false
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    suspend fun preview(sourceId:String,page:Int):PreviewFrame = previewSized(sourceId, page, 1600)

    /** Reads only a verified app-owned output, never a caller supplied path or provider URI. */
    suspend fun textOutputPreview(record:OutputRecord,maxChars:Int=500_000):TextOutputPreview = withContext(Dispatchers.IO) {
        require(maxChars in 1..500_000) { "INVALID_PREVIEW_SIZE" }
        val verified=outputStore.find(record.jobId,record.itemKey)
        require(verified?.id==record.id && verified.sha256==record.sha256 && verified.mimeType=="text/plain") { "OUTPUT_NOT_AVAILABLE" }
        val file=File(File(File(app.filesDir,"processing/results"),verified.id),com.jumlo.app.core.SafeNames.basename(verified.displayName))
        val text=StringBuilder(minOf(maxChars,8192))
        var truncated=false
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer=CharArray(8192)
            while(text.length<maxChars) {
                currentCoroutineContext().ensureActive()
                val count=reader.read(buffer,0,minOf(buffer.size,maxChars-text.length))
                if(count<0) break
                text.append(buffer,0,count)
            }
            truncated=reader.read()!=-1
        }
        // Avoid ending a clipped preview halfway through a supplementary Unicode character.
        if(truncated && text.isNotEmpty() && text.last().isHighSurrogate()) text.setLength(text.length-1)
        TextOutputPreview(text.toString(),truncated)
    }

    /** Single-page OCR for the comparison panel. Submission still validates and publishes complete outputs. */
    suspend fun recognizePage(sourceId:String,page:Int,script:com.jumlo.app.data.ocr.OcrScript=com.jumlo.app.data.ocr.OcrScript.AUTO):String = withContext(Dispatchers.IO) {
        val active=currentCoroutineContext()
        val embedded=sources.withSeekable(sourceId,UUID.randomUUID().toString()) { file ->
            val isPdf=file.inputStream().use { stream ->
                val signature=ByteArray(5)
                stream.read(signature)==5 && String(signature,Charsets.US_ASCII)=="%PDF-"
            }
            if(isPdf) com.jumlo.app.data.pdf.PdfPageText.open(file).use { document ->
                require(page in 1..document.numberOfPages) { "PAGE_OUT_OF_RANGE" }
                com.jumlo.app.data.pdf.PdfPageText.extract(document,page-1) { active.ensureActive() }
            } else ""
        }
        if (embedded.isNotBlank()) embedded else {
            val bitmap = BitmapWorkGate.run {
                sources.withSeekable(sourceId, UUID.randomUUID().toString()) { file ->
                    val isPdf = file.inputStream().use { stream ->
                        val signature = ByteArray(5)
                        stream.read(signature) == 5 && String(signature, Charsets.US_ASCII) == "%PDF-"
                    }
                    if (isPdf) {
                        com.jumlo.app.data.pdf.PdfPageRasterizer(file) { active.ensureActive() }.use { raster ->
                            raster.render(page - 1, 2400, minOf(budget.maxBitmapBytes / 2, 32L * 1024 * 1024))
                        }
                    } else {
                        val decodeBudget = (com.jumlo.app.core.ImageWorkPolicy.effectiveBudget(budget.maxBitmapBytes) / 2)
                            .coerceAtLeast(8L * 1024 * 1024)
                        com.jumlo.app.data.processing.BitmapTransforms.decodeSampled(file, decodeBudget, 2560).bitmap
                    }
                }
            }
            try { ocr.recognize(bitmap, script).also { active.ensureActive() } }
            finally { if (!bitmap.isRecycled) bitmap.recycle() }
        }
    }

    /**
     * The original size of a source and how much of it is embedded images, so the
     * compression slider can show a live estimate before the job runs.
     */
    suspend fun compressionProfile(sourceId:String):CompressionProfile? = withContext(Dispatchers.IO) {
        try {
            sources.withSeekable(sourceId,UUID.randomUUID().toString()) { file ->
                val size=file.length()
                if(size<=0L) return@withSeekable null
                val images=runCatching {
                    com.jumlo.app.data.pdf.PdfBoxBackend.open(file,null).use { doc ->
                        com.jumlo.app.data.pdf.PdfBoxBackend.embeddedImageSummary(doc).first
                    }
                }.getOrDefault(0L)
                CompressionProfile(size,images)
            }
        } catch(cancel:CancellationException) { throw cancel }
        catch(_:Exception) { null }
    }

    /** Object-level pre-compression breakdown and honest non-raster / raster limits. */
    suspend fun analyzePdfCompression(sourceId: String): com.jumlo.app.data.pdf.PdfCompressionAnalysis? =
        withContext(Dispatchers.IO) {
            try {
                sources.withSeekable(sourceId, UUID.randomUUID().toString()) { file ->
                    val sha = runCatching { file.inputStream().use { Hashing.sha256(it) } }.getOrNull()
                    val pw = com.jumlo.app.data.pdf.SessionPdfPasswordCache.getAny(sourceId, sha)
                    com.jumlo.app.data.pdf.PdfCompressionAnalyzer.analyze(
                        source = file,
                        password = pw,
                        scratchDir = app.cacheDir
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }

    /** Uses the publication compressor on a private candidate; callers show loading and cancel stale settings. */
    suspend fun measuredCompression(sourceId:String,dpi:Int,quality:Int,targetBytes:Long=0L):CompressionProfile? =
        withContext(Dispatchers.IO) {
            BitmapWorkGate.run {
                sources.withSeekable(sourceId,UUID.randomUUID().toString()) { file ->
                    val active=currentCoroutineContext()
                    val result=com.jumlo.app.data.pdf.PdfCompressionRunner.measure(
                        source=file,scratchDirectory=app.cacheDir,dpi=dpi,quality=quality,
                        codec=com.jumlo.app.data.pdf.AndroidImageCodec(budget.maxBitmapBytes),
                        maxWorkingBytes=budget.maxBitmapBytes,targetBytes=targetBytes,
                        minFreeBytes=budget.minFreeBytes,checkCancel={active.ensureActive()}
                    )
                    CompressionProfile(result.originalBytes,0L,result.outputBytes)
                }
            }
        }
    /** Actual private codec preview. The caller owns/ closes both delivered bitmaps. */
    suspend fun encodedImagePreview(sourceId:String,toolId:String,settingsJson:String):com.jumlo.app.data.processing.EncodedImagePreview {
        var pending:com.jumlo.app.data.processing.EncodedImagePreview?=null
        try {
            val delivered=withContext(Dispatchers.IO) {
                BitmapWorkGate.run {
                    sources.withSeekable(sourceId,UUID.randomUUID().toString()) { file ->
                        val active=currentCoroutineContext()
                        com.jumlo.app.data.processing.ImageEncodingPreview.create(file,app.cacheDir,toolId,settingsJson,
                            budget.maxBitmapBytes,budget.minFreeBytes,checkCancel={active.ensureActive()}).also {pending=it}
                    }
                }
            }
            pending=null
            return delivered
        } catch(oom:OutOfMemoryError) {
            throw OperationFailure("LOW_MEMORY")
        } finally {
            // A cancelled dispatcher/provider handoff must not orphan an already decoded result.
            pending?.close()
        }
    }
    suspend fun thumbnail(sourceId:String,page:Int):PreviewFrame = previewSized(sourceId, page, 240)
    private suspend fun previewSized(sourceId:String,page:Int,maxEdge:Int):PreviewFrame {
        var pending:PreviewFrame?=null
        try {
            val delivered=withContext(Dispatchers.IO) { decodePreview(sourceId,page,maxEdge).also { pending=it } }
            pending=null
            return delivered
        } finally {
            pending?.bitmap?.takeUnless { it.isRecycled }?.recycle()
        }
    }
    private suspend fun decodePreview(sourceId:String,page:Int,maxEdge:Int):PreviewFrame {
        return sources.withSeekable(sourceId,UUID.randomUUID().toString()) { file ->
            val coroutine = currentCoroutineContext()
            coroutine.ensureActive()
            val pdf=file.inputStream().use { val signature=ByteArray(5);it.read(signature)==5 && String(signature,Charsets.US_ASCII)=="%PDF-" }
            if(pdf) ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                val renderer = PdfRendererFactory.open(fd, app.cacheDir) { coroutine.ensureActive() }
                renderer.use { renderer ->
                require(page in 1..renderer.pageCount) { "PAGE_OUT_OF_RANGE" }
                renderer.openPage(page-1).use { p ->
                    val scale=minOf(2.0,maxEdge.toDouble()/maxOf(p.width,p.height).coerceAtLeast(1))
                    var w=(p.width*scale).roundToInt().coerceAtLeast(1)
                    var h=(p.height*scale).roundToInt().coerceAtLeast(1)
                    val maxPixels=(budget.maxBitmapBytes/4L).coerceAtLeast(512L*512L)
                    if(w.toLong()*h>maxPixels) {
                        val down=sqrt(maxPixels.toDouble()/(w.toDouble()*h))
                        w=(w*down).roundToInt().coerceAtLeast(1)
                        h=(h*down).roundToInt().coerceAtLeast(1)
                    }
                    val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                    try { bitmap.eraseColor(Color.WHITE);p.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);PreviewFrame(bitmap,page,renderer.pageCount,p.width,p.height) }
                    catch(t:Throwable) { bitmap.recycle();throw t }
                }
            } }
            else {
                val options=BitmapFactory.Options().apply { inJustDecodeBounds=true };BitmapFactory.decodeFile(file.path,options)
                require(options.outWidth>0 && options.outHeight>0) { "PREVIEW_UNAVAILABLE" }
                val width=options.outWidth;val height=options.outHeight;var sample=1
                while(maxOf(width,height)/sample>maxEdge) sample*=2
                options.inJustDecodeBounds=false;options.inSampleSize=sample;options.inPreferredConfig=Bitmap.Config.ARGB_8888
                val original=BitmapFactory.decodeFile(file.path,options) ?: throw OperationFailure("PREVIEW_UNAVAILABLE")
                try {
                    val orientation=try { ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION,1) } catch(_:Exception) { 1 }
                    val matrix=Matrix().apply { when(orientation) { 2->setScale(-1f,1f);3->setRotate(180f);4->setScale(1f,-1f);5->{setRotate(90f);postScale(-1f,1f)};6->setRotate(90f);7->{setRotate(-90f);postScale(-1f,1f)};8->setRotate(-90f) } }
                    val normalized=if(orientation in 2..8) Bitmap.createBitmap(original,0,0,original.width,original.height,matrix,true) else original
                    if(normalized!==original) original.recycle()
                    PreviewFrame(normalized,1,1,if(orientation in 5..8) height else width,if(orientation in 5..8) width else height)
                } catch(t:Throwable) { original.recycle();throw t }
            }
        }
    }
}

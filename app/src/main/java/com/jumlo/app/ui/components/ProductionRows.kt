package com.jumlo.app.ui.components

import com.jumlo.app.ui.theme.pressFeedback
import com.jumlo.app.ui.util.rememberAppHaptics

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.ui.graphics.graphicsLayer
import com.jumlo.app.ui.theme.LocalReducedMotion
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.semantics.*
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jumlo.app.R
import com.jumlo.app.model.*
import com.jumlo.app.data.jobs.CapabilityRegistry
import com.jumlo.app.ui.theme.QuietTheme
import java.util.Locale
import kotlin.math.roundToInt

private val ByteUnits = listOf("KiB", "MiB", "GiB", "TiB")

fun formatBytes(value:Long?):String {
    if(value==null) return "—"
    if(value<1024) return "\u2066$value B\u2069"
    var n=value.toDouble()/1024; var index=0
    while(n>=1024 && index<ByteUnits.lastIndex) {n/=1024;index++}
    return "\u2066${String.format(Locale.ROOT,"%.1f %s",n,ByteUnits[index])}\u2069"
}

@Composable
fun formatOutputSizeSummary(output: OutputRecord): String {
    val before = output.metadata.originalSizeBytes
    val after = output.sizeBytes
    val sizePart = if (output.metadata.isCompressionResult && before != null && before > 0L) {
        if (before > after) {
            val savedPct = ((before - after).toDouble() * 100.0 / before).roundToInt().coerceIn(0, 99)
            if (savedPct > 0)
                stringResource(R.string.ui_size_before_after, formatBytes(before), formatBytes(after), savedPct)
            else
                stringResource(R.string.pdf_compress_already_optimized) + " · " + formatBytes(after)
        } else {
            stringResource(R.string.pdf_compress_already_optimized) + " · " + formatBytes(after)
        }
    } else formatBytes(after)
    val folderPart = output.metadata.subfolder?.takeIf { it.isNotBlank() }?.let {
        " · " + stringResource(R.string.ui_saved_subfolder, it)
    }.orEmpty()
    return sizePart + folderPart
}

@Composable fun TechnicalText(text:String, modifier:Modifier=Modifier) {
    Text(text,modifier,style=QuietTheme.typography.metadata.copy(textDirection=TextDirection.Content),color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable fun FileMenuRow(name:String,metadata:String,onOpen:(()->Unit)?,icon:ImageVector=Icons.Rounded.InsertDriveFile,selection:Boolean?=null,onSelect:(()->Unit)?=null,showOverflow:Boolean=true,onLongClick:(()->Unit)?=null,leadingPreview:(@Composable ()->Unit)?=null,rowModifier:Modifier=Modifier,menu:@Composable ColumnScope.(()->Unit)->Unit) {
    var expanded by remember {mutableStateOf(false)}
    val haptics=rememberAppHaptics()
    val rowColors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val interactive = selection != null || onOpen != null
    val longPressSelectLabel = stringResource(R.string.ui_select_files)
    Surface(
        modifier = rowModifier
            .then(if (interactive) Modifier.pressFeedback().semantics {
                if (selection != null) {
                    toggleableState = androidx.compose.ui.state.ToggleableState(selection)
                    role = Role.Checkbox
                }
            } else Modifier),
        shape = QuietTheme.shapes.card,
        color = if(selection==true) rowColors.primaryContainer else pillars.cardSurface,
        border = if(selection==true) BorderStroke(1.5.dp, rowColors.primary) else BorderStroke(1.dp, pillars.cardBorder),
        shadowElevation = 0.dp
    ) {
        Box(
            Modifier.fillMaxWidth().then(
                if (interactive) Modifier.combinedClickable(
                    onClick = { haptics.actionClick(); if (selection != null) onSelect?.invoke() else onOpen?.invoke() },
                    onLongClick = onLongClick,
                    onLongClickLabel = if (onLongClick != null) longPressSelectLabel else null
                ) else Modifier
            )
        ) {
        Row(Modifier.fillMaxWidth().padding(start=12.dp,end=4.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            if(selection!=null) Checkbox(selection,onCheckedChange=null)
            else if(leadingPreview!=null) leadingPreview()
            else Icon(icon,null,Modifier.size(24.dp),tint=MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(name,style=QuietTheme.typography.bodyMedium.copy(textDirection=TextDirection.Content),maxLines=1,overflow=TextOverflow.Ellipsis)
                TechnicalText(metadata)
            }
            if(showOverflow) Box {
                IconButton(onClick={haptics.actionClick();expanded=true},modifier=Modifier.pressFeedback()) {Icon(Icons.Rounded.MoreVert,stringResource(R.string.ui_more_actions))}
                DropdownMenu(expanded,{expanded=false}) {menu {expanded=false}}
            }
        }
        }
    }
}

@Composable fun OutputRow(output:OutputRecord,onOpen:()->Unit,onShare:()->Unit,onExport:()->Unit,onReuse:()->Unit,onTrash:()->Unit,selection:Boolean?=null,onSelect:(()->Unit)?=null,onDetails:(()->Unit)?=null,isFavorite:Boolean=false,onFavorite:(()->Unit)?=null,onPrint:(()->Unit)?=null,onRename:(()->Unit)?=null,onLongClick:(()->Unit)?=null,onMoveToFolder:(()->Unit)?=null,rowModifier:Modifier=Modifier) {
    val summary = "${formatOutputSizeSummary(output)} · ${com.jumlo.app.ui.files.fileDateLabel(output.createdAtEpochMs)}"
    val outputIcon=remember(output.mimeType) {
        when {
            output.mimeType=="application/pdf" -> Icons.Rounded.PictureAsPdf
            output.mimeType.startsWith("image/") -> Icons.Rounded.Image
            output.mimeType.startsWith("video/") -> Icons.Rounded.Movie
            output.mimeType.startsWith("audio/") -> Icons.Rounded.AudioFile
            output.mimeType.contains("zip") -> Icons.Rounded.FolderZip
            else -> Icons.Rounded.InsertDriveFile
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
    FileMenuRow(output.displayName,summary,onOpen,icon=outputIcon,selection=selection,onSelect=onSelect,onLongClick=onLongClick,
        leadingPreview={NeonOutputPreview(output,Modifier.size(56.dp))},rowModifier=rowModifier) {close->
        DropdownMenuItem(text={Text(stringResource(R.string.action_open))},onClick={close();onOpen()})
        if(onFavorite!=null) DropdownMenuItem(
            text={Text(stringResource(if(isFavorite) R.string.files_unmark_favorite else R.string.files_mark_favorite))},
            leadingIcon={Icon(if(isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,null,tint=if(isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)},
            onClick={close();onFavorite()})
        if(onPrint!=null) DropdownMenuItem(text={Text(stringResource(R.string.upgrade_print))},leadingIcon={Icon(Icons.Rounded.Print,null)},onClick={close();onPrint()})
        if(onMoveToFolder!=null) DropdownMenuItem(text={Text(stringResource(R.string.files_move_to_folder))},leadingIcon={Icon(Icons.Rounded.Folder,null)},onClick={close();onMoveToFolder()})
        if(onRename!=null) DropdownMenuItem(text={Text(stringResource(R.string.action_rename))},onClick={close();onRename()})
        if(onDetails!=null) DropdownMenuItem(text={Text(stringResource(R.string.action_details))},onClick={close();onDetails()})
        DropdownMenuItem(text={Text(stringResource(R.string.action_share))},onClick={close();onShare()})
        DropdownMenuItem(text={Text(stringResource(R.string.action_save_as))},onClick={close();onExport()})
        DropdownMenuItem(text={Text(stringResource(R.string.action_use_as_input))},onClick={close();onReuse()})
        DropdownMenuItem(text={Text(stringResource(R.string.action_move_to_trash))},onClick={close();onTrash()})
    }
    // Only surface a red warning when an actual public save error occurred, never during the
    // transient window while OutputStore.recordPublicCopy() is still writing to Downloads/Jumlo.
    if(output.publicUri==null && output.publicSaveError!=null) Text(
        stringResource(R.string.ui_private_output_save_as),
        modifier=Modifier.padding(horizontal=12.dp),
        style=QuietTheme.typography.metadata,
        color=MaterialTheme.colorScheme.error
    )
    }
}

@Composable fun stageLabel(stage:JobStage):String=stringResource(when(stage) {
    JobStage.QUEUED->R.string.ui_stage_queued;JobStage.VALIDATING->R.string.ui_stage_validating;JobStage.RUNNING->R.string.ui_stage_running;JobStage.FINALIZING->R.string.ui_stage_finalizing;JobStage.COMPLETED->R.string.ui_stage_completed;JobStage.PARTIAL->R.string.ui_stage_partial;JobStage.FAILED->R.string.ui_stage_failed;JobStage.CANCELLED->R.string.ui_stage_cancelled;JobStage.INTERRUPTED->R.string.ui_stage_interrupted;JobStage.PAUSED->R.string.ui_stage_paused;JobStage.WAITING_FOR_INPUT->R.string.ui_stage_waiting
})
private val ActiveJobStages = setOf(JobStage.QUEUED, JobStage.VALIDATING, JobStage.RUNNING, JobStage.FINALIZING)
private val RetryableJobStages = setOf(JobStage.FAILED, JobStage.PARTIAL, JobStage.INTERRUPTED, JobStage.WAITING_FOR_INPUT)
private val StoppableFailedStages = setOf(JobStage.FAILED, JobStage.PARTIAL, JobStage.WAITING_FOR_INPUT)
private val OverflowJobStages = setOf(JobStage.FAILED, JobStage.PARTIAL, JobStage.INTERRUPTED, JobStage.PAUSED, JobStage.WAITING_FOR_INPUT)
private val FailedOrPartialStages = setOf(JobStage.FAILED, JobStage.PARTIAL)

fun JobSnapshot.isActive()=progress.stage in ActiveJobStages

@OptIn(ExperimentalLayoutApi::class)
@Composable fun TransferRow(job:JobSnapshot,language:AppLanguage,onOpen:(()->Unit)?,onPause:()->Unit,onCancel:()->Unit,onRetry:()->Unit,selection:Boolean?=null,onSelect:(()->Unit)?=null,sourceName:String?=null) {
    val haptics=rememberAppHaptics()
    val tool=remember(job.request.toolId) { CapabilityRegistry.tools.find {it.id==job.request.toolId} }
    val name=tool?.let {if(language.isRtl) it.titleAr else it.titleEn} ?: job.request.toolId
    val rowIcon=when(tool?.pillar) {
        PillarCategory.DOWNLOADS -> Icons.Rounded.Download
        PillarCategory.IMAGES -> Icons.Rounded.Image
        PillarCategory.FILES -> Icons.Rounded.Folder
        else -> Icons.Rounded.Description
    }
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        FileMenuRow(name,stageLabel(job.progress.stage),onOpen,rowIcon,selection=selection,onSelect=onSelect,showOverflow=onOpen!=null || job.isActive() || job.progress.stage in OverflowJobStages) {close->
            if(onOpen!=null) DropdownMenuItem(text={Text(stringResource(R.string.action_details))},onClick={close();onOpen()})
            if(job.isActive() || job.progress.stage==JobStage.PAUSED) {
                if(job.isActive() && job.progress.stage!=JobStage.FINALIZING && job.request.toolId.startsWith("dl_")) DropdownMenuItem(text={Text(stringResource(R.string.action_pause))},onClick={close();onPause()})
                DropdownMenuItem(text={Text(stringResource(R.string.action_cancel))},onClick={close();onCancel()})
            }
            if(job.progress.stage==JobStage.PAUSED) DropdownMenuItem(text={Text(stringResource(R.string.action_resume))},onClick={close();onRetry()})
            else if(job.progress.stage in RetryableJobStages) DropdownMenuItem(text={Text(stringResource(R.string.action_retry_failed))},onClick={close();onRetry()})
            if(job.progress.stage in StoppableFailedStages)
                DropdownMenuItem(text={Text(stringResource(R.string.job_stop_retrying))},onClick={close();onCancel()})
        }
        if(job.isActive()) {
            val total=job.progress.totalUnits
            if(total==null || total<=0) {
                Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(job.progress.completedUnits > 0L) {
                        Text(formatBytes(job.progress.completedUnits),
                            style=QuietTheme.typography.metadataStrong,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                val fraction=(job.progress.completedUnits.toDouble()/total).toFloat().coerceIn(0f,1f)
                val progressState=animateFloatAsState(fraction,
                    animationSpec=if(LocalReducedMotion.current) snap() else spring(dampingRatio=.9f,stiffness=260f),label="job-progress")
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    LinearProgressIndicator(progress={progressState.value},modifier=Modifier.weight(1f))
                    Text(stringResource(R.string.premium_progress_percent,(fraction*100).roundToInt()),
                        style=QuietTheme.typography.metadataStrong,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // Visible one-tap controls for active, paused, failed, or interrupted operations.
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            if(job.request.toolId.startsWith("dl_") && job.isActive() && job.progress.stage!=JobStage.FINALIZING) {
                TextButton(onClick={haptics.actionClick();onPause()},modifier=Modifier.sizeIn(minHeight=48.dp)) {
                    Icon(Icons.Rounded.Pause,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_pause))
                }
            } else if(job.progress.stage==JobStage.PAUSED) {
                TextButton(onClick={haptics.actionClick();onRetry()},modifier=Modifier.sizeIn(minHeight=48.dp)) {
                    Icon(Icons.Rounded.PlayArrow,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_resume))
                }
            } else if(job.progress.stage in RetryableJobStages) {
                TextButton(onClick={haptics.actionClick();onRetry()},modifier=Modifier.sizeIn(minHeight=48.dp)) {
                    Icon(Icons.Rounded.Refresh,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_retry_failed))
                }
            }
            val atFullProgress = job.progress.totalUnits?.let { it > 0L && job.progress.completedUnits >= it } == true
            if((job.isActive() && job.progress.stage!=JobStage.FINALIZING && !atFullProgress) ||
                job.progress.stage in StoppableFailedStages) {
                TextButton(onClick={haptics.secondaryAction();onCancel()},modifier=Modifier.sizeIn(minHeight=48.dp)) {
                    Icon(Icons.Rounded.Close,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(if(job.progress.stage in StoppableFailedStages)
                        R.string.job_stop_retrying else R.string.action_cancel))
                }
            }
        }
        if(job.progress.stage==JobStage.COMPLETED) {
            var ready by remember(job.request.id) { mutableStateOf(false) }
            LaunchedEffect(job.request.id) { ready=true }
            val confirmScaleState=animateFloatAsState(if(ready) 1f else .80f,
                animationSpec=if(LocalReducedMotion.current) snap() else spring(dampingRatio=.62f,stiffness=360f),
                label="job-success-pulse")
            val successColor = QuietTheme.pillars.successPrimary
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.CheckCircle,contentDescription=null,
                    tint=successColor,
                    modifier=Modifier.size(20.dp).graphicsLayer { val s=confirmScaleState.value;scaleX=s;scaleY=s })
                Text(
                    stringResource(if (job.request.toolId.startsWith("dl_")) R.string.brand_completed else R.string.s10_saved_title),
                    style=QuietTheme.typography.navigation,
                    color=successColor
                )
            }
        }
        if(job.outcomes.isNotEmpty() && !job.isActive()) {
            val showErrors = job.progress.stage in StoppableFailedStages
            val (published, notPublished, firstErrorCode) = remember(job.outcomes, showErrors) {
                Triple(
                    job.outcomes.count { it.outputId != null },
                    job.outcomes.count { it.status != ItemStatus.CREATED && it.status != ItemStatus.SKIPPED },
                    if (showErrors) job.outcomes.firstOrNull { it.status != ItemStatus.CREATED && it.errorCode != null }?.errorCode else null
                )
            }
            Text(stringResource(R.string.job_outcomes_summary,published,notPublished),style=QuietTheme.typography.metadata)
            // Single, clear error card shown only for terminal failed/partial/waiting jobs.
            firstErrorCode?.let { code ->
                Surface(
                    color=MaterialTheme.colorScheme.errorContainer.copy(alpha=0.55f),
                    shape=MaterialTheme.shapes.medium,
                    modifier=Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        if (sourceName != null && job.progress.stage in FailedOrPartialStages)
                            Text(sourceName,style=QuietTheme.typography.metadataStrong.copy(textDirection=TextDirection.Content),color=MaterialTheme.colorScheme.onErrorContainer)
                        Text(stringResource(userMessageResource(code)),style=QuietTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }
    }
}

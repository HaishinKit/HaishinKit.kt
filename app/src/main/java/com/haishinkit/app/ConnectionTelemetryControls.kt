package com.haishinkit.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Suppress("ktlint:standard:function-naming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConnectionTelemetryControls(
    telemetry: ConnectionTelemetry,
    targetBitrate: Int,
    compact: Boolean,
) {
    val state by telemetry.state.collectAsState()
    val history by telemetry.history.collectAsState()
    var showing by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var samplePosition by remember { mutableStateOf(1f) }
    var historySample by remember { mutableStateOf<com.haishinkit.stream.StreamSessionRecordedSample?>(null) }
    var historyEvents by remember { mutableStateOf<List<com.haishinkit.stream.StreamSessionRecordedEvent>>(emptyList()) }
    var historyPoints by remember { mutableStateOf<List<ConnectionRatePoint>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val exporter =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")) { uri ->
            val id = exportId
            exportId = null
            if (uri != null && id != null) scope.launch { runCatching { telemetry.export(id, uri) }.onSuccess { failed = false }.onFailure { failed = true } }
        }
    val jsonExporter =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-ndjson")) { uri ->
            val id = exportId
            exportId = null
            if (uri != null && id != null) scope.launch { runCatching { telemetry.exportJsonLines(id, uri) }.onSuccess { failed = false }.onFailure { failed = true } }
        }
    LaunchedEffect(showing) { if (showing) telemetry.refreshHistory() }
    LaunchedEffect(selectedId) {
        historyPoints = null
        samplePosition = 1f
        historySample = null
        historyEvents = emptyList()
        selectedId?.let { id ->
            runCatching {
                historySample = telemetry.latestSample(id)
                historyEvents = telemetry.events(id)
                telemetry.points(id)
            }.onSuccess { historyPoints = it }.onFailure {
                historyPoints = emptyList()
                failed = true
            }
        }
    }
    if (compact) {
        val statistics = state.statistics
        if (statistics != null) {
            Surface(onClick = { showing = true }, shape = MaterialTheme.shapes.large, color = PreviewColors.container) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column {
                        Text(stringResource(R.string.stats_measured_tx), color = PreviewColors.content, style = MaterialTheme.typography.labelSmall)
                        Text(rate(statistics.sendBitrate), color = PreviewColors.content, fontFamily = FontFamily.Monospace)
                    }
                    RateChart(state.points, Modifier.weight(1f).height(36.dp))
                    Text(
                        stringResource(
                            if (state.storageError) {
                                R.string.stats_not_saved
                            } else if (state.limited) {
                                R.string.stats_live_only
                            } else {
                                R.string.stats_details
                            },
                        ),
                        color = if (state.storageError || state.limited) MaterialTheme.colorScheme.error else PreviewColors.content,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        } else {
            Surface(shape = MaterialTheme.shapes.large, color = PreviewColors.container) {
                TextButton(onClick = { showing = true }) { Text(stringResource(R.string.stats_history), color = PreviewColors.content) }
            }
        }
    } else {
        LiveConnectionMetrics(state, targetBitrate)
        TextButton(onClick = { showing = true }) { Text(stringResource(R.string.stats_history)) }
    }
    if (showing) {
        ModalBottomSheet(onDismissRequest = { showing = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.stats_title), style = MaterialTheme.typography.titleLarge)
                if (failed) Text(stringResource(R.string.stats_history_error), color = MaterialTheme.colorScheme.error)
                val selected = history.firstOrNull { it.id == selectedId }
                if (selected == null) {
                    LiveConnectionMetrics(state, targetBitrate)
                    HorizontalDivider()
                    Text(stringResource(R.string.stats_history), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.stats_retention), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (history.isEmpty()) Text(stringResource(R.string.stats_no_history))
                    history.forEach { entry ->
                        Surface(onClick = { selectedId = entry.id }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(date(entry.startedAtMillis), style = MaterialTheme.typography.titleSmall)
                                Text("${entry.protocol} · ${entry.videoCodec} · ${duration(entry.durationMillis)}", style = MaterialTheme.typography.bodyMedium)
                                Text("${status(entry.status)} · ${rate(entry.averageSendBitrate)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    TextButton(onClick = { selectedId = null }) { Text(stringResource(R.string.stats_back)) }
                    Text(date(selected.startedAtMillis), style = MaterialTheme.typography.titleMedium)
                    Text("${selected.protocol} · ${selected.videoCodec} · ${duration(selected.durationMillis)} · ${status(selected.status)}")
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Metric(stringResource(R.string.stats_average_tx), rate(selected.averageSendBitrate))
                        Metric(stringResource(R.string.stats_peak_tx), rate(selected.peakSendBitrate))
                    }
                    if (historyPoints == null) Text(stringResource(R.string.stats_loading)) else RateChart(historyPoints.orEmpty(), Modifier.fillMaxWidth().height(120.dp), historySample?.elapsedNanos?.div(1_000_000))
                    Text(stringResource(R.string.stats_chart_history), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (selected.sampleCount > 0) {
                        Slider(value = samplePosition, onValueChange = { samplePosition = it }, onValueChangeFinished = {
                            scope.launch {
                                runCatching { telemetry.sampleAt(selected.id, (selected.durationMillis * 1_000_000 * samplePosition.toDouble()).toLong()) }.onSuccess {
                                    historySample = it
                                    failed = false
                                }.onFailure { failed = true }
                            }
                        })
                        Text(stringResource(R.string.stats_sample_selection_help), style = MaterialTheme.typography.bodySmall)
                    }
                    historySample?.let { sample ->
                        Text(stringResource(R.string.stats_last_sample, DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(sample.timestampMillis))), style = MaterialTheme.typography.labelMedium)
                        LiveConnectionMetrics(ConnectionTelemetryState(statistics = sample.statistics), sample.statistics.encoding?.configuredVideoBitrate, showStatus = false)
                    }
                    if (historyEvents.isNotEmpty()) {
                        Text(stringResource(R.string.stats_events), style = MaterialTheme.typography.titleMedium)
                        historyEvents.forEach { event ->
                            Column {
                                Text("${duration(event.elapsedNanos / 1_000_000)} · ${eventLabel(event.name)}", style = MaterialTheme.typography.bodyMedium)
                                event.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                    if (selected.limited) Text(stringResource(R.string.stats_limit), color = MaterialTheme.colorScheme.error)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = {
                            exportId = selected.id
                            exporter.launch("HaishinKit-${selected.id}.sqlite")
                        }) { Text(stringResource(R.string.stats_export)) }
                        TextButton(onClick = {
                            exportId = selected.id
                            jsonExporter.launch("HaishinKit-${selected.id}.jsonl")
                        }) { Text(stringResource(R.string.stats_export_json)) }
                        TextButton(onClick = { deleting = true }) { Text(stringResource(R.string.stats_delete)) }
                    }
                    Text(stringResource(R.string.stats_export_help), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { showing = false }) { Text(stringResource(R.string.stats_close)) }
            }
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.stats_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    selectedId?.let { id -> scope.launch { runCatching { telemetry.delete(id) }.onSuccess { selectedId = null }.onFailure { failed = true } } }
                }) { Text(stringResource(R.string.stats_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.stats_cancel)) } },
        )
    }
}

@Suppress("ktlint:standard:function-naming")
@Composable
private fun LiveConnectionMetrics(
    state: ConnectionTelemetryState,
    targetBitrate: Int?,
    showStatus: Boolean = true,
) {
    val statistics = state.statistics
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric(stringResource(R.string.stats_measured_tx), rate(statistics?.sendBitrate))
            Metric(stringResource(R.string.stats_target), rate(targetBitrate?.toDouble()))
            Metric(stringResource(R.string.stats_encoded_video), rate(statistics?.encoding?.video?.bitrate))
            Metric(stringResource(R.string.stats_encoded_audio), rate(statistics?.encoding?.audio?.bitrate))
            Metric(stringResource(R.string.stats_capture_fps), statistics?.capture?.completedRequestsPerSecond?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: "—")
            Metric(stringResource(R.string.stats_encoder_fps), statistics?.encoding?.video?.outputsPerSecond?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: "—")
            Metric(stringResource(R.string.stats_measured_rx), rate(statistics?.receiveBitrate))
            Metric(stringResource(R.string.stats_queue), statistics?.queuedSendBytes?.let { if (it < 1024) "$it B" else String.format(Locale.getDefault(), "%.1f KB", it / 1024.0) } ?: "—")
            Metric(stringResource(R.string.stats_rtt), statistics?.roundTripTimeMillis?.let { String.format(Locale.getDefault(), "%.1f ms", it) } ?: "—")
            Metric(stringResource(R.string.stats_loss), statistics?.videoPacketLossFraction?.let { String.format(Locale.getDefault(), "%.1f%%", it * 100) } ?: "—")
            Metric(stringResource(R.string.stats_bandwidth), rate(statistics?.estimatedAvailableBitrate?.toDouble()))
            Metric(stringResource(R.string.stats_retransmitted), statistics?.totalPacketsRetransmitted?.toString() ?: "—")
        }
        if (state.points.isNotEmpty()) {
            RateChart(state.points, Modifier.fillMaxWidth().height(64.dp))
            Text(stringResource(R.string.stats_chart_live), style = MaterialTheme.typography.labelSmall)
        }
        if (showStatus) {
            Text(
                stringResource(
                    if (state.storageError) {
                        R.string.stats_storage_error
                    } else if (state.limited) {
                        R.string.stats_limit
                    } else if (state.recording) {
                        R.string.stats_saving
                    } else {
                        R.string.stats_idle
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (state.storageError || state.limited) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (statistics?.receiverReportAgeMillis != null || statistics?.estimatedAvailableBitrateAgeMillis != null) {
            Text(stringResource(R.string.stats_feedback_age, statistics.receiverReportAgeMillis?.toString() ?: "—", statistics.estimatedAvailableBitrateAgeMillis?.toString() ?: "—"), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Suppress("ktlint:standard:function-naming")
@Composable
private fun Metric(
    label: String,
    value: String,
) {
    Column(Modifier.widthIn(min = 100.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}

@Suppress("ktlint:standard:function-naming")
@Composable
private fun RateChart(
    points: List<ConnectionRatePoint>,
    modifier: Modifier = Modifier,
    selectedElapsedMillis: Long? = null,
) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        if (points.isEmpty()) return@Canvas
        val first = points.first().elapsedMillis
        val span = (points.last().elapsedMillis - first).coerceAtLeast(1)
        val maximum = points.maxOf { it.bitrate }.coerceAtLeast(1.0)
        val path = Path()
        points.forEachIndexed { index, point ->
            val x = (point.elapsedMillis - first).toFloat() / span * size.width
            val y = size.height - (point.bitrate / maximum * (size.height - 4)).toFloat() - 2
            if (index == 0 || point.attemptId != points[index - 1].attemptId) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawLine(color.copy(alpha = 0.2f), androidx.compose.ui.geometry.Offset(0f, size.height - 1), androidx.compose.ui.geometry.Offset(size.width, size.height - 1))
        drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
        selectedElapsedMillis?.let { selected ->
            val x = ((selected - first).toDouble() / span * size.width).toFloat().coerceIn(0f, size.width)
            drawLine(color.copy(alpha = 0.6f), androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), strokeWidth = 1.dp.toPx())
        }
    }
}

private fun rate(value: Double?): String = value?.let { String.format(Locale.getDefault(), "%.0f kbps", it / 1000) } ?: "—"

private fun date(millis: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))

private fun duration(millis: Long): String = String.format(Locale.ROOT, "%d:%02d", millis / 60_000, millis / 1000 % 60)

@Composable
private fun status(value: String): String =
    stringResource(
        when (value) {
            "failed" -> R.string.stats_failed
            "interrupted" -> R.string.stats_interrupted
            "disconnected" -> R.string.stats_disconnected
            else -> R.string.stats_stopped
        },
    )

@Composable
private fun eventLabel(value: String): String =
    stringResource(
        when (value) {
            "connection_attempt" -> R.string.stats_event_attempt
            "connection_success" -> R.string.stats_event_connected
            "publish_started" -> R.string.stats_event_publishing
            "media_send_started" -> R.string.stats_event_media
            "media_send_resumed" -> R.string.stats_event_media_resumed
            "rtp_media_submitted" -> R.string.stats_event_rtp_submitted
            "recording_limit" -> R.string.stats_limit
            "reconnect" -> R.string.stats_event_reconnect
            "disconnected", "connection_closed", "connection_error" -> R.string.stats_event_disconnected
            "recording_stopped" -> R.string.stats_event_recording_stopped
            else -> R.string.stats_event_open
        },
    )

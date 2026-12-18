package app.clearsms.ui.cleanup

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.clearsms.R
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.CleanupHistoryEvent
import app.clearsms.domain.model.CleanupPolicy
import app.clearsms.domain.model.CleanupRetention
import app.clearsms.domain.model.CleanupTrigger
import app.clearsms.ui.common.ClockFormat
import app.clearsms.ui.common.RelativeTime
import app.clearsms.ui.common.rememberIs24Hour
import app.clearsms.ui.common.rememberRelativeTimeStrings
import app.clearsms.ui.components.TooltipIconButton
import java.time.Instant
import java.time.ZoneId

/**
 * Message cleanup overview: per-category auto-delete rules with a live
 * preview before saving, manual review entry points for every category,
 * always-kept senders and the recorded cleanup history. Reached from
 * Settings → Messages → Message cleanup.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageCleanupScreen(
    onBack: () -> Unit,
    onOpenReview: (CleanupGroup, Long?) -> Unit,
    viewModel: MessageCleanupViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var editingGroup by remember { mutableStateOf<CleanupGroup?>(null) }
    val relativeStrings = rememberRelativeTimeStrings()
    val is24Hour = rememberIs24Hour()

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.cleanup_title)) },
                navigationIcon = {
                    TooltipIconButton(
                        label = stringResource(R.string.action_back),
                        onClick = onBack,
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    )
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Text(
                    text = stringResource(R.string.cleanup_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            item { SectionHeader(stringResource(R.string.cleanup_rules_header)) }
            item { Caption(stringResource(R.string.cleanup_rules_note)) }
            items(CleanupPolicy.AUTO_GROUPS, key = { it.name }) { group ->
                val groupUi = state.groups.firstOrNull { it.group == group }
                val retention = groupUi?.retention ?: state.retentions[group] ?: CleanupPolicy.defaultRetention(group)
                val count = groupUi?.messageCount ?: 0
                val bytes = groupUi?.bodyBytes ?: 0L
                val ruleSummary =
                    if (retention.isKeep) {
                        stringResource(R.string.cleanup_rule_keep_summary)
                    } else {
                        stringResource(
                            R.string.cleanup_rule_auto_summary,
                            durationLabel(retention.hours ?: 0L),
                            groupUi?.ruleStats?.messageCount ?: 0,
                        )
                    }
                CleanupRuleRow(
                    group = group,
                    messageCount = count,
                    bodyBytes = bytes,
                    ruleSummary = ruleSummary,
                    onClick = { editingGroup = group },
                )
            }
            item { SectionHeader(stringResource(R.string.cleanup_review_header)) }
            items(CleanupGroup.entries.toList(), key = { "manual-${it.name}" }) { group ->
                val groupUi = state.groups.firstOrNull { it.group == group }
                ManualReviewRow(
                    group = group,
                    messageCount = groupUi?.messageCount ?: 0,
                    bodyBytes = groupUi?.bodyBytes ?: 0L,
                    onClick = { onOpenReview(group, null) },
                )
            }
            item { SectionHeader(stringResource(R.string.cleanup_keep_senders_header)) }
            if (state.keepSenders.isEmpty()) {
                item { Caption(stringResource(R.string.cleanup_keep_senders_empty)) }
            } else {
                item {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Text(
                            text =
                                pluralStringResource(
                                    R.plurals.cleanup_keep_senders_count,
                                    state.keepSenders.size,
                                    state.keepSenders.size,
                                ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        state.keepSenders.sorted().forEach { sender ->
                            Text(
                                text = sender,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            item { SectionHeader(stringResource(R.string.cleanup_history_header)) }
            if (state.history.isEmpty()) {
                item { Caption(stringResource(R.string.cleanup_history_empty)) }
            } else {
                items(state.history.take(50)) { event ->
                    HistoryRow(event = event, relativeStrings = relativeStrings, is24Hour = is24Hour)
                }
                if (state.recycleBinEnabled) {
                    item { Caption(stringResource(R.string.cleanup_history_bin_note)) }
                }
            }
        }
    }

    editingGroup?.let { group ->
        val current = state.retentions[group] ?: CleanupPolicy.defaultRetention(group)
        val groupUi = state.groups.firstOrNull { it.group == group }
        CleanupRetentionDialog(
            group = group,
            currentRetention = current,
            messageCount = groupUi?.messageCount ?: 0,
            bodyBytes = groupUi?.bodyBytes ?: 0L,
            preview = state.preview?.takeIf { it.group == group },
            onPreview = { option -> viewModel.previewRule(group, option) },
            onSave = { option ->
                viewModel.setRetention(group, option)
                editingGroup = null
            },
            onReview = { option ->
                editingGroup = null
                onOpenReview(group, option.hours)
            },
            onDismiss = { editingGroup = null },
        )
    }
}

@Composable
private fun CleanupRetentionDialog(
    group: CleanupGroup,
    currentRetention: CleanupRetention,
    messageCount: Int,
    bodyBytes: Long,
    preview: CleanupRulePreview?,
    onPreview: (CleanupRetention) -> Unit,
    onSave: (CleanupRetention) -> Unit,
    onReview: (CleanupRetention) -> Unit,
    onDismiss: () -> Unit,
) {
    // Keyed by group: opening the dialog for a category always starts on its
    // saved rule, not the last option tried for the previous one.
    var selected by remember(group) { mutableStateOf(currentRetention) }
    LaunchedEffect(group) { onPreview(currentRetention) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(groupLabel(group)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.cleanup_group_summary,
                            messageCount,
                            messageCount,
                            formatBytes(bodyBytes),
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                CleanupPolicy.optionsFor(group).forEach { option ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = selected == option,
                                    onClick = {
                                        selected = option
                                        onPreview(option)
                                    },
                                    role = Role.RadioButton,
                                ).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == option, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(retentionLabel(option))
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                when {
                    selected.isKeep -> {
                        Text(
                            text = stringResource(R.string.cleanup_preview_keep),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    preview == null || preview.retention != selected || preview.computing -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.cleanup_preview_checking),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }

                    else -> {
                        Text(
                            text = stringResource(R.string.cleanup_preview_would_delete, preview.count, formatBytes(preview.bytes)),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                TextButton(onClick = { onReview(selected) }, enabled = !selected.isKeep) {
                    Text(stringResource(R.string.cleanup_review_button))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(selected) }) {
                Text(stringResource(R.string.cleanup_save_rule))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun CleanupRuleRow(
    group: CleanupGroup,
    messageCount: Int,
    bodyBytes: Long,
    ruleSummary: String,
    onClick: () -> Unit,
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(groupLabel(group)) },
        supportingContent = {
            Column {
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.cleanup_group_summary,
                            messageCount,
                            messageCount,
                            formatBytes(bodyBytes),
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = ruleSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun ManualReviewRow(
    group: CleanupGroup,
    messageCount: Int,
    bodyBytes: Long,
    onClick: () -> Unit,
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(groupLabel(group)) },
        supportingContent = {
            Column {
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.cleanup_group_summary,
                            messageCount,
                            messageCount,
                            formatBytes(bodyBytes),
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (group == CleanupGroup.PERSONAL) {
                    Text(
                        text = stringResource(R.string.cleanup_group_personal_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Caption(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun HistoryRow(
    event: CleanupHistoryEvent,
    relativeStrings: RelativeTime.Strings,
    is24Hour: Boolean,
) {
    val dateLabel = RelativeTime.dateLabel(event.at, relativeStrings)
    val clock =
        ClockFormat.clock(
            Instant.ofEpochMilli(event.at).atZone(ZoneId.systemDefault()),
            is24Hour,
            relativeStrings.locale,
        )
    val timestamp = "$dateLabel, $clock"
    val trigger =
        stringResource(
            if (event.trigger == CleanupTrigger.AUTO) {
                R.string.cleanup_trigger_auto
            } else {
                R.string.cleanup_trigger_manual
            },
        )
    val group = groupLabel(event.group)
    val rule =
        event.retention?.hours?.let { hours ->
            stringResource(R.string.cleanup_history_rule, durationLabel(hours))
        }
    val countText =
        pluralStringResource(
            R.plurals.cleanup_group_summary,
            event.count,
            event.count,
            formatBytes(event.bytes),
        )
    Text(
        text = listOfNotNull(timestamp, trigger, group, rule, countText).joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

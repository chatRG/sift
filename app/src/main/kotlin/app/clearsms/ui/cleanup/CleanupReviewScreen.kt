package app.clearsms.ui.cleanup

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import app.clearsms.R
import app.clearsms.data.db.CleanupMessageRow
import app.clearsms.domain.cleanup.CleanupAiStatus
import app.clearsms.domain.cleanup.CleanupAiSuggestion
import app.clearsms.domain.cleanup.CleanupAiVerdict
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.ui.common.RelativeTime
import app.clearsms.ui.common.rememberRelativeTimeStrings
import app.clearsms.ui.components.SwipeDismissSnackbarHost
import app.clearsms.ui.components.TooltipIconButton

/**
 * Manual review list for one cleanup group. Shows the real messages the
 * filter matches, lets the user tick messages, suggests on-device AI junk
 * candidates for grey-zone categories only (never auto-selected), confirms
 * with the surviving finance/reminder facts, and offers Undo after delete.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupReviewScreen(
    onBack: () -> Unit,
    viewModel: CleanupReviewViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val items = viewModel.pagingMessages.collectAsLazyPagingItems()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val undoLabel = stringResource(R.string.cleanup_undo)
    val deletionEvent = state.deletionEvent

    LaunchedEffect(deletionEvent?.id) {
        val event = deletionEvent ?: return@LaunchedEffect
        val message =
            context.resources.getQuantityString(
                if (event.toBin) R.plurals.cleanup_deleted_to_bin else R.plurals.cleanup_deleted_permanently,
                event.movedCount,
                event.movedCount,
            )
        val result =
            snackbarHostState.showSnackbar(
                message = message,
                actionLabel = if (event.toBin && event.movedCount > 0) undoLabel else null,
                duration = SnackbarDuration.Long,
            )
        if (result == SnackbarResult.ActionPerformed) viewModel.undoLastDeletion()
        viewModel.onDeletionEventShown()
    }

    val groupName = groupLabel(state.group)
    val title = stringResource(R.string.cleanup_review_title, groupName)
    val relativeStrings = rememberRelativeTimeStrings()
    val isAiGroup = state.group == CleanupGroup.PROMOTIONAL || state.group == CleanupGroup.BUSINESS
    val emptyLoaded =
        items.itemCount == 0 &&
            items.loadState.refresh is LoadState.NotLoading &&
            items.loadState.append is LoadState.NotLoading

    Scaffold(
        snackbarHost = { SwipeDismissSnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(title) },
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
            item(key = "summary") {
                val hours = state.hours
                val summaryText =
                    if (hours == null) {
                        pluralStringResource(
                            R.plurals.cleanup_review_summary_all,
                            state.totalCount,
                            state.totalCount,
                            formatBytes(state.totalBytes),
                        )
                    } else {
                        pluralStringResource(
                            R.plurals.cleanup_review_summary_older,
                            state.totalCount,
                            state.totalCount,
                            formatBytes(state.totalBytes),
                            durationLabel(hours),
                        )
                    }
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item(key = "ages") {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.availableAgeOptions.forEach { option ->
                        FilterChip(
                            selected = state.hours == option,
                            onClick = { viewModel.setHours(option) },
                            label = { Text(ageLabel(option)) },
                        )
                    }
                }
            }
            item(key = "selection") {
                SelectionSummary(
                    state = state,
                    onSelectAll = viewModel::selectAll,
                    onClearSelection = viewModel::clearSelection,
                    onDeleteSelected = viewModel::requestDelete,
                )
            }
            if (isAiGroup) {
                item(key = "ai") {
                    CleanupAiStrip(
                        state = state,
                        onRun = viewModel::runAiSort,
                        onDownload = viewModel::downloadAi,
                        onSelectJunk = viewModel::selectAiSuggestedJunk,
                    )
                }
            }
            if (emptyLoaded) {
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.cleanup_review_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            } else {
                items(
                    count = items.itemCount,
                    key = items.itemKey { it.message.id },
                ) { index ->
                    val row = items[index] ?: return@items
                    CleanupMessageItem(
                        row = row,
                        checked = row.message.id in state.selection,
                        suggestion = state.aiSuggestions[row.message.id],
                        keepSender = row.message.normalizedSender in state.keepSenders,
                        timeText = RelativeTime.format(row.message.timestamp, relativeStrings),
                        onToggle = {
                            viewModel.toggle(
                                messageId = row.message.id,
                                byteSize =
                                    row.message.body
                                        .toByteArray(Charsets.UTF_8)
                                        .size
                                        .toLong(),
                                locked = row.hasLiveReminder,
                            )
                        },
                        onKeepSender = { viewModel.keepSender(row.message.normalizedSender) },
                    )
                }
            }
        }
    }

    if (state.showConfirm) {
        CleanupConfirmDialog(
            state = state,
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::dismissConfirm,
        )
    }
}

@Composable
private fun SelectionSummary(
    state: CleanupReviewUiState,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onDeleteSelected: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onSelectAll, enabled = state.selectAllCount > 0 && !state.deleting) {
                Text(stringResource(R.string.cleanup_select_all, state.selectAllCount))
            }
            if (state.selection.isNotEmpty()) {
                TextButton(onClick = onClearSelection, enabled = !state.deleting) {
                    Text(stringResource(R.string.cleanup_clear_selection))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text =
                    pluralStringResource(
                        R.plurals.cleanup_selected_summary,
                        state.selectedCount,
                        state.selectedCount,
                        formatBytes(state.selectedBytes),
                    ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = onDeleteSelected,
                enabled = state.selection.isNotEmpty() && !state.deleting,
            ) {
                Text(stringResource(R.string.cleanup_delete_selected))
            }
        }
        if (state.deleting) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

@Composable
private fun CleanupAiStrip(
    state: CleanupReviewUiState,
    onRun: () -> Unit,
    onDownload: () -> Unit,
    onSelectJunk: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.cleanup_ai_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (state.aiStatus) {
            CleanupAiStatus.AVAILABLE -> {
                FilledTonalButton(onClick = onRun, enabled = !state.aiRunning && !state.deleting) {
                    Text(stringResource(R.string.cleanup_ai_sort_button))
                }
            }

            CleanupAiStatus.DOWNLOADABLE -> {
                OutlinedButton(onClick = onDownload, enabled = !state.aiRunning) {
                    Text(stringResource(R.string.cleanup_ai_download))
                }
            }

            CleanupAiStatus.DOWNLOADING -> {
                Text(
                    text = stringResource(R.string.cleanup_ai_downloading),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (state.aiDownloadingBytes > 0L) {
                    Text(
                        text = stringResource(R.string.cleanup_ai_downloading_bytes, formatBytes(state.aiDownloadingBytes)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            CleanupAiStatus.UNAVAILABLE -> {
                Text(
                    text = stringResource(R.string.cleanup_ai_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (state.aiRunning) {
            val progress = if (state.aiTotal > 0) state.aiDone.toFloat() / state.aiTotal else 0f
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text(
                text = stringResource(R.string.cleanup_ai_sorting, state.aiDone, state.aiTotal),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val suggestions = state.aiSuggestions
        if (suggestions.isNotEmpty()) {
            val junkCount = suggestions.values.count { it.verdict == CleanupAiVerdict.JUNK }
            Text(
                text = stringResource(R.string.cleanup_ai_suggestions_caption, junkCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onSelectJunk, enabled = junkCount > 0 && !state.aiRunning) {
                Text(stringResource(R.string.cleanup_ai_select_junk))
            }
        }
        if (state.aiError) {
            Text(
                text = stringResource(R.string.cleanup_ai_error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun CleanupMessageItem(
    row: CleanupMessageRow,
    checked: Boolean,
    suggestion: CleanupAiSuggestion?,
    keepSender: Boolean,
    timeText: String,
    onToggle: () -> Unit,
    onKeepSender: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val badgeTexts = ArrayList<String>()
    if (suggestion != null) {
        badgeTexts +=
            when (suggestion.verdict) {
                CleanupAiVerdict.JUNK -> {
                    val reason = suggestion.reason
                    if (!reason.isNullOrBlank()) {
                        stringResource(R.string.cleanup_ai_badge_junk_reason, reason)
                    } else {
                        stringResource(R.string.cleanup_ai_badge_junk)
                    }
                }

                CleanupAiVerdict.KEEP -> {
                    stringResource(R.string.cleanup_ai_badge_keep)
                }

                CleanupAiVerdict.UNSURE -> {
                    stringResource(R.string.cleanup_ai_badge_unsure)
                }
            }
    }
    if (row.hasTransaction) badgeTexts += stringResource(R.string.cleanup_badge_finance)
    if (row.hasReminder) badgeTexts += stringResource(R.string.cleanup_badge_reminder)
    if (row.hasLiveReminder) badgeTexts += stringResource(R.string.cleanup_badge_live_reminder)
    if (row.pinned) badgeTexts += stringResource(R.string.cleanup_badge_pinned)
    if (row.hasDraft) badgeTexts += stringResource(R.string.cleanup_badge_draft)
    if (row.hasAttachment) badgeTexts += stringResource(R.string.cleanup_badge_attachment)
    if (keepSender) badgeTexts += stringResource(R.string.cleanup_badge_keep_sender)

    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = { onToggle() },
            enabled = !row.hasLiveReminder,
        )
        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                text = row.message.sender,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = row.message.body,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            Text(
                text = timeText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (badgeTexts.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Text(
                        text = badgeTexts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Box {
            TooltipIconButton(
                label = stringResource(R.string.cleanup_review_more),
                onClick = { menuOpen = true },
                icon = Icons.Outlined.MoreVert,
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.cleanup_keep_sender_action)) },
                    onClick = {
                        menuOpen = false
                        onKeepSender()
                    },
                )
            }
        }
    }
}

@Composable
private fun CleanupConfirmDialog(
    state: CleanupReviewUiState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val count = state.selection.size
    val title =
        if (state.recycleBinEnabled) {
            stringResource(R.string.cleanup_confirm_move_title, count)
        } else {
            stringResource(R.string.cleanup_confirm_delete_title, count)
        }
    val body =
        if (state.recycleBinEnabled) {
            pluralStringResource(R.plurals.cleanup_confirm_body_bin, count, count, formatBytes(state.selectedBytes))
        } else {
            pluralStringResource(R.plurals.cleanup_confirm_body_delete, count, count, formatBytes(state.selectedBytes))
        }
    val facts = state.confirmFacts
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = body)
                Text(
                    text = stringResource(R.string.cleanup_confirm_filter, olderThanLabel(state.hours)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (facts.transactions > 0 && facts.reminders > 0) {
                    Text(
                        text = stringResource(R.string.cleanup_confirm_facts_both, facts.transactions, facts.reminders),
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else if (facts.transactions > 0) {
                    Text(
                        text = stringResource(R.string.cleanup_confirm_facts_transactions, facts.transactions),
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else if (facts.reminders > 0) {
                    Text(
                        text = stringResource(R.string.cleanup_confirm_facts_reminders, facts.reminders),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !state.deleting) {
                Text(
                    stringResource(
                        if (state.recycleBinEnabled) {
                            R.string.cleanup_confirm_move_button
                        } else {
                            R.string.cleanup_confirm_delete_button
                        },
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

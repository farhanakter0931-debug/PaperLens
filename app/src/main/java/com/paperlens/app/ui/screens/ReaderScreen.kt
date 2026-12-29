package com.paperlens.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.paperlens.app.data.model.HighlightSpan
import com.paperlens.app.ui.components.AskPane
import com.paperlens.app.ui.components.BriefPane
import com.paperlens.app.ui.components.PdfPageViewer
import com.paperlens.app.ui.components.accentColor
import com.paperlens.app.ui.components.borderColor
import com.paperlens.app.ui.viewmodel.ReaderTab
import com.paperlens.app.ui.viewmodel.ReaderViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    var tappedSpan by remember { mutableStateOf<HighlightSpan?>(null) }

    LaunchedEffect(state.snackMessage) {
        state.snackMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissSnack()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = state.document?.title ?: "Loading paper…",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (state.pageCount > 0) {
                                Text(
                                    text = "${state.pageCount} pages · ${state.allHighlights.size} highlights",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    actions = {
                        if (state.currentTab == ReaderTab.READ) {
                            IconButton(onClick = viewModel::toggleAllHighlights) {
                                Icon(
                                    imageVector = if (state.showAllHighlights) Icons.Outlined.Visibility
                                    else Icons.Outlined.VisibilityOff,
                                    contentDescription = if (state.showAllHighlights) "Hide highlights" else "Show highlights",
                                    tint = if (state.showAllHighlights) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                        }
                    }
                )

                // 3-tab segmented switcher: Read PDF | Brief | Ask AI
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 10.dp)
                ) {
                    val tabs = ReaderTab.entries
                    tabs.forEachIndexed { index, tab ->
                        SegmentedButton(
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                            selected = state.currentTab == tab,
                            onClick = { viewModel.selectTab(tab) },
                            icon = {
                                val icon = when (tab) {
                                    ReaderTab.READ -> Icons.Outlined.MenuBook
                                    ReaderTab.BRIEF -> Icons.Outlined.AutoAwesome
                                    ReaderTab.ASK -> Icons.Outlined.Forum
                                }
                                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        ) {
                            Text(tab.label, maxLines = 1)
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when {
                state.isLoadingPaper -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "Opening research paper…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                state.loadError != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = state.loadError.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                else -> {
                    when (state.currentTab) {
                        ReaderTab.READ -> {
                            Box(modifier = Modifier.fillMaxSize()) {
                                PdfPageViewer(
                                    pageCount = state.pageCount,
                                    currentPageIndex = state.currentPageIndex,
                                    renderPage = { idx, width -> viewModel.renderPage(idx, width) },
                                    highlightsForPage = { idx -> state.highlightsForPage(idx) },
                                    activeHighlightId = state.activeFocusSpan?.id,
                                    highlightOpacity = settings.highlightOpacity,
                                    onPageChanged = viewModel::setCurrentPage,
                                    onHighlightTapped = { span ->
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        tappedSpan = span
                                    }
                                )

                                // Floating banner when stepping through cited sources
                                val displaySpan = state.activeFocusSpan ?: tappedSpan
                                AnimatedVisibility(
                                    visible = displaySpan != null,
                                    enter = slideInVertically { -it } + fadeIn(),
                                    exit = slideOutVertically { -it } + fadeOut(),
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    displaySpan?.let { span ->
                                        ActiveCitationBanner(
                                            span = span,
                                            isGroupMode = state.activeFocusSpan != null && state.activeFocusSpans.size > 1,
                                            currentIndex = state.activeFocusIndex,
                                            totalCount = state.activeFocusSpans.size,
                                            onPrev = { viewModel.stepFocusHighlight(-1) },
                                            onNext = { viewModel.stepFocusHighlight(1) },
                                            onDismiss = {
                                                viewModel.clearFocusHighlight()
                                                tappedSpan = null
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        ReaderTab.BRIEF -> {
                            BriefPane(
                                analysis = state.document?.analysis,
                                isAnalyzing = state.isAnalyzing,
                                errorMessage = state.analysisError,
                                hasApiKey = settings.isAiReady(viewModel.isFirebaseConfigured),
                                onAnalyze = viewModel::generateAnalysis,
                                onOpenSettings = onOpenSettings,
                                onCopyBrief = { analysis ->
                                    val text = viewModel.buildShareableBrief(analysis)
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("PaperLens Brief", text))
                                    Toast.makeText(context, "Brief copied to clipboard", Toast.LENGTH_SHORT).show()
                                },
                                onShareBrief = { analysis ->
                                    val text = viewModel.buildShareableBrief(analysis)
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, analysis.title)
                                        putExtra(Intent.EXTRA_TEXT, text)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Share paper brief"))
                                },
                                onJumpToEvidence = { ev, category, label, group ->
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    tappedSpan = null
                                    viewModel.jumpToEvidence(ev, category, label, group)
                                }
                            )
                        }

                        ReaderTab.ASK -> {
                            AskPane(
                                messages = state.document?.messages.orEmpty(),
                                draft = state.questionDraft,
                                isAsking = state.isAsking,
                                hasApiKey = settings.isAiReady(viewModel.isFirebaseConfigured),
                                onDraftChange = viewModel::updateQuestionDraft,
                                onSend = { prompt -> viewModel.askQuestion(prompt) },
                                onClearChat = viewModel::clearChat,
                                onOpenSettings = onOpenSettings,
                                onJumpToEvidence = { ev, category, label, group ->
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    tappedSpan = null
                                    viewModel.jumpToEvidence(ev, category, label, group)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveCitationBanner(
    span: HighlightSpan,
    isGroupMode: Boolean,
    currentIndex: Int,
    totalCount: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = span.category.borderColor()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        shadowElevation = 6.dp,
        tonalElevation = 3.dp
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(span.category.accentColor())
                    )
                    Text(
                        text = buildString {
                            append(span.category.displayName)
                            append(" · p. ${span.pageIndex + 1}")
                            if (span.section.isNotBlank()) append(" (${span.section})")
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isGroupMode) {
                        IconButton(onClick = onPrev, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.ChevronLeft, contentDescription = "Previous source", modifier = Modifier.size(18.dp))
                        }
                        Text(
                            text = "${currentIndex + 1}/$totalCount",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(onClick = onNext, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.ChevronRight, contentDescription = "Next source", modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Dismiss highlight banner", modifier = Modifier.size(16.dp))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "\"${span.quote}\"",
                style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (span.whyRelevant.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = span.whyRelevant,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

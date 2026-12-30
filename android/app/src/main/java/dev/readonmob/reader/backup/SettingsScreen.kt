package dev.readonmob.reader.backup

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.FullScreenDialog
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderBottomNav
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.FontNoticesDialog
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.appearance.ReadingFonts
import dev.readonmob.reader.appearance.ReadingSettingsScreen
import dev.readonmob.reader.appearance.SettingsPage
import dev.readonmob.reader.launchIfThere
import dev.readonmob.reader.lookup.AiTarget
import dev.readonmob.reader.lookup.DictionaryCreditsDialog
import dev.readonmob.reader.lookup.DictionaryCreditsText
import dev.readonmob.reader.lookup.DictionaryImportPreview
import dev.readonmob.reader.lookup.DictionaryImportPreviewDialog
import dev.readonmob.reader.lookup.DictionaryPackInfo
import dev.readonmob.reader.lookup.DictionaryRemoveConfirmDialog
import dev.readonmob.reader.lookup.entriesText
import dev.readonmob.reader.navTab
import dev.readonmob.reader.profile.fact
import dev.readonmob.reader.text.TextParagraph
import dev.readonmob.reader.text.TextSlide
import dev.readonmob.reader.text.besideSideBars

internal enum class SettingsRoute { ROOT, DICTIONARIES, CREDITS, BACKUP }

@Composable
internal fun SettingsScreen(
    dictionaryPacks: List<DictionaryPackInfo>,
    savedAiTarget: AiTarget?,
    availableAiTargets: List<AiTarget>?,
    backupStatus: String?,
    pendingPreview: BackupPreview?,
    busy: Boolean,
    onBack: () -> Unit,
    onImportDictionary: (Uri) -> Unit,
    onSaveAiTarget: (AiTarget) -> Unit,
    onClearAiTarget: () -> Unit,
    onExportBackup: (Uri, Boolean) -> Unit,
    onSelectRestoreFile: (Uri) -> Unit,
    onConfirmRestore: (RestoreConflictChoice) -> Unit,
    onCancelRestore: () -> Unit,
    appearance: AppearanceStyle = AppearanceStyle(),
    onApplyAppearance: (AppearanceStyle) -> Unit = {},
    dictionaryImporting: Boolean = false,
    dictionaryStatus: String? = null,
    onCancelDictionaryImport: () -> Unit = {},
    onRemoveDictionaryPack: (DictionaryPackInfo) -> Unit = {},
    onReadDictionaryCredits: (suspend (String) -> DictionaryCreditsText?)? = null,
    onRepairBuiltInDictionary: (() -> Unit)? = null,
    pendingDictionaryImportPreview: DictionaryImportPreview? = null,
    onConfirmDictionaryImport: () -> Unit = {},
    onDismissDictionaryImportPreview: () -> Unit = {},
    pendingDictionaryRemovePack: DictionaryPackInfo? = null,
    onConfirmDictionaryRemove: () -> Unit = {},
    onDismissDictionaryRemove: () -> Unit = {},
    onSelectTab: ((AppDestination) -> Unit)? = null,
    initialRoute: SettingsRoute = SettingsRoute.ROOT,
    backupLibraryStats: BackupLibraryStats? = null,
    backupStatusIsError: Boolean = false,
    onDismissBackupMessage: () -> Unit = {},
    restoreComparison: RestoreComparison? = null,
    onOpenBackupRoute: (() -> Unit)? = null,
) {
    var route by rememberSaveable(initialRoute) { mutableStateOf(initialRoute) }
    var includeEpubs by rememberSaveable { mutableStateOf(true) }
    var showAiPanel by rememberSaveable { mutableStateOf(false) }
    var showAppearanceSheet by rememberSaveable { mutableStateOf(false) }
    var showFontNotices by rememberSaveable { mutableStateOf(false) }
    // Only the ID is saved, so the open credits come back after a turn or after Android ended the app.
    var creditsId by rememberSaveable { mutableStateOf<String?>(null) }
    val creditsPack = dictionaryPacks.firstOrNull { it.creditsId == creditsId }
    var creditsText by remember { mutableStateOf<DictionaryCreditsText?>(null) }

    val dictionaryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onImportDictionary) }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let { onExportBackup(it, includeEpubs) }
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onSelectRestoreFile) }

    LaunchedEffect(route) {
        if (route == SettingsRoute.BACKUP) onOpenBackupRoute?.invoke()
    }

    // An empty list is still loading. A loaded list always has the built-in dictionary.
    LaunchedEffect(dictionaryPacks, creditsId) {
        if (dictionaryPacks.isNotEmpty() && creditsPack == null) creditsId = null
    }

    LaunchedEffect(creditsPack?.editionId) {
        val pack = creditsPack
        creditsText = if (pack != null && onReadDictionaryCredits != null) {
            onReadDictionaryCredits(pack.editionId)
        } else {
            null
        }
    }

    val overlayOpen = showAiPanel || showAppearanceSheet || showFontNotices || creditsPack != null ||
        pendingDictionaryImportPreview != null || pendingDictionaryRemovePack != null || pendingPreview != null
    BackHandler(enabled = route == SettingsRoute.ROOT && !overlayOpen, onBack = onBack)

    val activePreview = pendingPreview
    if (activePreview != null) {
        val resolvedComparison = restoreComparison ?: remember(activePreview) {
            RestoreComparisonBuilder.fromPayload(activePreview.payload)
        }
        RestoreScreen(
            preview = activePreview,
            comparison = resolvedComparison,
            busy = busy,
            onConfirm = onConfirmRestore,
            onDismiss = onCancelRestore,
        )
    } else {
        AskAiTargetPanel(
            open = showAiPanel,
            savedTarget = savedAiTarget,
            availableTargets = availableAiTargets,
            onSelect = { showAiPanel = false; onSaveAiTarget(it) },
            onClear = { showAiPanel = false; onClearAiTarget() },
            onDismiss = { showAiPanel = false },
        ) {
            when (route) {
                SettingsRoute.ROOT -> SettingsRootContent(
                    appearance = appearance,
                    dictionaryPacks = dictionaryPacks,
                    savedAiTarget = savedAiTarget,
                    onBack = onBack,
                    onOpenReadingSettings = { showAppearanceSheet = true },
                    onOpenDictionaries = { route = SettingsRoute.DICTIONARIES },
                    onOpenAskAi = { showAiPanel = true },
                    onOpenBackup = { route = SettingsRoute.BACKUP },
                    onOpenCredits = { route = SettingsRoute.CREDITS },
                    onSelectTab = onSelectTab,
                )
                SettingsRoute.DICTIONARIES -> SettingsDictionariesScreen(
                    dictionaryPacks = dictionaryPacks,
                    importing = dictionaryImporting,
                    statusMessage = dictionaryStatus,
                    onBack = { route = SettingsRoute.ROOT },
                    onImportClick = { dictionaryPicker.launchIfThere(arrayOf("*/*")) },
                    onCancelImport = onCancelDictionaryImport,
                    onRemovePack = onRemoveDictionaryPack,
                    onViewCredits = if (onReadDictionaryCredits != null) ({ pack -> creditsId = pack.creditsId }) else null,
                    onRepairBuiltIn = onRepairBuiltInDictionary,
                )
                SettingsRoute.CREDITS -> SettingsCreditsScreen(
                    dictionaryPacks = dictionaryPacks,
                    onBack = { route = SettingsRoute.ROOT },
                    onOpenFontNotices = { showFontNotices = true },
                    onOpenDictionaryCredits = if (onReadDictionaryCredits != null) ({ pack -> creditsId = pack.creditsId }) else null,
                )
                SettingsRoute.BACKUP -> BackupScreen(
                    stats = backupLibraryStats,
                    includeEpubs = includeEpubs,
                    busy = busy,
                    statusMessage = backupStatus,
                    statusIsError = backupStatusIsError,
                    onDismissMessage = onDismissBackupMessage,
                    onToggleIncludeEpubs = { includeEpubs = it },
                    onSaveClick = { exportPicker.launchIfThere("readonmob-backup.zip") },
                    onRestoreClick = { restorePicker.launchIfThere(arrayOf("application/zip", "*/*")) },
                    onBack = { route = SettingsRoute.ROOT },
                )
            }
        }
    }

    if (showAppearanceSheet) {
        FullScreenDialog(onDismiss = { showAppearanceSheet = false }) {
            val sample = listOf(R.string.appearance_sample_paragraph_1, R.string.appearance_sample_paragraph_2)
                .map { TextSlide(listOf(TextParagraph(stringResource(it))), startWord = null, endWordExclusive = null) }
            ReadingSettingsScreen(
                initial = appearance,
                page = SettingsPage(sample[0], sample[1]),
                onClose = { showAppearanceSheet = false },
                onApply = { updated ->
                    showAppearanceSheet = false
                    onApplyAppearance(updated)
                },
            )
        }
    }
    if (showFontNotices) {
        FontNoticesDialog(onDismiss = { showFontNotices = false })
    }
    creditsPack?.let { pack ->
        DictionaryCreditsDialog(
            title = pack.displayName,
            credits = creditsText,
            provenance = pack.provenance,
            onDismiss = { creditsId = null },
        )
    }
    pendingDictionaryImportPreview?.let { preview ->
        DictionaryImportPreviewDialog(
            preview = preview,
            busy = dictionaryImporting,
            onConfirm = onConfirmDictionaryImport,
            onDismiss = onDismissDictionaryImportPreview,
        )
    }
    pendingDictionaryRemovePack?.let { pack ->
        DictionaryRemoveConfirmDialog(
            pack = pack,
            onConfirm = onConfirmDictionaryRemove,
            onDismiss = onDismissDictionaryRemove,
        )
    }
}

private val DictionaryPackInfo.creditsId: String get() = editionId.ifBlank { language }

@Composable
private fun SettingsRootContent(
    appearance: AppearanceStyle,
    dictionaryPacks: List<DictionaryPackInfo>,
    savedAiTarget: AiTarget?,
    onBack: () -> Unit,
    onOpenReadingSettings: () -> Unit,
    onOpenDictionaries: () -> Unit,
    onOpenAskAi: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenCredits: () -> Unit,
    onSelectTab: ((AppDestination) -> Unit)?,
) {
    val navTabs = remember { AppDestination.entries.map { it.navTab() } }
    val readingSummary = stringResource(
        R.string.settings_reading_summary,
        stringResource(SettingsSummaryFormat.shortFontLabelRes(appearance.font)),
        appearance.fontSizeSp,
        stringResource(SettingsSummaryFormat.lowerThemeLabelRes(appearance.theme)),
    )
    val dictSummary = dictionarySummaryText(dictionaryPacks)
    val aiSummary = savedAiTarget?.label ?: stringResource(R.string.settings_row_ask_ai_unset)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            ReaderBottomNav(
                tabs = navTabs,
                selected = AppDestination.PROFILE,
                onSelect = { target ->
                    if (onSelectTab != null) onSelectTab(target) else if (target == AppDestination.PROFILE) onBack()
                },
            )
        },
    ) { scaffoldPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = scaffoldPadding.calculateBottomPadding())
                .besideSideBars(),
        ) {
            SettingsChevronBack(stringResource(R.string.settings_back_to_profile), onBack)
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().settingsBottomFade(listState, MaterialTheme.colorScheme.background),
                contentPadding = PaddingValues(top = 9.dp, bottom = 24.dp),
            ) {
                item(key = "title") {
                    SettingsPageHeading(
                        text = stringResource(R.string.settings_title),
                        modifier = Modifier.padding(start = 28.dp, end = 28.dp),
                    )
                }
                item(key = "reading-settings") {
                    Spacer(Modifier.height(22.dp))
                    ReadingSettingsCard(
                        appearance = appearance,
                        summary = readingSummary,
                        onClick = onOpenReadingSettings,
                    )
                    Spacer(Modifier.height(26.dp))
                }
                item(key = "dictionaries") {
                    SettingsLinkRow(
                        title = stringResource(R.string.settings_row_dictionaries),
                        subtitle = dictSummary,
                        onClick = onOpenDictionaries,
                    )
                }
                item(key = "ask-ai") {
                    SettingsLinkRow(
                        title = stringResource(R.string.settings_row_ask_ai),
                        subtitle = aiSummary,
                        onClick = onOpenAskAi,
                    )
                }
                item(key = "backup") {
                    SettingsLinkRow(
                        title = stringResource(R.string.settings_row_backup),
                        subtitle = stringResource(R.string.settings_row_backup_sub),
                        onClick = onOpenBackup,
                    )
                }
                item(key = "credits") {
                    SettingsLinkRow(
                        title = stringResource(R.string.settings_row_credits),
                        subtitle = stringResource(
                            if (dictionaryPacks.size > 1) R.string.settings_row_credits_sub_multi else R.string.settings_row_credits_sub,
                        ),
                        onClick = onOpenCredits,
                    )
                }
                item(key = "privacy") {
                    val normalTextScale = LocalDensity.current.fontScale <= 1.15f
                    Text(
                        text = stringResource(R.string.settings_privacy_footer),
                        modifier = Modifier
                            .padding(start = 28.dp, end = 28.dp, top = 28.dp)
                            .then(if (normalTextScale) Modifier.widthIn(max = 282.dp) else Modifier.fillMaxWidth()),
                        style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                        color = MaterialTheme.colorScheme.fact,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadingSettingsCard(
    appearance: AppearanceStyle,
    summary: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val stacked = fontScale >= 1.6f
    val largeText = fontScale > 1.15f
    val sampleFamily = remember(appearance.font) {
        if (appearance.font == ReadingFont.LITERATA) ReadingFonts.literataDisplayFamily
        else ReadingFonts.fontFamily(appearance.font)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 16.dp)
            // A narrow phone puts the summary on two lines, so the card grows with its words.
            .heightIn(min = 112.dp)
            .flushStartRoundEnd(colors.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {},
        contentAlignment = Alignment.CenterStart,
    ) {
        if (stacked) {
            Column(
                modifier = Modifier.padding(start = 28.dp, end = 32.dp, top = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Aa",
                    modifier = Modifier.align(Alignment.CenterHorizontally).clearAndSetSemantics {},
                    style = ReaderType.ui(fontSize = 40.sp, lineHeight = 48.sp, fontFamily = sampleFamily).fullLines(),
                    color = colors.onSurface,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = stringResource(R.string.settings_reading_title),
                    style = ReaderType.title(fontSize = 18.sp, lineHeight = 25.sp).fullLines().copy(lineBreak = LineBreak.Heading),
                    color = colors.onSurface,
                )
                Text(
                    text = summary,
                    style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                    color = colors.panelFact,
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 28.dp, end = if (largeText) 28.dp else 36.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Aa",
                    modifier = Modifier
                        .width(if (largeText) 88.dp else 94.dp)
                        .padding(end = if (largeText) 4.dp else 12.dp)
                        .clearAndSetSemantics {},
                    style = ReaderType.ui(
                        fontSize = with(density) { minOf(50f, 60.dp.toSp().value).sp },
                        lineHeight = 64.sp,
                        fontFamily = sampleFamily,
                    ).fullLines(),
                    color = colors.onSurface,
                    maxLines = 1,
                    softWrap = false,
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 30.dp, bottom = 24.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_reading_title),
                        style = ReaderType.title(fontSize = 18.sp, lineHeight = 25.sp).fullLines().copy(lineBreak = LineBreak.Heading),
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = summary,
                        style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                        color = colors.panelFact,
                    )
                }
            }
        }
    }
}

/** Flush at the start edge with a full half-circle at the end edge, matching 28-settings.jpg without slow uneven clips. */
private fun Modifier.flushStartRoundEnd(color: Color): Modifier = drawBehind {
    val endRadius = size.height / 2f
    val rtl = layoutDirection == LayoutDirection.Rtl
    val flatWidth = (size.width - endRadius).coerceAtLeast(0f)
    if (flatWidth > 0f) {
        drawRect(color, Offset(if (rtl) endRadius else 0f, 0f), Size(flatWidth, size.height))
    }
    drawRoundRect(color, Offset.Zero, size, CornerRadius(endRadius))
}

@Composable
private fun dictionarySummaryText(packs: List<DictionaryPackInfo>): String {
    if (packs.isEmpty()) return stringResource(R.string.settings_row_dictionaries_empty)
    val primary = packs.firstOrNull { it.builtIn } ?: packs.first()
    val name = if (primary.builtIn) primary.languageName else primary.displayName
    val countText = entriesText(LocalResources.current, primary.entryCount, SettingsSummaryFormat.formatEntryCount(primary.entryCount))
    return if (packs.size == 1) {
        stringResource(R.string.settings_row_dictionaries_single, name, countText)
    } else {
        stringResource(R.string.settings_row_dictionaries_multi, name, countText, packs.size - 1)
    }
}

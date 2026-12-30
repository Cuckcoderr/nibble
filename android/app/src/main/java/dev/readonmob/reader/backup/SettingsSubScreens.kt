package dev.readonmob.reader.backup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.lookup.AiTarget
import dev.readonmob.reader.lookup.DictionaryEditionFormat
import dev.readonmob.reader.lookup.DictionaryPackInfo
import dev.readonmob.reader.lookup.DictionarySettingsSection
import dev.readonmob.reader.lookup.entriesText
import dev.readonmob.reader.profile.fact
import dev.readonmob.reader.profile.mode
import dev.readonmob.reader.solidRoundEnd
import dev.readonmob.reader.text.besideSideBars
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Small facts on a panel: #5F5F58 in Light (design guide), quiet in Dark and Cream. */
internal val ColorScheme.panelFact: Color
    get() = mode.panelFact

internal fun Modifier.settingsBottomFade(listState: LazyListState, background: Color): Modifier = drawWithCache {
    val depth = minOf(32.dp.toPx(), size.height)
    val top = size.height - depth
    val fade = Brush.verticalGradient(
        listOf(background.copy(alpha = 0f), background),
        startY = top,
        endY = size.height,
    )
    onDrawWithContent {
        drawContent()
        if (listState.canScrollForward) {
            drawRect(fade, topLeft = Offset(0f, top), size = Size(size.width, depth))
        }
    }
}

@Composable
internal fun SettingsChevronBack(
    contentDescription: String,
    onBack: () -> Unit,
    enabled: Boolean = true,
) {
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    ReaderIconButton(
        icon = ReaderIcon.PREVIOUS,
        contentDescription = contentDescription,
        onClick = onBack,
        enabled = enabled,
        modifier = Modifier.besideSideBars().padding(start = 13.dp, top = maxOf(47.dp, statusBar)),
        tint = MaterialTheme.colorScheme.onSurface,
        iconSize = 26.dp,
    )
}

@Composable
internal fun SettingsPageHeading(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = ReaderType.title(fontSize = 30.sp, lineHeight = 36.sp)
            .copy(letterSpacing = (-0.5).sp)
            .fullLines(),
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
internal fun SettingsDictionariesScreen(
    dictionaryPacks: List<DictionaryPackInfo>,
    importing: Boolean,
    statusMessage: String?,
    onBack: () -> Unit,
    onImportClick: () -> Unit,
    onCancelImport: () -> Unit,
    onRemovePack: (DictionaryPackInfo) -> Unit,
    onViewCredits: ((DictionaryPackInfo) -> Unit)?,
    onRepairBuiltIn: (() -> Unit)?,
) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SettingsChevronBack(stringResource(R.string.settings_back_to_settings), onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 9.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "heading") {
                SettingsPageHeading(stringResource(R.string.settings_row_dictionaries))
            }
            item(key = "section") {
                DictionarySettingsSection(
                    dictionaryPacks = dictionaryPacks,
                    importing = importing,
                    statusMessage = statusMessage,
                    onImportClick = onImportClick,
                    onCancelImport = onCancelImport,
                    onRemovePack = onRemovePack,
                    onViewCredits = onViewCredits,
                    onRepairBuiltIn = onRepairBuiltIn,
                )
            }
        }
    }
}

@Composable
internal fun SettingsCreditsScreen(
    dictionaryPacks: List<DictionaryPackInfo>,
    onBack: () -> Unit,
    onOpenFontNotices: () -> Unit,
    onOpenDictionaryCredits: ((DictionaryPackInfo) -> Unit)?,
) {
    val sqlitePacks = if (onOpenDictionaryCredits != null) {
        dictionaryPacks.filter { it.format == DictionaryEditionFormat.SQLITE_INDEX }
    } else {
        emptyList()
    }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SettingsChevronBack(stringResource(R.string.settings_back_to_settings), onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(top = 9.dp, bottom = 32.dp),
        ) {
            item(key = "heading") {
                SettingsPageHeading(
                    text = stringResource(R.string.settings_row_credits),
                    modifier = Modifier.padding(start = 28.dp, end = 28.dp, bottom = 20.dp),
                )
            }
            item(key = "fonts") {
                SettingsLinkRow(
                    title = stringResource(R.string.settings_credits_fonts_title),
                    subtitle = stringResource(R.string.settings_credits_fonts_sub),
                    actionLabel = stringResource(R.string.wheel_open_notices),
                    onClick = onOpenFontNotices,
                )
            }
            items(sqlitePacks, key = { it.editionId.ifBlank { it.language } }) { pack ->
                val provenance = pack.provenance
                val source = if (pack.builtIn) stringResource(R.string.settings_credits_dict_wiktionary)
                else provenance?.sourceName.orEmpty()
                val locale = LocalConfiguration.current.locales[0]
                val date = provenance?.dumpDate?.let { raw ->
                    runCatching { LocalDate.parse(raw).format(DateTimeFormatter.ofPattern("d MMMM uuuu", locale)) }.getOrNull()
                }
                val sourceLine = if (source.isBlank()) null else stringResource(R.string.settings_credits_dict_source, source)
                val dateLine = date?.let { stringResource(R.string.settings_credits_dict_date, it) }
                val entries = entriesText(LocalResources.current, pack.entryCount)
                SettingsLinkRow(
                    title = if (pack.builtIn) stringResource(R.string.settings_credits_dict_title, pack.languageName)
                    else pack.displayName,
                    subtitle = listOfNotNull(
                        sourceLine,
                        dateLine,
                        entries,
                    ).joinToString("\n"),
                    actionLabel = stringResource(R.string.settings_credits_dict_sub),
                    onClick = { onOpenDictionaryCredits?.invoke(pack) },
                )
            }
        }
    }
}

@Composable
internal fun SettingsLinkRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(start = 28.dp, end = 28.dp, top = 6.dp, bottom = 22.dp),
    ) {
        Text(
            text = title,
            style = ReaderType.title(fontSize = 18.sp, lineHeight = 25.sp).fullLines(),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = subtitle,
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
            color = MaterialTheme.colorScheme.fact,
        )
        if (actionLabel != null) {
            Text(
                text = actionLabel,
                style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
internal fun AskAiTargetPanel(
    open: Boolean,
    savedTarget: AiTarget?,
    /** Null while the apps are still being read. Then the panel does not say that there are none. */
    availableTargets: List<AiTarget>?,
    onSelect: (AiTarget) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ReaderPanelHost(
        open = open,
        title = stringResource(R.string.settings_row_ask_ai),
        onClose = onDismiss,
        leftHanded = LocalLeftHanded.current,
        panel = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.settings_row_ask_ai),
                    modifier = Modifier.semantics { heading() },
                    style = ReaderType.title(fontSize = 20.sp, lineHeight = 28.sp).fullLines(),
                    color = colors.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_ai_choose_message),
                    style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                    color = colors.onSurfaceVariant,
                )
                if (availableTargets != null && availableTargets.isEmpty()) {
                    Text(
                        text = stringResource(R.string.ai_no_targets),
                        style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp).fullLines(),
                        color = colors.onSurfaceVariant,
                    )
                } else if (availableTargets != null) {
                    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableTargets.forEach { target ->
                            val active = target == savedTarget
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .then(if (active) Modifier.solidRoundEnd(colors.primary) else Modifier)
                                    .selectable(selected = active, role = Role.RadioButton, onClick = { onSelect(target) })
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    text = target.label,
                                    style = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp).fullLines(),
                                    color = if (active) colors.onPrimary else colors.onSurface,
                                )
                            }
                        }
                    }
                }
                if (savedTarget != null) {
                    WordButton(
                        label = stringResource(R.string.settings_ai_clear_target),
                        onClick = onClear,
                        color = colors.error,
                    )
                }
                WordButton(
                    label = stringResource(R.string.reader_close),
                    onClick = onDismiss,
                    color = colors.onSurfaceVariant,
                )
            }
        },
    ) {
        content()
    }
}

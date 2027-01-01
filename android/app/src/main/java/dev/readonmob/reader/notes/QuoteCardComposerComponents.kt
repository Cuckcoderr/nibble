package dev.readonmob.reader.notes

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalLeftHanded
import kotlin.math.roundToInt
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderMotion
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StatusNoticeBanner
import dev.readonmob.reader.WordButton

internal data class RenderedPreviewFrame(
    val spec: QuoteCardSpec,
    val image: ImageBitmap,
)

@Composable
internal fun QuoteCardActivePreview(
    frame: RenderedPreviewFrame?,
    cardWidth: Dp,
    cardHeight: Dp,
    look: QuoteCardLook,
    swatchIndex: Int,
    isRendering: Boolean,
    reducedMotion: Boolean,
    overrideScale: Float?,
    contentDescription: String,
    customLookActions: List<CustomAccessibilityAction>,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val peekColor = Color(QuoteCardLookPainter.cardPeekBackgroundArgb(look, swatchIndex))
    val shadowPadDp = 48
    val wDp = cardWidth.value.roundToInt().coerceAtLeast(1)
    val hDp = cardHeight.value.roundToInt().coerceAtLeast(1)
    val shadowBitmap = remember(wDp, hDp, dark) { buildCardShadowBitmap(wDp, hDp, shadowPadDp, dark) }

    Box(
        modifier = Modifier
            .size(cardWidth, cardHeight)
            .drawBehind {
                val padPx = shadowPadDp.dp.toPx()
                drawImage(
                    image = shadowBitmap,
                    dstOffset = IntOffset((-padPx).roundToInt(), (-padPx).roundToInt()),
                    dstSize = IntSize((size.width + padPx * 2f).roundToInt(), (size.height + padPx * 2f).roundToInt()),
                )
            }
            .background(peekColor)
            .semantics {
                this.contentDescription = contentDescription
                if (customLookActions.isNotEmpty()) customActions = customLookActions
            },
        contentAlignment = Alignment.Center,
    ) {
        if (frame == null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(color = colors.primary)
                Text(
                    text = stringResource(R.string.quote_card_rendering_preview),
                    style = ReaderType.ui(fontSize = 13.sp, lineHeight = 19.sp),
                    color = colors.onSurfaceVariant,
                )
            }
        } else if (reducedMotion) {
            Image(
                bitmap = frame.image,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            AnimatedContent(
                targetState = frame,
                transitionSpec = {
                    if (initialState.spec == targetState.spec) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        fadeIn(
                            animationSpec = ReaderMotion.tweenSpec(
                                baseMs = QUOTE_CARD_CROSSFADE_MS,
                                easing = ReaderMotion.enterEasing,
                                reducedMotion = false,
                                durationScaleOverride = overrideScale,
                            ),
                        ) togetherWith fadeOut(
                            animationSpec = ReaderMotion.tweenSpec(
                                baseMs = QUOTE_CARD_CROSSFADE_MS,
                                easing = ReaderMotion.exitEasing,
                                reducedMotion = false,
                                durationScaleOverride = overrideScale,
                            ),
                        )
                    }
                },
                contentKey = { it.spec },
                label = "QuoteCardPreviewCrossfade",
            ) { rendered ->
                Image(
                    bitmap = rendered.image,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (isRendering && frame != null) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).size(20.dp),
                strokeWidth = 2.dp,
                color = colors.primary,
            )
        }
    }
}

@Composable
internal fun QuoteSwatchRow(
    look: QuoteCardLook,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val borderColor = if (dark) ReaderTokens.QuoteCards.swatchBorderDark else ReaderTokens.QuoteCards.swatchBorder
    val count = look.swatchCount()

    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .padding(horizontal = 26.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until count) {
            val fill = Color(QuoteCardLookPainter.swatchPreviewArgb(look, i))
            val selected = i == selectedIndex
            val label = quoteSwatchLabel(look, i)
            val touches = remember { MutableInteractionSource() }
            val focused by touches.collectIsFocusedAsState()
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .selectable(
                        selected = selected,
                        interactionSource = touches,
                        indication = null,
                        role = Role.RadioButton,
                        onClick = { onSelect(i) },
                    )
                    .semantics { contentDescription = label }
                    .drawBehind {
                        val swatchSize = 44.dp.toPx()
                        val inset = (size.width - swatchSize) / 2f
                        val small = 4.dp.toPx()
                        val rtl = layoutDirection == LayoutDirection.Rtl
                        fun roundEndPath(pad: Float): Path {
                            val s = swatchSize + pad * 2f
                            val o = inset - pad
                            val r = CornerRadius((s / 2f).coerceAtLeast(small))
                            val sq = CornerRadius((small + pad * 0.4f).coerceAtLeast(small))
                            return Path().apply {
                                addRoundRect(
                                    RoundRect(
                                        left = o,
                                        top = o,
                                        right = o + s,
                                        bottom = o + s,
                                        topLeftCornerRadius = if (rtl) r else sq,
                                        topRightCornerRadius = if (rtl) sq else r,
                                        bottomRightCornerRadius = if (rtl) sq else r,
                                        bottomLeftCornerRadius = if (rtl) r else sq,
                                    ),
                                )
                            }
                        }
                        if (selected || focused) {
                            // 2 dp gap + 2.5 dp blue ring around the swatch, matching round-42-build.py.
                            val ringOffset = 3.25.dp.toPx()
                            drawPath(roundEndPath(ringOffset), colors.primary, style = Stroke(2.5.dp.toPx()))
                        }
                        val swatchPath = roundEndPath(0f)
                        drawPath(swatchPath, fill)
                        if (!selected) {
                            // 1 dp outline outside the swatch shape, matching box-shadow 0 0 0 1px #0002.
                            drawPath(roundEndPath(0.5.dp.toPx()), borderColor, style = Stroke(1.dp.toPx()))
                        }
                    },
            )
        }
    }
}

/**
 * Pre-renders the two-layer CSS card shadow (0 1px 3px #0003, 0 16px 26px -12px #0005) at 1 px = 1 dp
 * on a software Canvas so API 24–37 render identical soft shadows without hardware elevation side bleed.
 */
private fun buildCardShadowBitmap(cardW: Int, cardH: Int, pad: Int, dark: Boolean): ImageBitmap {
    val bmp = Bitmap.createBitmap(cardW + pad * 2, cardH + pad * 2, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    val p = pad.toFloat()
    val w = cardW.toFloat()
    val h = cardH.toFloat()
    if (dark) {
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = ReaderTokens.QuoteCards.CARD_SHADOW_DARK_ARGB
            maskFilter = BlurMaskFilter(12f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawRect(p + 6f, p + 12f, p + w - 6f, p + h + 8f, paint)
    } else {
        // Skia BlurMaskFilter sigma = 0.57735 * radius + 0.5; radius 2.16 -> sigma 1.75, radius 21.65 -> sigma 13.0.
        val deep = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = ReaderTokens.QuoteCards.CARD_SHADOW_DEEP_ARGB
            maskFilter = BlurMaskFilter(21.65f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawRect(p + 12f, p + 16f + 12f, p + w - 12f, p + h + 16f - 12f, deep)
        val tight = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = ReaderTokens.QuoteCards.CARD_SHADOW_TIGHT_ARGB
            maskFilter = BlurMaskFilter(2.16f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawRect(p, p + 1f, p + w, p + h + 1f, tight)
    }
    return bmp.asImageBitmap()
}

@Composable
internal fun QuoteCardStatusSection(
    layoutResult: QuoteCardLayoutResult?,
    currentFormat: QuoteCardFormat,
    shareFeedback: String?,
    onApplyFormat: (QuoteCardFormat) -> Unit,
    onEditExcerpt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (layoutResult) {
        QuoteCardLayoutResult.EmptyExcerpt -> StatusNoticeBanner(
            message = stringResource(R.string.quote_card_empty_reason),
            actionLabel = stringResource(R.string.quote_edit_words),
            onAction = onEditExcerpt,
            modifier = modifier,
        )
        is QuoteCardLayoutResult.Overflow -> {
            val suggested = layoutResult.suggestedFormat
            if (suggested != null) {
                val suggestedLabel = quoteFormatLabel(suggested)
                StatusNoticeBanner(
                    message = stringResource(R.string.quote_card_overflow_with_taller, quoteFormatLabel(currentFormat), suggestedLabel),
                    actionLabel = stringResource(R.string.quote_card_use_taller_format, suggestedLabel),
                    onAction = { onApplyFormat(suggested) },
                    modifier = modifier,
                )
            } else {
                StatusNoticeBanner(
                    message = stringResource(R.string.quote_card_overflow_shorten_only),
                    actionLabel = stringResource(R.string.quote_edit_words),
                    onAction = onEditExcerpt,
                    modifier = modifier,
                )
            }
        }
        else -> {
            if (!shareFeedback.isNullOrBlank()) {
                StatusNoticeBanner(message = shareFeedback, modifier = modifier)
            }
        }
    }
}

/**
 * Bottom panel for "Edit the words". Uses [rememberTextFieldState] so fast typing never loses letters.
 * Also keeps Nibble brand credit accessible without cluttering the main screen.
 */
@Composable
internal fun QuoteEditWordsPanelContent(
    draft: QuoteCardDraftState,
    onApplyExcerpt: (String) -> Unit,
    onToggleBrandCredit: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onCommitChanged: (() -> Unit) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fieldState = rememberTextFieldState(initialText = draft.draftExcerpt)
    val latestApply by androidx.compose.runtime.rememberUpdatedState(onApplyExcerpt)
    val currentText = fieldState.text.toString()
    val canReset = currentText.trim() != draft.originalExcerpt.trim()

    LaunchedEffect(fieldState) {
        onCommitChanged { latestApply(fieldState.text.toString()) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.quote_edit_words),
            modifier = Modifier.semantics { heading() },
            style = ReaderType.title(fontSize = 19.sp, lineHeight = 26.sp).fullLines(),
            color = colors.onSurface,
        )
        Text(
            text = stringResource(R.string.quote_card_edit_excerpt_note),
            style = ReaderType.ui(fontSize = 15.sp, lineHeight = 21.sp).fullLines(),
            color = colors.onSurfaceVariant,
        )
        OutlinedTextField(
            state = fieldState,
            label = { Text(stringResource(R.string.quote_card_edit_excerpt_hint)) },
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 6),
            modifier = Modifier.fillMaxWidth().cursorAboveCorner().askAgainWhenKeyboardRises().testTag(QUOTE_EXCERPT_EDITOR_TAG),
        )
        RowsAboveKeyboard(spacing = 12.dp) {
            if (canReset) {
                WordButton(
                    label = stringResource(R.string.quote_card_reset_excerpt),
                    onClick = { fieldState.setTextAndPlaceCursorAtEnd(draft.originalExcerpt) },
                    color = colors.primary,
                )
            }
            PanelSwitch(
                label = stringResource(R.string.quote_card_include_brand),
                on = draft.includeBrandCredit,
                onChange = onToggleBrandCredit,
            )
            WordButton(
                label = stringResource(R.string.reader_cancel),
                onClick = onCancel,
                // Done stands in the corner on the other side.
                modifier = Modifier.align(if (LocalLeftHanded.current) AbsoluteAlignment.Right else AbsoluteAlignment.Left),
                color = colors.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(if (cornerNeedsItsOwnRow()) CORNER_ROOM else 28.dp))
    }
}

@Composable
internal fun quoteFormatLabel(format: QuoteCardFormat): String = when (format) {
    QuoteCardFormat.PORTRAIT -> stringResource(R.string.quote_shape_tall)
    QuoteCardFormat.SQUARE -> stringResource(R.string.quote_shape_square)
    QuoteCardFormat.STORY -> stringResource(R.string.quote_shape_story)
}

@Composable
internal fun quoteLookLabel(look: QuoteCardLook): String = when (look) {
    QuoteCardLook.CLOTH -> stringResource(R.string.quote_look_cloth)
    QuoteCardLook.BOOK -> stringResource(R.string.quote_look_book)
    QuoteCardLook.MARKED -> stringResource(R.string.quote_look_marked)
}

@Composable
internal fun quoteSwatchLabel(look: QuoteCardLook, index: Int): String = when (look) {
    QuoteCardLook.CLOTH -> stringResource(
        when (look.clampSwatch(index)) {
            0 -> R.string.quote_swatch_terracotta
            1 -> R.string.quote_swatch_navy
            2 -> R.string.quote_swatch_forest
            3 -> R.string.quote_swatch_ochre
            else -> R.string.quote_swatch_plum
        },
    )
    QuoteCardLook.BOOK -> stringResource(
        when (look.clampSwatch(index)) {
            0 -> R.string.quote_swatch_mist
            1 -> R.string.quote_swatch_charcoal
            2 -> R.string.quote_swatch_sand
            else -> R.string.quote_swatch_paper
        },
    )
    QuoteCardLook.MARKED -> stringResource(
        when (look.clampSwatch(index)) {
            0 -> R.string.quote_swatch_honey
            1 -> R.string.quote_swatch_sage
            2 -> R.string.quote_swatch_sky
            3 -> R.string.quote_swatch_rose
            else -> R.string.quote_swatch_lilac
        },
    )
}

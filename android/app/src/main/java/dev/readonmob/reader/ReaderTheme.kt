package dev.readonmob.reader

import android.app.Activity
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.text.besideSideBars
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun readerColorScheme(dark: Boolean): ColorScheme =
    readerColorScheme(AppTheme.fromLegacyDark(dark))

/**
 * The only place that sets Material's theme, so every dialog has the app's colors and Rubik. A plain MaterialTheme
 * outside it shows the phone's own font.
 */
@Composable
internal fun ReaderTheme(
    colorScheme: ColorScheme,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = colorScheme,
        typography = ReaderType.material,
        content = content,
    )
}

@Composable
internal fun ReaderTheme(
    theme: AppTheme,
    content: @Composable () -> Unit,
) = ReaderTheme(readerColorScheme(theme), content)

/** The theme of the whole app, with the look of each book and the hand of the reader. */
@Composable
internal fun ReaderAppTheme(colorScheme: ColorScheme, coverLooks: Map<String, CoverLook>, leftHanded: Boolean, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalCoverLooks provides coverLooks, LocalLeftHanded provides leftHanded) { ReaderTheme(colorScheme, content) }

internal fun AppTheme.tokens(): ReaderTokens.Mode = when (this) {
    AppTheme.LIGHT -> ReaderTokens.Light
    AppTheme.DARK -> ReaderTokens.Dark
    AppTheme.CREAM -> ReaderTokens.Cream
}

private val colorSchemes = ConcurrentHashMap<AppTheme, ColorScheme>()

/** Always the same object for a theme. Compose takes a new one for new colors and then builds every part of the screen again. */
internal fun readerColorScheme(theme: AppTheme): ColorScheme = colorSchemes.getOrPut(theme) { newColorScheme(theme) }

/** Names every role, so no default Material color can appear. The inverse roles carry the colors of the wide dark action. */
private fun newColorScheme(theme: AppTheme): ColorScheme {
    val mode = theme.tokens()
    val base = if (theme.isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = mode.blue,
        onPrimary = mode.onBlue,
        primaryContainer = mode.wheel,
        onPrimaryContainer = mode.ink,
        inversePrimary = mode.onCorner,
        secondary = mode.quiet,
        onSecondary = mode.background,
        secondaryContainer = mode.wheel,
        onSecondaryContainer = mode.ink,
        tertiary = mode.blue,
        onTertiary = mode.onBlue,
        tertiaryContainer = mode.pale,
        onTertiaryContainer = mode.blue,
        background = mode.background,
        onBackground = mode.ink,
        surface = mode.background,
        onSurface = mode.ink,
        surfaceVariant = mode.wheel,
        onSurfaceVariant = mode.quiet,
        surfaceTint = mode.background,
        inverseSurface = mode.corner,
        inverseOnSurface = mode.onCorner,
        error = mode.delete,
        onError = mode.background,
        errorContainer = mode.panel,
        onErrorContainer = mode.delete,
        outline = mode.outline,
        outlineVariant = mode.hairline,
        surfaceBright = mode.background,
        surfaceDim = mode.panel,
        surfaceContainerLowest = mode.background,
        surfaceContainerLow = mode.panel,
        surfaceContainer = mode.panel,
        surfaceContainerHigh = mode.panel,
        surfaceContainerHighest = mode.wheel,
    )
}

internal fun ViewModel.launchSafe(message: String, block: suspend () -> Unit) {
    viewModelScope.launch {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.e("ReadOnMob", message, failure)
        }
    }
}

/** The color behind the three phone buttons in a [FullScreenDialog]. Null in the main window, where Android draws its own strip. */
private val LocalButtonStrip = staticCompositionLocalOf<MutableState<Color>?> { null }

@Composable
internal fun ReaderSystemBars(theme: AppTheme) {
    ReaderSystemBars(dark = theme.isDark)
    // A screen that previews another theme changes the phone's icons, so the strip behind them must follow.
    val strip = LocalButtonStrip.current ?: return
    val page = theme.tokens().background
    DisposableEffect(strip, page) {
        val before = strip.value
        strip.value = page
        onDispose { strip.value = before }
    }
}

@Composable
internal fun ReaderSystemBars(dark: Boolean, darkStatusBackground: Boolean = dark) {
    val view = LocalView.current
    DisposableEffect(view, dark, darkStatusBackground) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val prevStatus = controller?.isAppearanceLightStatusBars
        val prevNav = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = !darkStatusBackground
        controller?.isAppearanceLightNavigationBars = !dark
        onDispose {
            if (controller != null) {
                prevStatus?.let { controller.isAppearanceLightStatusBars = it }
                prevNav?.let { controller.isAppearanceLightNavigationBars = it }
            }
        }
    }
}

/**
 * A screen above the current one. It keeps the phone's clock and icons readable, which a plain dialog does not. Android draws
 * no strip behind the three phone buttons in the window of a dialog, so this does. With gestures the strip has no height.
 */
@Composable
internal fun FullScreenDialog(
    onDismiss: () -> Unit,
    phoneButtons: WindowInsets = WindowInsets.tappableElement,
    content: @Composable () -> Unit,
) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val page = MaterialTheme.colorScheme.background
        ReaderSystemBars(dark = page.luminance() < 0.5f)
        val strip = remember(page) { mutableStateOf(page) }
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalButtonStrip provides strip, content = content)
            Spacer(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsBottomHeight(phoneButtons)
                    .testTag("phone_buttons").drawBehind { drawRect(strip.value) },
            )
        }
    }
}

@Composable
internal fun ReaderUnavailableScreen(onClose: () -> Unit, onReplaceBook: ((Uri) -> Unit)? = null) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) onReplaceBook?.invoke(file)
    }
    BackHandler(onBack = onClose)
    Scaffold(
        topBar = { BookStatusBackBar(onClose) },
    ) { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets).padding(ReaderTokens.Spacing.pageEdge),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text(
                stringResource(R.string.reader_replace_book_message),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (onReplaceBook != null) {
                MainButton(onClick = { picker.launchIfThere(arrayOf("*/*")) }) {
                    Text(stringResource(R.string.books_choose_file))
                }
            }
        }
    }
}

@Composable
internal fun BookStatusBackBar(onBack: () -> Unit) {
    ReaderIconButton(
        ReaderIcon.BACK,
        stringResource(R.string.book_page_back),
        onBack,
        Modifier.besideSideBars().statusBarsPadding().padding(start = 10.dp),
        tint = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
internal fun SectionHeading(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium.copy(lineBreak = LineBreak.Heading),
        color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color,
    )
}

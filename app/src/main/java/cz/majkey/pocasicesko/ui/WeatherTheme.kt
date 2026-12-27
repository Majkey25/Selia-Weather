package cz.majkey.pocasicesko.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Shapes
import androidx.compose.material3.SheetState
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import cz.majkey.pocasicesko.data.WeatherKind

internal data class RenderedAppearance(val palette: WeatherPalette, val colors: ColorScheme, val dark: Boolean)
internal val LocalWeatherAppearance = staticCompositionLocalOf {
    val palette = appearancePalette(AppAppearance.WEATHER, null, true)
    RenderedAppearance(palette, appearanceColors(palette, AppAppearance.WEATHER, true), true)
}

private val LocalTextScale = staticCompositionLocalOf { 1f }

/** Sheets, dialogs and menus open their own window, where Compose falls back to the system text size. */
@Composable
internal fun WithTextScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * LocalTextScale.current), content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeatherSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    properties: ModalBottomSheetProperties = ModalBottomSheetProperties(),
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(onDismissRequest, sheetState = sheetState, properties = properties,
        containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
        DialogSystemBars()
        WithTextScale { content() }
    }
}

@Composable
internal fun WeatherDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    properties: DialogProperties = DialogProperties(),
) {
    AlertDialog(onDismissRequest, confirmButton = { WithTextScale(confirmButton) }, modifier = modifier,
        dismissButton = dismissButton?.let { { WithTextScale(it) } }, icon = icon,
        title = { WithTextScale(title) }, text = { WithTextScale(text) }, properties = properties)
}

@Composable
internal fun DialogSystemBars() {
    val view = LocalView.current
    val lightBars = MaterialTheme.colorScheme.onSurface.luminance() <= 0.5f
    SideEffect {
        (view.parent as? DialogWindowProvider)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
            }
        }
    }
}

internal fun renderedAppearance(context: Context, config: AppearanceConfig, kind: WeatherKind?, isDay: Boolean): RenderedAppearance {
    val settings = config.normalized()
    val dark = settings.isDark(context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    val theme = settings.theme(dark)
    var palette = appearancePalette(theme, kind, isDay, dark, settings.custom)
    val colors = if (theme == AppAppearance.MATERIAL && Build.VERSION.SDK_INT >= 31) {
        (if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).also {
            palette = WeatherPalette(listOf(it.background, it.background))
        }
    } else appearanceColors(palette, theme, dark, settings.custom)
    return RenderedAppearance(palette, colors, colors.onBackground.luminance() > 0.5f)
}

@Composable
fun WeatherTheme(
    config: AppearanceConfig? = null,
    kind: WeatherKind? = null,
    isDay: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val settings = if (config != null) remember(config) { config.normalized() } else AppearanceSettings.load(context)
    val systemDark = isSystemInDarkTheme()
    // A new color scheme never equals the previous one and recomposes the whole app, so keep it until an input changes.
    val rendered = remember(context, settings, systemDark, kind, isDay) {
        renderedAppearance(context, settings.copy(mode = if (settings.isDark(systemDark)) AppearanceMode.DARK else AppearanceMode.LIGHT), kind, isDay)
    }
    val typography = remember(settings.font) { weatherTypography(settings.font) }
    val shapes = remember(settings.cornerRadius) {
        Shapes(large = RoundedCornerShape(settings.cornerRadius.dp), medium = RoundedCornerShape((settings.cornerRadius / 2).dp))
    }
    val density = LocalDensity.current
    SideEffect {
        context.findActivity()?.let { activity ->
            WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
                isAppearanceLightStatusBars = !rendered.dark
                isAppearanceLightNavigationBars = !rendered.dark
            }
        }
    }
    CompositionLocalProvider(LocalWeatherAppearance provides rendered, LocalTextScale provides settings.textScale,
        LocalDensity provides Density(density.density, density.fontScale * settings.textScale)) {
        MaterialTheme(colorScheme = rendered.colors, typography = typography, shapes = shapes, content = content)
    }
}

private fun weatherTypography(font: AppearanceFont): Typography {
    val family = when (font) {
        AppearanceFont.SYSTEM -> FontFamily.SansSerif
        AppearanceFont.SERIF -> FontFamily.Serif
        AppearanceFont.MONOSPACE -> FontFamily.Monospace
    }
    return Typography().let { base -> base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = family), displayMedium = base.displayMedium.copy(fontFamily = family),
        displaySmall = base.displaySmall.copy(fontFamily = family), headlineLarge = base.headlineLarge.copy(fontFamily = family),
        headlineMedium = base.headlineMedium.copy(fontFamily = family), headlineSmall = base.headlineSmall.copy(fontFamily = family),
        titleLarge = base.titleLarge.copy(fontFamily = family), titleMedium = base.titleMedium.copy(fontFamily = family),
        titleSmall = base.titleSmall.copy(fontFamily = family), bodyLarge = base.bodyLarge.copy(fontFamily = family),
        bodyMedium = base.bodyMedium.copy(fontFamily = family), bodySmall = base.bodySmall.copy(fontFamily = family),
        labelLarge = base.labelLarge.copy(fontFamily = family), labelMedium = base.labelMedium.copy(fontFamily = family),
        labelSmall = base.labelSmall.copy(fontFamily = family)) }
}

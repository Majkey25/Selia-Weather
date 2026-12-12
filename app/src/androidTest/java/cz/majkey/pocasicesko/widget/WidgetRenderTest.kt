package cz.majkey.pocasicesko.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextClock
import android.widget.TextView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.content.FileProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.WeatherRepository
import cz.majkey.pocasicesko.data.CzechLocation
import cz.majkey.pocasicesko.data.WeatherParser
import cz.majkey.pocasicesko.data.WeatherParserAndroidTest
import cz.majkey.pocasicesko.data.WeatherSnapshot
import cz.majkey.pocasicesko.ui.WeatherTheme
import cz.majkey.pocasicesko.ui.AppAppearance
import cz.majkey.pocasicesko.ui.AppearanceConfig
import cz.majkey.pocasicesko.ui.AppearanceMode
import cz.majkey.pocasicesko.ui.AppearanceSettings
import cz.majkey.pocasicesko.ui.labelResource
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

class WidgetRenderTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context by lazy {
        FixtureContext(instrumentation.targetContext.createConfigurationContext(
            Configuration(instrumentation.targetContext.resources.configuration).apply { setLocale(Locale.ENGLISH) },
        ))
    }

    @Before
    fun seedIsolatedWeather() {
        assertTrue(context.getSharedPreferences(WeatherRepository.PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
            .clear()
            .putString(WeatherRepository.KEY_WIDGET_CITY, "Prague")
            .putString(WeatherRepository.KEY_WIDGET_KIND, "PARTLY_CLOUDY")
            .putString(WeatherRepository.KEY_WIDGET_CONDITION_KEY, "PARTLY_CLOUDY")
            .putBoolean(WeatherRepository.KEY_WIDGET_IS_DAY, true)
            .putFloat(WeatherRepository.KEY_WIDGET_TEMPERATURE, 22f)
            .putFloat(WeatherRepository.KEY_WIDGET_HIGH, 24f)
            .putFloat(WeatherRepository.KEY_WIDGET_LOW, 14f)
            .putString(WeatherRepository.KEY_WIDGET_HOURLY_TIMES, "11:00|12:00|13:00")
            .putString(WeatherRepository.KEY_WIDGET_HOURLY_TEMPERATURES, "22|23|24")
            .putInt(WeatherRepository.KEY_WIDGET_PRECIPITATION_PROBABILITY, 10)
            .putFloat(WeatherRepository.KEY_WIDGET_WIND_SPEED, 12f)
            .putInt(WeatherRepository.KEY_WIDGET_HUMIDITY, 65)
            .putLong(WeatherRepository.KEY_WIDGET_UPDATED_AT, 1790236800000L)
            .commit())
    }

    @After
    fun removeFixturePreferences() {
        context.getSharedPreferences(WeatherRepository.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun widgetKeepsTheSunYellowAndUsesTheConfiguredColorForCloudsAndRain() {
        val settings = WidgetSettings()
        assertTrue(WeatherWidgetProvider.saveSettings(context, 41, settings))
        val yellow = Color.rgb(255, 211, 79)
        for (code in listOf(0, 1, 2, 3, 61, 71)) {
            val condition = cz.majkey.pocasicesko.data.conditionFor(code)
            assertTrue(context.getSharedPreferences(WeatherRepository.PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
                .putString(WeatherRepository.KEY_WIDGET_KIND, condition.kind.name)
                .putString(WeatherRepository.KEY_WIDGET_CONDITION_KEY, condition.key.name)
                .putInt(WeatherRepository.KEY_WIDGET_WEATHER_CODE, code).commit())
            instrumentation.runOnMainSync {
                val widget = render(41, 352, 174)
                val cloud = widget.findViewById<TextView>(R.id.widget_temperature).currentTextColor
                val icon = widget.findViewById<ImageView>(R.id.widget_icon)
                val image = Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888)
                icon.draw(Canvas(image))
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                assertEquals("Sun for weather code $code", code in 0..2, yellow in pixels)
                assertEquals("Cloud for weather code $code", code != 0, cloud in pixels)
            }
        }
    }

    @Test
    fun precipitationCodesRenderDistinctWidgetIconsAndIntensityLabels() {
        assertTrue(WeatherWidgetProvider.saveSettings(context, 41, WidgetSettings()))
        val images = mutableListOf<Bitmap>()
        for (code in listOf(51, 61, 63, 65, 71, 73, 75)) {
            val condition = cz.majkey.pocasicesko.data.conditionFor(code)
            assertTrue(context.getSharedPreferences(WeatherRepository.PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
                .putString(WeatherRepository.KEY_WIDGET_KIND, condition.kind.name)
                .putString(WeatherRepository.KEY_WIDGET_CONDITION_KEY, condition.key.name)
                .putInt(WeatherRepository.KEY_WIDGET_WEATHER_CODE, code).commit())
            instrumentation.runOnMainSync {
                val widget = render(41, 352, 174)
                assertEquals(context.getString(condition.labelResource()),
                    widget.findViewById<TextView>(R.id.widget_condition).text.toString())
                val icon = widget.findViewById<ImageView>(R.id.widget_icon)
                val image = Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888)
                icon.draw(Canvas(image))
                images.forEach { previous -> assertTrue("Widget precipitation icons render identically", !image.sameAs(previous)) }
                images.add(image)
            }
        }
    }

    @Test
    fun persistedWidgetRainUsesTheExactIntervalContainingNow() {
        val location = CzechLocation("Prague", "Prague", 50.0755, 14.4378)
        val repository = WeatherRepository(context)
        val persist = WeatherRepository::class.java.getDeclaredMethod(
            "persist", CzechLocation::class.java, String::class.java, WeatherSnapshot::class.java,
        ).apply { isAccessible = true }
        val past = "2026-10-14T10:00" to 0
        val containing = "2026-10-14T11:00" to 80
        val later = "2026-10-14T12:00" to 10
        val midnight = "2026-10-15T00:00" to 60
        val cases = listOf(
            Triple("2026-10-14T10:00", listOf(past, containing, later), 80),
            Triple("2026-10-14T10:45", listOf(past, containing, later), 80),
            Triple("2026-10-14T10:59:59", listOf(later, containing, past), 80),
            Triple("2026-10-14T10:45", listOf(past, later), -1),
            Triple("2026-10-14T10:45", listOf(past, containing.first to null), -1),
            Triple("2026-10-14T10:45", listOf(past, containing, "2026-10-14T11:00:00" to 80), -1),
            Triple("2026-10-14T23:45", listOf(midnight, later), -1),
            Triple("2026-10-14T23:45", listOf(midnight, later, "2026-10-14T23:00" to 0), 60),
        )
        assertTrue(WeatherWidgetProvider.saveSettings(context, 41, WidgetSettings(showPrecipitation = true)))
        for ((time, hours, expected) in cases) {
            val root = JSONObject(WeatherParserAndroidTest.FORECAST.replace("2026-10-13", time.take(10)))
            root.getJSONObject("current").put("time", time)
            val hourly = root.getJSONObject("hourly")
            for (key in hourly.keys().asSequence().toList()) {
                val value = hourly.getJSONArray(key).get(0)
                hourly.put(key, JSONArray(hours.map { (timestamp, probability) ->
                    when (key) {
                        "time" -> timestamp
                        "precipitation_probability" -> probability ?: JSONObject.NULL
                        else -> value
                    }
                }))
            }
            val json = root.toString()
            persist.invoke(repository, location, json, WeatherParser.parseForecast(json, System.currentTimeMillis()))
            val stored = context.getSharedPreferences(WeatherRepository.PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getInt(WeatherRepository.KEY_WIDGET_PRECIPITATION_PROBABILITY, -1)
            assertEquals(time, expected, stored)
            instrumentation.runOnMainSync {
                val widget = render(41, 352, 174)
                val label = if (expected < 0) "--" else "${context.getString(R.string.precipitation)} $expected%"
                assertEquals(time, label, widget.findViewById<TextView>(R.id.widget_precipitation).text.toString())
            }
        }
    }

    @Test
    fun nativeWidgetsFitAfterResizeAndKeepIndependentStyles() {
        instrumentation.runOnMainSync {
            val defaults = WidgetSettings()
            val custom = defaults.copy(backgroundMode = WidgetBackgroundMode.LIGHT, fontStyle = WidgetFontStyle.ROUNDED,
                alignment = WidgetAlignment.RIGHT, corners = WidgetCorners.SOFT, showClock = false, showDate = false)
            assertTrue(WeatherWidgetProvider.saveSettings(context, 41, defaults))
            assertTrue(WeatherWidgetProvider.saveSettings(context, 42, custom))
            for ((width, height) in listOf(110 to 40, 152 to 64, 250 to 112, 168 to 184, 352 to 174)) {
                val widget = render(41, width, height)
                assertTemperatureFits(widget)
                save(widget, "widget-${width}x$height.png")
            }
            val tall = render(41, 168, 184)
            val temperature = tall.findViewById<TextView>(R.id.widget_temperature)
            assertTrue("Narrow widget temperature must stay prominent", temperature.textSize >=
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 24f, context.resources.displayMetrics))
            val condition = tall.findViewById<TextView>(R.id.widget_condition)
            assertTrue("Weather details must sit below the temperature", bounds(tall, condition).top >= bounds(tall, temperature).bottom)
            val light = render(42, 168, 184)
            assertEquals(Color.BLACK, light.findViewById<TextView>(R.id.widget_temperature).currentTextColor)
            assertEquals(View.GONE, light.findViewById<View>(R.id.widget_clock).visibility)
            assertEquals(defaults, WeatherWidgetProvider.loadSettings(context, 41))
            assertEquals(custom, WeatherWidgetProvider.loadSettings(context, 42))
            save(light, "widget-light-168x184.png")
        }
    }

    @Test
    fun preciseRainLabelsFitNativeWidgetInEverySupportedLanguage() {
        assertTrue(WeatherWidgetProvider.saveSettings(context, 41, WidgetSettings()))
        for (language in listOf("en", "cs", "de", "es", "fr")) {
            val localized = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(language))
            })
            for ((code, label) in listOf(57 to R.string.condition_dense_freezing_drizzle,
                61 to R.string.condition_light_rain, 65 to R.string.condition_heavy_rain,
                67 to R.string.condition_heavy_freezing_rain, 81 to R.string.condition_moderate_showers,
                83 to R.string.condition_light_rain_snow_showers, 84 to R.string.condition_rain_snow_showers)) {
                val weather = cz.majkey.pocasicesko.data.conditionFor(code)
                assertTrue(context.getSharedPreferences(WeatherRepository.PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
                    .putString(WeatherRepository.KEY_WIDGET_KIND, weather.kind.name)
                    .putString(WeatherRepository.KEY_WIDGET_CONDITION_KEY, weather.key.name)
                    .putInt(WeatherRepository.KEY_WIDGET_WEATHER_CODE, code).commit())
                instrumentation.runOnMainSync {
                    val widget = render(41, 352, 174, localized)
                    val condition = widget.findViewById<TextView>(R.id.widget_condition)
                    assertEquals("$language code=$code", localized.getString(label), condition.text.toString())
                    assertEquals(View.VISIBLE, condition.visibility)
                    for (line in 0 until condition.layout.lineCount) {
                        assertEquals("$language code=$code", 0, condition.layout.getEllipsisCount(line))
                        assertTrue(condition.layout.getLineBottom(line) <= condition.height)
                    }
                }
            }
        }
    }

    @Test
    fun largeTextAndLongTemperatureRemainInsideNativeWidget() {
        val largeContext = FixtureContext(context.baseContext.createConfigurationContext(
            Configuration(context.resources.configuration).apply { fontScale = 1.6f },
        ))
        assertTrue(WeatherWidgetProvider.saveSettings(context, 41, WidgetSettings(textScale = 140,
            customLabel = "Weather at home", showPrecipitation = true, showWind = true, showHumidity = true)))
        context.getSharedPreferences(WeatherRepository.PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
            .putFloat(WeatherRepository.KEY_WIDGET_TEMPERATURE, -123f).commit()
        instrumentation.runOnMainSync {
            for ((width, height) in listOf(110 to 40, 168 to 184, 352 to 174, 352 to 300)) {
                assertTemperatureFits(render(41, width, height, largeContext))
            }
        }
    }

    @Test
    fun shortHeaderFitsIconAndClockBeforeKeepingThemVisible() {
        val settings = WidgetSettings(showLocation = false, showCondition = false, showRange = false,
            showHourly = false, dateFormat = WidgetDateFormat.NUMERIC)
        instrumentation.runOnMainSync {
            for ((showClock, showTemperature) in listOf(false to true, true to true, true to false)) {
                assertTrue(WeatherWidgetProvider.saveSettings(context, 41,
                    settings.copy(showClock = showClock, showTemperature = showTemperature)))
                val widget = render(41, 352, 40)
                if (showTemperature) assertTemperatureFits(widget)
                else assertEquals(View.GONE, widget.findViewById<View>(R.id.widget_temperature).visibility)
                for (id in listOf(R.id.widget_icon, R.id.widget_clock, R.id.widget_date)) {
                    val child = widget.findViewById<View>(id)
                    if (child.visibility == View.VISIBLE) {
                        val header = if (id == R.id.widget_icon) child.parent as ViewGroup
                            else child.parent.parent as ViewGroup
                        val rect = bounds(header, child)
                        assertTrue("Header clips ${context.resources.getResourceEntryName(id)}: $rect in ${header.width}x${header.height}",
                            rect.top >= 0 && rect.bottom <= header.height)
                    }
                }
            }
        }
    }

    @Test
    fun disablingAutomaticAppStyleColorsKeepsTheLightPreviewColors() {
        AppearanceSettings.save(context, AppearanceConfig(mode = AppearanceMode.LIGHT, lightTheme = AppAppearance.MINIMAL))
        var expectedPrimary = 0
        var expectedSecondary = 0
        instrumentation.runOnMainSync {
            val widget = render(41, 352, 174)
            expectedPrimary = widget.findViewById<TextView>(R.id.widget_temperature).currentTextColor
            expectedSecondary = widget.findViewById<TextView>(R.id.widget_city).currentTextColor
        }
        var applied: WidgetSettings? = null
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                WeatherTheme { WidgetEditorScreen(WidgetSettings(), null, {}, {}, { applied = it }) }
            }
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(context.getString(R.string.widget_automatic_text_colors)))
        compose.onNodeWithText(context.getString(R.string.widget_automatic_text_colors))
            .performScrollTo().performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.widget_apply)).performTouchInput { click() }
        val saved = requireNotNull(applied)
        assertEquals(false, saved.automaticTextColors)
        assertEquals(expectedPrimary, Color.parseColor(saved.primaryColor))
        assertEquals(expectedSecondary, Color.parseColor(saved.secondaryColor))
    }

    @Test
    fun enablingAutomaticColorsAllowsApplyAfterAnInvalidManualHex() {
        var applied: WidgetSettings? = null
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                WeatherTheme {
                    WidgetEditorScreen(WidgetSettings(backgroundMode = WidgetBackgroundMode.LIGHT,
                        automaticTextColors = false), null, {}, {}, { applied = it })
                }
            }
        }
        val primaryLabel = context.getString(R.string.widget_color_primary)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(primaryLabel))
        compose.onNodeWithText(primaryLabel).performScrollTo().performTextReplacement("#12")
        compose.onNodeWithText(context.getString(R.string.widget_apply)).assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.widget_automatic_text_colors))
            .performScrollTo().performTouchInput { click() }
        compose.onNodeWithText(primaryLabel).performScrollTo().assertTextContains("#FF000000")
        compose.onNodeWithText(context.getString(R.string.widget_color_secondary))
            .performScrollTo().assertTextContains("#CC000000")
        compose.onNodeWithText(context.getString(R.string.widget_apply)).assertIsEnabled()
            .performTouchInput { click() }
        assertEquals(true, requireNotNull(applied).automaticTextColors)
    }

    @Test
    fun customImagesDecodeNormallyAndOversizedSourcesFallBackWithoutChangingSettings() {
        val directory = File(context.cacheDir, "history_exports").apply { mkdirs() }
        val file = File.createTempFile("widget-background-test-", ".png", directory)
        try {
            val bitmap = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
            try {
                file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            val settings = WidgetSettings(backgroundMode = WidgetBackgroundMode.CUSTOM_IMAGE, imageUri = uri.toString(),
                backgroundStart = "#0000FF", backgroundEnd = "#0000FF", corners = WidgetCorners.SQUARE)
            assertTrue(WeatherWidgetProvider.saveSettings(context, 41, settings))
            instrumentation.runOnMainSync {
                val image = render(41, 352, 174).findViewById<ImageView>(R.id.widget_background_image)
                val rendered = (image.drawable as BitmapDrawable).bitmap
                assertTrue("Valid custom image must render", Color.red(rendered.getPixel(rendered.width / 2, rendered.height / 2)) > 100)
            }
            RandomAccessFile(file, "rw").use { it.setLength(WidgetBackground.MAX_IMAGE_BYTES.toLong() + 1) }
            instrumentation.runOnMainSync {
                val image = render(41, 352, 174).findViewById<ImageView>(R.id.widget_background_image)
                val rendered = (image.drawable as BitmapDrawable).bitmap
                assertEquals("Oversized source must use the configured fallback", Color.BLUE,
                    rendered.getPixel(rendered.width / 2, rendered.height / 2))
            }
            assertEquals(settings, WeatherWidgetProvider.loadSettings(context, 41))
        } finally {
            assertTrue(file.delete())
        }
    }

    @Test
    fun captureEditorUsingDemoWeatherOnly() {
        var applied: WidgetSettings? = null
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                WeatherTheme { WidgetEditorScreen(WidgetSettings(), null, {}, {}, { applied = it }) }
            }
        }
        compose.waitForIdle()
        saveBitmap(compose.onRoot().captureToImage().asAndroidBitmap(), "widget-editor.png")
        compose.onNodeWithText(context.getString(R.string.widget_preset_minimal)).performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.widget_apply)).performTouchInput { click() }
        assertEquals(WidgetBackgroundMode.TRANSPARENT, applied?.backgroundMode)
        assertEquals(false, applied?.showIcon)
    }

    @Test
    fun captureCzechEditorUsingDemoWeatherOnly() {
        val localized = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("cs"))
        })
        context.getSharedPreferences(WeatherRepository.PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
            .putString(WeatherRepository.KEY_WIDGET_CITY, "Praha").commit()
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration) {
                WeatherTheme { WidgetEditorScreen(WidgetSettings(), null, {}, {}, {}) }
            }
        }
        compose.waitForIdle()
        saveBitmap(compose.onRoot().captureToImage().asAndroidBitmap(), "widget-editor-cs.png")
    }

    private fun render(id: Int, widthDp: Int, heightDp: Int, renderContext: Context = context): FrameLayout {
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, widthDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, heightDp)
        }
        val frame = FrameLayout(renderContext).apply { setBackgroundColor(Color.rgb(23, 32, 43)) }
        val views = WeatherWidgetProvider.createViews(renderContext, id, options)
        frame.addView(views.apply(renderContext, frame), FrameLayout.LayoutParams(-1, -1))
        frame.findViewById<TextClock>(R.id.widget_clock).text = "10:08"
        frame.findViewById<TextView>(R.id.widget_date).text = "9/24/26"
        val density = renderContext.resources.displayMetrics.density
        val width = (widthDp * density).roundToInt()
        val height = (heightDp * density).roundToInt()
        frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, width, height)
        return frame
    }

    private fun assertTemperatureFits(widget: FrameLayout) {
        val temperature = widget.findViewById<TextView>(R.id.widget_temperature)
        assertEquals(View.VISIBLE, temperature.visibility)
        assertEquals(1, temperature.layout.lineCount)
        assertTrue("Temperature clipped horizontally", temperature.layout.getLineWidth(0) <= temperature.width)
        assertTrue("Temperature clipped vertically", temperature.layout.getLineBottom(0) <= temperature.height)
        val rect = bounds(widget, temperature)
        assertTrue("Temperature leaves widget bounds: $rect in ${widget.width}x${widget.height}",
            rect.left >= 0 && rect.top >= 0 && rect.right <= widget.width && rect.bottom <= widget.height)
    }

    private fun bounds(parent: ViewGroup, child: View): Rect = Rect(0, 0, child.width, child.height).apply {
        parent.offsetDescendantRectToMyCoords(child, this)
    }

    private fun save(view: View, name: String) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        saveBitmap(bitmap, name)
        bitmap.recycle()
    }

    private fun saveBitmap(bitmap: Bitmap, name: String) {
        val directory = requireNotNull(context.getExternalFilesDir("widget-captures"))
        File(directory, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private class FixtureContext(base: Context) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String, mode: Int) =
            super.getSharedPreferences("widget_render_test_$name", mode)

        override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
            FixtureContext(super.createConfigurationContext(overrideConfiguration))
    }
}

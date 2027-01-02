package cz.majkey.pocasicesko.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.CzechLocation
import cz.majkey.pocasicesko.data.CurrentWeather
import cz.majkey.pocasicesko.data.DailyPrecipitation
import cz.majkey.pocasicesko.data.DailyWeather
import cz.majkey.pocasicesko.data.HistoryArchive
import cz.majkey.pocasicesko.data.HourlyWeather
import cz.majkey.pocasicesko.data.isPrecipitationCode
import cz.majkey.pocasicesko.data.WeatherCondition
import cz.majkey.pocasicesko.data.WeatherKind
import cz.majkey.pocasicesko.data.WeatherSnapshot
import cz.majkey.pocasicesko.data.WeatherWarningsResult
import cz.majkey.pocasicesko.data.TemperatureOutlookPoint
import cz.majkey.pocasicesko.data.TemperatureOutlookRange
import cz.majkey.pocasicesko.data.ForecastConfidence
import cz.majkey.pocasicesko.data.confidenceTimeKey
import cz.majkey.pocasicesko.data.dailyForecastConfidence
import cz.majkey.pocasicesko.data.forecastHoursByDate
import cz.majkey.pocasicesko.data.hourlyForecastConfidence
import cz.majkey.pocasicesko.data.hourlyPrecipitationByStart
import cz.majkey.pocasicesko.data.conditionFor
import cz.majkey.pocasicesko.data.skyConditionTime
import cz.majkey.pocasicesko.units.MeasurementSystem
import cz.majkey.pocasicesko.units.WeatherUnitFormatter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val HOURLY_OUTLOOK_COUNT = 24

@Composable
internal fun rememberForecastLocalTime(timezone: String, utcOffsetSeconds: Int?): LocalDateTime? {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val instant by produceState(initialValue = Instant.now(), key1 = timezone, key2 = utcOffsetSeconds, key3 = active) {
        while (active && isActive) {
            val now = Instant.now()
            value = now
            delay(60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
        }
    }
    return forecastLocalTime(instant, timezone, utcOffsetSeconds)
}

internal fun forecastLocalTime(instant: Instant, timezone: String, utcOffsetSeconds: Int?): LocalDateTime? {
    val offset = utcOffsetSeconds?.takeIf { it in -64_800..64_800 }?.let(ZoneOffset::ofTotalSeconds)
    val zone = offset ?: runCatching { ZoneId.of(timezone) }.getOrNull() ?: return null
    return LocalDateTime.ofInstant(instant, zone)
}

internal fun isCurrentForecastHour(time: String, localNow: LocalDateTime?): Boolean =
    localNow != null && runCatching { LocalDateTime.parse(time).truncatedTo(ChronoUnit.HOURS) }.getOrNull() ==
        localNow.truncatedTo(ChronoUnit.HOURS)

internal fun forecastStartIndex(days: List<DailyWeather>, currentDate: String?): Int =
    if (currentDate == null) 0 else days.indexOfFirst { it.date >= currentDate }.coerceAtLeast(0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForecastScreen(
    snapshot: WeatherSnapshot,
    location: CzechLocation,
    padding: PaddingValues,
    fromCache: Boolean,
    refreshing: Boolean,
    refreshError: String?,
    measurementSystem: MeasurementSystem,
    loadHistory: suspend (CzechLocation) -> HistoryArchive,
    loadTemperatureOutlook: suspend (CzechLocation, TemperatureOutlookRange, YearMonth) -> List<TemperatureOutlookPoint>,
    onSearch: () -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    warnings: WeatherWarningsResult?,
    onWarnings: () -> Unit,
    locationStatus: String? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    val units = remember(measurementSystem, locale) { WeatherUnitFormatter(measurementSystem, locale) }
    val localNow = rememberForecastLocalTime(snapshot.timezone, snapshot.utcOffsetSeconds)
    val currentDate = localNow?.toLocalDate()?.toString()
    val currentDayIndex = forecastStartIndex(snapshot.daily, currentDate)
    val precipitationByStart = snapshot.precipitationByStart
    val forecastDays = remember(snapshot.daily, currentDayIndex) { snapshot.daily.drop(currentDayIndex).take(14) }
    val hoursByDate = remember(snapshot.hourly) { forecastHoursByDate(snapshot.hourly) }
    val fetchedAge = System.currentTimeMillis() - snapshot.updatedAtEpochMillis
    // Keep the current ratings visible while the next set is computed off the main thread.
    val dailyConfidence by produceState(emptyMap<String, ForecastConfidence>(), snapshot, confidenceTimeKey(localNow, fetchedAge)) {
        value = withContext(Dispatchers.Default) {
            forecastDays.associate { it.date to dailyForecastConfidence(it.date, hoursByDate[it.date].orEmpty(), precipitationByStart, localNow, fetchedAge,
                snapshot.current, snapshot.calculation?.currentSkyModelId, snapshot.utcOffsetSeconds) }
        }
    }
    var selectedDayIndex by rememberSaveable(location.latitude, location.longitude) { mutableStateOf<Int?>(null) }
    var selectedHourKey by rememberSaveable(location.latitude, location.longitude) { mutableStateOf<String?>(null) }
    var openDetail by rememberSaveable(location.latitude, location.longitude) { mutableStateOf<WeatherDetail?>(null) }
    val aiQuestion = rememberSaveable(location.latitude, location.longitude) { mutableStateOf("") }
    var showOutlook by rememberSaveable(location.latitude, location.longitude) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            item {
                LocationHeader(
                    location = location,
                    refreshing = refreshing,
                    cachedAt = if (fromCache || refreshError != null) {
                        formatUpdatedAt(snapshot.updatedAtEpochMillis, locale, snapshot.timezone, snapshot.utcOffsetSeconds)
                    } else null,
                    onSearch = onSearch,
                    onRefresh = onRefresh,
                    onSettings = onSettings,
                    locationStatus = locationStatus,
                )
                WeatherHero(snapshot = snapshot, units = units, localNow = localNow)
            }
            item {
                HourlyGraphPanel(snapshot = snapshot, units = units, localNow = localNow, precipitationByStart = precipitationByStart,
                    fetchedAgeMillis = fetchedAge,
                    onHourClick = { key ->
                        snapshot.daily.indexOfFirst { it.date == key.take(10) }.takeIf { it >= 0 }?.let {
                            selectedHourKey = key
                            selectedDayIndex = it
                        }
                    })
            }
            item {
                DailyForecastPanel(
                    days = forecastDays,
                    units = units,
                    currentDate = currentDate,
                    onDayClick = { selectedHourKey = null; selectedDayIndex = currentDayIndex + it },
                    confidenceByDay = dailyConfidence,
                )
            }
            item {
                CurrentMetrics(snapshot = snapshot, units = units, localNow = localNow)
            }
            item {
                WeatherPanel {
                    Column {
                        WeatherDetailAction(R.string.temperature_outlook, Icons.AutoMirrored.Rounded.ShowChart) {
                            showOutlook = true
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        WeatherDetailAction { openDetail = WeatherDetail.CONDITIONS }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        WarningsAction(warnings, onWarnings)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        WeatherDetailAction(label = R.string.history_title) { openDetail = WeatherDetail.HISTORY }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        WeatherDetailAction(R.string.home_ask_ai, ImageVector.vectorResource(R.drawable.ic_ai)) {
                            openDetail = WeatherDetail.ASK_AI
                        }
                    }
                }
            }
        }
    }
    selectedDayIndex?.let { initialPage ->
        DayDetailSheet(
            days = snapshot.daily,
            hourly = snapshot.hourly,
            initialPage = initialPage,
            localNow = localNow,
            units = units,
            onDismiss = { selectedDayIndex = null },
            updatedAtEpochMillis = snapshot.updatedAtEpochMillis,
            initialHourKey = selectedHourKey,
            current = snapshot.current,
            currentSkyModelId = snapshot.calculation?.currentSkyModelId,
            utcOffsetSeconds = snapshot.utcOffsetSeconds,
            confidenceByDay = dailyConfidence,
            precipitationByStart = precipitationByStart,
            fetchedAgeMillis = fetchedAge,
        )
    }
    openDetail?.let { detail ->
        WeatherDetailSheet(
            snapshot = snapshot,
            location = location,
            units = units,
            loadHistory = loadHistory,
            detail = detail,
            currentTime = localNow,
            question = aiQuestion,
            onDismiss = { openDetail = null },
        )
    }
    if (showOutlook) {
        val date = localNow?.toLocalDate()
            ?: snapshot.daily.getOrNull(currentDayIndex)?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: LocalDate.now(ZoneOffset.UTC)
        TemperatureOutlookSheet(location, YearMonth.from(date), units, loadTemperatureOutlook,
            onDismiss = { showOutlook = false })
    }
}

@Composable
private fun WeatherDetailAction(
    label: Int = R.string.open_weather_details,
    icon: ImageVector = if (label == R.string.history_title) Icons.Rounded.History else Icons.Rounded.Info,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        color = Color.Transparent,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon,
                contentDescription = null, modifier = Modifier.padding(end = 12.dp).size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                stringResource(label),
                modifier = Modifier.weight(1f),
                fontWeight = FontWeight.Medium,
            )
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LocationHeader(
    location: CzechLocation,
    refreshing: Boolean,
    cachedAt: String?,
    onSearch: () -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    locationStatus: String? = null,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onSettings,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.open_settings))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Surface(
                    onClick = onSearch,
                    modifier = Modifier.widthIn(max = 240.dp).heightIn(min = 48.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = location.name,
                            modifier = Modifier.weight(1f, fill = false),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
            }
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.size(48.dp),
            ) {
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.refresh_forecast))
                }
            }
        }
        Text(
            text = locationStatus ?: location.localizedRegion(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
        if (cachedAt != null) {
            Text(
                text = stringResource(R.string.cached_data, cachedAt),
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
internal fun WeatherHero(snapshot: WeatherSnapshot, units: WeatherUnitFormatter, localNow: LocalDateTime?) {
    val condition = conditionFor(snapshot.current.weatherCode, snapshot.current.isDay)
    val conditionLabel = stringResource(condition.labelResource())
    val today = snapshot.daily.firstOrNull { it.date == localNow?.toLocalDate()?.toString() }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val temperature = units.temperature(snapshot.current.temperature)
            val style = MaterialTheme.typography.displayLarge.copy(fontSize = 88.sp,
                lineHeight = 96.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-3).sp)
            val measuredWidth = rememberTextMeasurer().measure(temperature, style, softWrap = false).size.width
            val scale = (with(LocalDensity.current) { maxWidth.toPx() } / measuredWidth.coerceAtLeast(1)).coerceAtMost(1f)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                itemVerticalAlignment = Alignment.CenterVertically) {
                WeatherIcon(kind = condition.kind, conditionKey = condition.key, weatherCode = condition.weatherCode,
                    isDay = snapshot.current.isDay, contentDescription = null, modifier = Modifier.size(72.dp))
                Text(temperature, style = style.copy(fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale),
                    maxLines = 1)
            }
        }
        Text(conditionLabel, fontSize = 18.sp, fontWeight = FontWeight.Normal, textAlign = TextAlign.Center)
        if (!isCurrentForecastHour(snapshot.current.time, localNow)) {
            Text(snapshot.current.time.replace('T', ' '), fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            if (today != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(Icons.Rounded.ArrowDownward, stringResource(R.string.history_temperature_minimum),
                        Modifier.size(16.dp), tint = muted)
                    Text(units.temperature(today.temperatureMin), color = muted, fontSize = 14.sp)
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.history_temperature_maximum),
                        Modifier.size(16.dp), tint = muted)
                    Text(units.temperature(today.temperatureMax), color = muted, fontSize = 14.sp)
                }
            } else {
                Text(stringResource(R.string.unavailable), color = muted, fontSize = 14.sp)
            }
            Text(stringResource(R.string.feels_like_temperature, units.temperature(snapshot.current.feelsLike)),
                color = muted, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
        val wind = units.windSpeed(snapshot.current.windSpeed)
        val gusts = snapshot.current.displayWindGusts?.let(units::windSpeed)
        Text(
            text = if (gusts != null) stringResource(R.string.daily_wind_and_gusts, wind, gusts)
                else "${stringResource(R.string.wind)} $wind",
            modifier = Modifier.padding(top = 6.dp),
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
        )
    }
}

// A single contiguous event. Trace totals without a matching condition cannot start one.
internal fun nextPrecipitationWindow(
    hours: List<HourlyWeather>,
    ends: Map<String, HourlyWeather?>,
    now: LocalDateTime,
): List<HourlyWeather> {
    val startHour = now.withMinute(0).withSecond(0).withNano(0)
    val limit = startHour.plusDays(1)
    val window = mutableListOf<HourlyWeather>()
    for (hour in hours) {
        val end = ends[hour.time]
        val measurable = end != null && end.precipitation.isFinite() && end.precipitation >= 0.1
        if (end == null || !isPrecipitationCode(end.weatherCode) || !measurable && end.weatherCode !in 95..99) {
            if (window.isNotEmpty()) break
            continue
        }
        if (window.isNotEmpty() && (window.last().time != hour.time || end.weatherCode != window.first().weatherCode)) break
        val start = hour.localTime ?: continue
        if (start > startHour && start < limit) window += end
    }
    return window
}

@Composable
private fun PrecipitationWindow(
    window: List<HourlyWeather>,
    units: WeatherUnitFormatter,
    locale: java.util.Locale,
    onHourClick: (String) -> Unit,
) {
    val first = window.first()
    val start = LocalDateTime.parse(first.time).minusHours(1)
    val end = LocalDateTime.parse(window.last().time)
    val condition = conditionFor(first.weatherCode)
    val startDay = formatDay(start.toLocalDate().toString(), locale)
    val endDay = if (start.toLocalDate() != end.toLocalDate()) formatDay(end.toLocalDate().toString(), locale) + " " else ""
    val interval = "$startDay ${start.toLocalTime()}–$endDay${end.toLocalTime()}"
    val amount = if (condition.kind == WeatherKind.SNOW) {
        // Missing snowfall cannot be replaced with millimetres of water.
        val snow = window.mapNotNull { it.snowfall?.takeIf { cm -> cm.isFinite() && cm >= 0 } }
        if (snow.size == window.size) units.positiveSnowfall(snow.sum()) else null
    } else window.sumOf { it.precipitation }.takeIf { it.isFinite() && it > 0 }?.let(units::precipitation)
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .clickable { onHourClick(start.toString()) }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WeatherIcon(kind = condition.kind, conditionKey = condition.key, weatherCode = first.weatherCode,
            isDay = true, contentDescription = null, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(stringResource(condition.labelResource()), style = MaterialTheme.typography.titleSmall)
            Text(interval, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (amount != null) Text(amount, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.open_hourly_detail),
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}

internal data class ForecastHourRow(
    val hour: HourlyWeather,
    val key: String,
    val isCurrent: Boolean,
    val condition: WeatherCondition,
    val iconIsDay: Boolean,
    val confidence: ForecastConfidence,
    val precipitationHour: HourlyWeather?,
)

internal fun hourlyForecastRows(
    hours: List<HourlyWeather>,
    precipitationByStart: Map<String, HourlyWeather?>,
    localNow: LocalDateTime?,
    fetchedAgeMillis: Long,
    current: CurrentWeather?,
    currentSkyModelId: String?,
    utcOffsetSeconds: Int?,
): List<ForecastHourRow> {
    // A repeated local hour has no per-row offset. Keep source order without guessing which row is current.
    val currentTime = hours.singleOrNull { isCurrentForecastHour(it.time, localNow) }?.time
    val occurrences = mutableMapOf<String, Int>()
    return hours.map { hour ->
        val occurrence = occurrences.getOrDefault(hour.time, 0) + 1
        occurrences[hour.time] = occurrence
        val key = if (occurrence == 1) hour.time else "${hour.time}#$occurrence"
        val isCurrent = hour.time == currentTime
        val shownCurrent = current?.takeIf { isCurrent && isCurrentForecastHour(it.time, localNow) }
        val precipitationHour = precipitationByStart[hour.time]
        val (condition, iconIsDay) = hourlyDisplayCondition(hour, shownCurrent, localNow, precipitationHour)
        val confidence = hourlyForecastConfidence(hour, precipitationHour, localNow, fetchedAgeMillis, condition,
            if (shownCurrent != null) currentSkyModelId else hour.skySourceModelId,
            shownConditionTime = if (shownCurrent != null) shownCurrent.skyConditionTime(utcOffsetSeconds) else hour.time)
        ForecastHourRow(hour, key, isCurrent, condition, iconIsDay, confidence, precipitationHour)
    }
}

@Composable
internal fun HourlyGraphPanel(
    snapshot: WeatherSnapshot,
    units: WeatherUnitFormatter,
    localNow: LocalDateTime?,
    precipitationByStart: Map<String, HourlyWeather?> = snapshot.precipitationByStart,
    fetchedAgeMillis: Long = System.currentTimeMillis() - snapshot.updatedAtEpochMillis,
    onHourClick: (String) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val currentHour = localNow?.toString()?.take(13) ?: snapshot.current.time.take(13)
    val hours = remember(snapshot.hourly, currentHour) { upcomingHours(snapshot.hourly, currentHour) }
    val rows = remember(snapshot, confidenceTimeKey(localNow, fetchedAgeMillis), precipitationByStart) {
        hourlyForecastRows(hours, precipitationByStart, localNow, fetchedAgeMillis,
            snapshot.current, snapshot.calculation?.currentSkyModelId, snapshot.utcOffsetSeconds)
    }
    var view by rememberSaveable { mutableStateOf(HourlyView.OVERVIEW) }
    Column {
        SectionTitle(stringResource(R.string.next_hours, HOURLY_OUTLOOK_COUNT))
        val window = remember(hours, precipitationByStart, currentHour, localNow != null) {
            localNow?.let { nextPrecipitationWindow(hours, precipitationByStart, it) }.orEmpty()
        }
        if (window.isNotEmpty()) PrecipitationWindow(window, units, locale) { time ->
            rows.firstOrNull { it.hour.time.take(16) == time }?.let { onHourClick(it.key) }
        } else Spacer(Modifier.height(12.dp))
        if (hours.isEmpty()) {
            Text(stringResource(R.string.unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val chart = remember(rows) { hourlyChart(rows) }
            val itemWidth = maxOf(72.dp, 72.dp * LocalDensity.current.fontScale)
            val hasSnow = remember(rows) { rows.any { (it.precipitationHour?.snowfall ?: 0.0) > 0.0 } }
            WeatherPanel {
                Column {
                    HourlyViewSelector(view) { view = it }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (view == HourlyView.WIND) WindKey()
                    LazyRow(Modifier.fillMaxWidth()) {
                        itemsIndexed(rows) { index, row ->
                            val hour = row.hour
                            val time = if (row.isCurrent) stringResource(R.string.now) else hour.time.substringAfter('T').take(5)
                            val date = hour.time.take(10)
                            val newDay = index > 0 && rows[index - 1].hour.time.take(10) != date
                            val dayName = remember(date, locale) { formatDay(date, locale) }
                            val description = hourDescription(row, units, locale, "$dayName, $time")
                            val colors = MaterialTheme.colorScheme
                            Column(
                                modifier = Modifier.width(itemWidth)
                                    .background(if (row.isCurrent) colors.primary.copy(alpha = 0.10f) else Color.Transparent)
                                    .clickable { onHourClick(row.key) }
                                    .clearAndSetSemantics { contentDescription = description }
                                    .padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(if (newDay) "$dayName $time" else time,
                                    color = if (row.isCurrent || newDay) colors.primary else colors.onSurfaceVariant,
                                    fontSize = if (newDay) 10.sp else 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center)
                                Spacer(Modifier.height(6.dp))
                                WeatherIcon(row.condition.kind, row.iconIsDay, null, Modifier.size(28.dp),
                                    row.condition.key, row.condition.weatherCode)
                                Spacer(Modifier.height(4.dp))
                                HourlyMeteogram(chart, index, view, Modifier.fillMaxWidth().height(52.dp))
                                when (view) {
                                    HourlyView.OVERVIEW -> {
                                        Text(units.temperature(hour.temperature), fontSize = 17.sp,
                                            lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
                                        HourPrecipitationColumn(row.precipitationHour, units, Modifier.fillMaxWidth())
                                        HourWind(hour, units, emphasized = false)
                                    }
                                    HourlyView.PRECIPITATION -> {
                                        val interval = row.precipitationHour
                                        Text(interval?.let { units.precipitation(it.precipitation) } ?: "—",
                                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
                                        Text(interval?.precipitationProbability?.let { "$it %" } ?: "—",
                                            fontSize = 13.sp, color = colors.secondary, lineHeight = 20.sp)
                                        if (hasSnow) Box(Modifier.heightIn(min = with(LocalDensity.current) { 16.sp.toDp() })) {
                                            SnowAmount(interval, units)
                                        }
                                    }
                                    HourlyView.WIND -> {
                                        HourWind(hour, units, emphasized = true)
                                        Text(row.precipitationHour?.windGusts?.let(units::windSpeed) ?: "—",
                                            color = colors.secondary, fontSize = 12.sp, lineHeight = 20.sp)
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                ConfidenceRating(row.confidence.level, text = "")
                            }
                        }
                    }
                }
            }
            Text(stringResource(R.string.confidence_hour_hint), fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun HourWind(hour: HourlyWeather, units: WeatherUnitFormatter, emphasized: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Icon(Icons.Rounded.Navigation, null, Modifier.size(14.dp)
            .graphicsLayer { rotationZ = windArrowRotation(hour.windDirection) },
            tint = MaterialTheme.colorScheme.primary)
        Text(units.windSpeed(hour.windSpeed), fontSize = if (emphasized) 12.sp else 11.sp,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
            lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun hourDescription(
    row: ForecastHourRow,
    units: WeatherUnitFormatter,
    locale: java.util.Locale,
    time: String,
): String {
    val hour = row.hour
    val precipitationHour = row.precipitationHour
    val interval = remember(hour.time, locale) { hourlyStartingPrecipitationInterval(hour.time, locale) }
    val snowLabel = forecastSnowfallLabel(precipitationHour?.snowfall, units)
    val unavailable = stringResource(R.string.unavailable)
    val precipitationLabel = (precipitationHour?.let {
        val chance = it.precipitationProbability?.let { value -> "$value%" } ?: unavailable
        "${stringResource(R.string.precipitation_probability)} $chance, ${units.precipitation(it.precipitation)}"
    } ?: "${stringResource(R.string.precipitation)} $unavailable") +
        (snowLabel?.let { ", $it" } ?: "") +
        (interval?.let { ", " + stringResource(R.string.precipitation_interval, it) } ?: "")
    val windLabel = "${stringResource(R.string.wind)} ${units.windSpeed(hour.windSpeed)}, " +
        stringResource(windDirectionResource(hour.windDirection)) + ", " + stringResource(R.string.wind_gusts) + " " +
        (precipitationHour?.windGusts?.let(units::windSpeed) ?: unavailable)
    val confidenceText = stringResource(R.string.confidence_label, stringResource(row.confidence.level.labelResource()))
    return hourlyAccessibilityDescription(
        time = time,
        condition = stringResource(row.condition.labelResource()),
        temperature = units.temperature(hour.temperature) + ", " +
            stringResource(R.string.feels_like_temperature,
                hour.apparentTemperature?.takeIf(Double::isFinite)?.let(units::temperature)
                    ?: stringResource(R.string.unavailable)),
        precipitationLabel = precipitationLabel,
        windLabel = windLabel,
    ) + ", " + confidenceText
}

@Composable
internal fun HourPrecipitationColumn(precipitationHour: HourlyWeather?, units: WeatherUnitFormatter, modifier: Modifier = Modifier) {
    Column(modifier.heightIn(min = with(LocalDensity.current) { 44.sp.toDp() }), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = precipitationHour?.precipitationProbability?.let { "$it %" } ?: "—",
            color = MaterialTheme.colorScheme.secondary, fontSize = 11.sp, lineHeight = 15.sp, textAlign = TextAlign.Center,
        )
        if (precipitationHour != null && precipitationHour.precipitation > 0.0) {
            Text(
                text = units.precipitation(precipitationHour.precipitation),
                color = MaterialTheme.colorScheme.secondary, fontSize = 10.sp, lineHeight = 14.sp,
                textAlign = TextAlign.Center,
            )
        }
        SnowAmount(precipitationHour, units)
    }
}

@Composable
private fun SnowAmount(precipitationHour: HourlyWeather?, units: WeatherUnitFormatter) {
    units.positiveSnowfall(precipitationHour?.snowfall)?.let { amount ->
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AcUnit, contentDescription = null, modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.secondary)
            Text(amount, color = MaterialTheme.colorScheme.secondary, fontSize = 10.sp, lineHeight = 14.sp,
                textAlign = TextAlign.Center)
        }
    }
}

private fun WeatherUnitFormatter.positiveSnowfall(centimetres: Double?): String? =
    centimetres?.takeIf { it.isFinite() && it > 0.0 }?.let(::snowfall)

@Composable
private fun forecastSnowfallLabel(centimetres: Double?, units: WeatherUnitFormatter): String? =
    units.positiveSnowfall(centimetres)?.let { "${stringResource(R.string.snowfall)} $it" }

@Composable
private fun dailyNewSnowLabel(day: DailyWeather, units: WeatherUnitFormatter): String? =
    units.positiveSnowfall(day.snowfallSum)?.let { stringResource(R.string.daily_new_snow_amount, it) }

private data class CurrentMetric(val icon: ImageVector, val label: String, val value: String, val note: String,
    val arrowRotation: Float? = null, val gusts: String? = null)

@Composable
internal fun CurrentMetrics(snapshot: WeatherSnapshot, units: WeatherUnitFormatter, localNow: LocalDateTime?) {
    val today = snapshot.daily.firstOrNull { it.date == localNow?.toLocalDate()?.toString() }
    val metrics = listOf(
        CurrentMetric(
            Icons.Rounded.WaterDrop,
            stringResource(R.string.precipitation),
            units.precipitation(snapshot.current.precipitation),
            if (isCurrentForecastHour(snapshot.current.time, localNow)) stringResource(R.string.now)
                else snapshot.current.time.replace('T', ' '),
        ),
        CurrentMetric(
            Icons.Rounded.Air,
            stringResource(R.string.wind),
            units.windSpeed(snapshot.current.windSpeed),
            stringResource(windDirectionResource(snapshot.current.windDirection))
                .replaceFirstChar { it.uppercase(LocalConfiguration.current.locales[0]) },
            windArrowRotation(snapshot.current.windDirection),
            snapshot.current.displayWindGusts?.let(units::windSpeed),
        ),
        CurrentMetric(Icons.Rounded.Opacity, stringResource(R.string.humidity), "${snapshot.current.humidity} %",
            stringResource(R.string.relative)),
        CurrentMetric(Icons.Rounded.Compress, stringResource(R.string.pressure), units.pressure(snapshot.current.pressure),
            stringResource(R.string.sea_level)),
        CurrentMetric(Icons.Rounded.WbSunny, stringResource(R.string.sunrise), today?.sunrise?.takeLast(5)
            ?: stringResource(R.string.unavailable), stringResource(R.string.today)),
        CurrentMetric(Icons.Rounded.WbSunny, stringResource(R.string.sunset), today?.sunset?.takeLast(5)
            ?: stringResource(R.string.unavailable), stringResource(R.string.today)),
    )
    Column {
        SectionTitle(stringResource(R.string.current_details))
        Spacer(Modifier.height(16.dp))
        WeatherPanel {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                metrics.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        pair.forEach { metric ->
                            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { },
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(metric.icon, contentDescription = null, modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.width(8.dp))
                                    Text(metric.label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                                }
                                Text(metric.value, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                                metric.gusts?.let { gusts ->
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(stringResource(R.string.wind_gusts), fontSize = 12.sp, lineHeight = 17.sp)
                                        Text(gusts, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (metric.arrowRotation != null) Icon(Icons.Rounded.Navigation, contentDescription = null,
                                        modifier = Modifier.padding(end = 4.dp).size(12.dp).rotate(metric.arrowRotation),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(metric.note, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DailyForecastPanel(
    days: List<DailyWeather>,
    units: WeatherUnitFormatter,
    currentDate: String?,
    onDayClick: (Int) -> Unit,
    confidenceByDay: Map<String, ForecastConfidence> = emptyMap(),
) {
    var expanded by rememberSaveable(days.firstOrNull()?.date) { mutableStateOf(false) }
    val availableDays = days.take(14)
    val shownDays = if (expanded) availableDays else availableDays.take(4)
    val expansionState = stringResource(if (expanded) R.string.hour_expanded else R.string.hour_collapsed)
    Column {
        SectionTitle(stringResource(R.string.days_14))
        Spacer(Modifier.height(12.dp))
        WeatherPanel {
            Column {
                shownDays.forEachIndexed { index, day ->
                    DailyRow(
                        day = day,
                        today = day.date == currentDate,
                        units = units,
                        onClick = { onDayClick(index) },
                        confidence = confidenceByDay[day.date],
                    )
                    if (index != shownDays.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
                if (availableDays.size > 4) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .semantics { stateDescription = expansionState },
                    ) {
                        Text(if (expanded) stringResource(R.string.forecast_collapse)
                            else stringResource(R.string.forecast_expand, availableDays.size))
                        Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DailyRow(
    day: DailyWeather,
    today: Boolean,
    units: WeatherUnitFormatter,
    onClick: () -> Unit,
    confidence: ForecastConfidence? = null,
) {
    val condition = conditionFor(day.displayWeatherCode)
    val (label, icon) = when (day.displayPrecipitation) {
        DailyPrecipitation.DRIZZLE_AND_RAIN -> R.string.daily_drizzle_and_rain to R.drawable.ic_weather_daily_drizzle_rain
        DailyPrecipitation.DRIZZLE_AND_SNOW -> R.string.daily_drizzle_and_snow to R.drawable.ic_weather_daily_drizzle_snow
        DailyPrecipitation.RAIN_AND_SNOW -> R.string.daily_rain_and_snow to R.drawable.ic_weather_rain_snow
        DailyPrecipitation.DRIZZLE_RAIN_AND_SNOW ->
            R.string.daily_drizzle_rain_and_snow to R.drawable.ic_weather_daily_drizzle_rain_snow
        null -> condition.labelResource() to null
    }
    val conditionLabel = stringResource(label)
    val hazardCodes = day.displayHazardCodes.filter { it != day.displayWeatherCode || day.displayPrecipitation != null }
    val hazardLabel = hazardCodes.map { stringResource(conditionFor(it).labelResource()) }.distinct()
        .joinToString(separator = "") { " · " + it }
    val wind = day.windSpeedMax.takeIf { it in 0.0..500.0 }?.let(units::windSpeed)
    val windHighlight = dailyWindHighlight(day)
    val locale = LocalConfiguration.current.locales[0]
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 78.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (today) stringResource(R.string.today) else formatDay(day.date, locale),
                    fontSize = 14.sp,
                    fontWeight = if (today) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = LocalDate.parse(day.date).format(DateTimeFormatter.ofPattern("d MMM", locale)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
            if (icon == null) {
                WeatherIcon(
                    kind = condition.kind,
                    conditionKey = condition.key,
                    weatherCode = condition.weatherCode,
                    isDay = true,
                    contentDescription = null,
                    modifier = Modifier.size(27.dp),
                )
            } else {
                Icon(
                    painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(27.dp),
                    tint = weatherIconTint(WeatherKind.CLOUDY, LocalWeatherAppearance.current),
                )
            }
            Column(Modifier.weight(1.5f).padding(horizontal = 8.dp)) {
                Text(conditionLabel, fontSize = 14.sp, lineHeight = 20.sp)
                if (day.displayMostlyOvercast) {
                    Text(
                        stringResource(R.string.daily_mostly_overcast),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = units.temperature(day.temperatureMin),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
                Text(
                    text = units.temperature(day.temperatureMax),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.open_hourly_detail),
                modifier = Modifier
                    .padding(start = 5.dp)
                    .size(17.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (windHighlight != null) {
            val label = when (windHighlight) {
                DailyWindHighlight.WIND -> stringResource(R.string.daily_wind_peak, requireNotNull(wind))
                DailyWindHighlight.GUSTS -> {
                    val gusts = units.windSpeed(requireNotNull(day.windGustsMax))
                    if (wind == null || wind == gusts) stringResource(R.string.daily_gust_peak, gusts)
                    else stringResource(R.string.daily_wind_and_gusts, wind, gusts)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.Air, contentDescription = null, modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary)
                Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp,
                    lineHeight = 18.sp, fontWeight = FontWeight.Medium)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.WaterDrop,
                contentDescription = stringResource(R.string.precipitation),
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.secondary,
            )
            val inlineWind = if (windHighlight == null && wind != null) " · $wind" else ""
            Text(
                text = " ${dailyPrecipitationSummary(day, units)}$inlineWind$hazardLabel",
                color = if (hazardCodes.isEmpty()) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                fontSize = if (hazardCodes.isEmpty()) 11.sp else 13.sp,
                fontWeight = if (hazardCodes.isEmpty()) FontWeight.Normal else FontWeight.Medium,
                lineHeight = if (hazardCodes.isEmpty()) 16.sp else 18.sp,
            )
        }
        dailyNewSnowLabel(day, units)?.let { label ->
            Text(label, color = MaterialTheme.colorScheme.secondary, fontSize = 12.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.Medium)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${stringResource(R.string.feels_like)} " +
                    "${units.temperature(day.apparentTemperatureMin ?: day.temperatureMin)} / " +
                    units.temperature(day.apparentTemperatureMax ?: day.temperatureMax),
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
            // The rating arrives moments after the forecast; the empty text keeps its line height until then.
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                val summary = confidence?.let { confidenceLowHoursLabel(it) }
                if (confidence == null) Text("", fontSize = 12.sp, lineHeight = 18.sp)
                else if (summary != null) ConfidenceRating(confidence.level, text = summary,
                    description = stringResource(R.string.confidence_label, confidenceLowHoursLabel(confidence, short = false) ?: summary))
                else ConfidenceRating(confidence.level, text = "")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayDetailSheet(
    days: List<DailyWeather>,
    hourly: List<HourlyWeather>,
    initialPage: Int,
    localNow: LocalDateTime?,
    units: WeatherUnitFormatter,
    onDismiss: () -> Unit,
    updatedAtEpochMillis: Long = System.currentTimeMillis(),
    initialHourKey: String? = null,
    current: CurrentWeather? = null,
    currentSkyModelId: String? = null,
    utcOffsetSeconds: Int? = null,
    confidenceByDay: Map<String, ForecastConfidence> = emptyMap(),
    precipitationByStart: Map<String, HourlyWeather?> = remember(hourly) { hourlyPrecipitationByStart(hourly) },
    fetchedAgeMillis: Long = System.currentTimeMillis() - updatedAtEpochMillis,
) {
    if (days.isEmpty()) return
    val latestLocalNow = rememberUpdatedState(localNow)
    val locale = LocalConfiguration.current.locales[0]
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(days.indices),
        pageCount = { days.size },
    )
    WeatherSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().fillMaxHeight()) {
            SheetHeader(
                title = dayForPage(days, pagerState.currentPage)?.let { formatFullDay(it.date, locale) }
                    ?: stringResource(R.string.whole_day_hours),
                onBack = onDismiss,
                subtitle = if (localNow != null && dayForPage(days, pagerState.currentPage)?.date == localNow.toLocalDate().toString()) stringResource(R.string.today) else null,
            )
            HorizontalPager(
                state = pagerState,
                reverseLayout = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) { page ->
                val day = dayForPage(days, page) ?: return@HorizontalPager
                val hours = remember(hourly, day.date) { hourlyForDay(hourly, day.date) }
                val rows = remember(
                    hours, precipitationByStart, confidenceTimeKey(localNow, fetchedAgeMillis), updatedAtEpochMillis,
                    current, currentSkyModelId, utcOffsetSeconds,
                ) {
                    hourlyForecastRows(hours, precipitationByStart, localNow, fetchedAgeMillis,
                        current, currentSkyModelId, utcOffsetSeconds)
                }
                val initialHour = initialHourKey?.takeIf { it.take(10) == day.date }
                var expandedHourKey by rememberSaveable(day.date) { mutableStateOf(initialHour) }
                val hourIndex = rows.indexOfFirst { it.key == initialHour }
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = if (hourIndex >= 0) hourIndex + 1 else 0)
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 34.dp),
                ) {
                    item {
                        val dayNow = latestLocalNow.value
                        Text(
                            "${stringResource(R.string.whole_day_hours)} · ${hours.size} · " +
                                stringResource(
                                    if (dayNow != null && day.date < dayNow.toLocalDate().toString()) {
                                        R.string.historical_forecast
                                    } else {
                                        R.string.forecast
                                    },
                                ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DaySummaryMetric(
                                label = stringResource(R.string.temperature),
                                value = "${units.temperature(day.temperatureMin)} / ${units.temperature(day.temperatureMax)}",
                                modifier = Modifier.weight(1f),
                            )
                            DaySummaryMetric(
                                label = stringResource(R.string.precipitation),
                                value = dailyPrecipitationSummary(day, units),
                                modifier = Modifier.weight(1f),
                            )
                            DaySummaryMetric(
                                label = stringResource(R.string.wind),
                                value = units.windSpeed(day.windSpeedMax),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        dailyNewSnowLabel(day, units)?.let { label ->
                            Text(
                                label,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                        }
                        Text(
                            text = "${stringResource(R.string.feels_like)} · " +
                                "${units.temperature(day.apparentTemperatureMin ?: day.temperatureMin)} / " +
                                units.temperature(day.apparentTemperatureMax ?: day.temperatureMax),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                        DayAvailableDetails(day, units, locale)
                        val confidence = confidenceByDay[day.date] ?: dailyForecastConfidence(day.date, hours, precipitationByStart, dayNow,
                            fetchedAgeMillis, current, currentSkyModelId, utcOffsetSeconds)
                        ForecastConfidenceBadge(confidence, units)
                    }
                    items(rows, key = { it.key }) { row ->
                        val hour = row.hour
                        val precipitationHour = row.precipitationHour
                        val currentHour = row.isCurrent
                        val condition = row.condition
                        val iconIsDay = row.iconIsDay
                        val conditionLabel = stringResource(condition.labelResource())
                        val hourConfidence = row.confidence
                        val expanded = expandedHourKey == row.key
                        val expansionState = stringResource(
                            if (expanded) R.string.hour_expanded else R.string.hour_collapsed,
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 78.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (currentHour) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent)
                                .border(1.dp, if (currentHour) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else Color.Transparent,
                                    RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Column(
                                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                    .clickable { expandedHourKey = toggleExpandedHour(expandedHourKey, row.key) }
                                    .semantics { stateDescription = expansionState },
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.widthIn(min = 55.dp).padding(end = 8.dp)) {
                                        Text(hour.time.substringAfter('T').take(5), fontWeight = FontWeight.SemiBold)
                                        if (currentHour) {
                                            Text(stringResource(R.string.now), color = MaterialTheme.colorScheme.primary,
                                                fontSize = 10.sp, lineHeight = 14.sp)
                                        }
                                    }
                                    WeatherIcon(
                                        kind = condition.kind,
                                        conditionKey = condition.key,
                                        weatherCode = condition.weatherCode,
                                        isDay = iconIsDay,
                                        contentDescription = conditionLabel,
                                        modifier = Modifier.size(26.dp),
                                    )
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(conditionLabel, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        ConfidenceRating(hourConfidence.level)
                                    }
                                    Text(
                                        units.temperature(hour.temperature),
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Icon(
                                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .padding(start = 4.dp)
                                            .size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    "${stringResource(R.string.feels_like)} " +
                                        "${hour.apparentTemperature?.takeIf(Double::isFinite)?.let(units::temperature) ?: stringResource(R.string.unavailable)} · " +
                                        (precipitationHour?.let {
                                            val chance = it.precipitationProbability?.let { chance -> "$chance%" } ?: "—"
                                            "${stringResource(R.string.precipitation_probability)} $chance · ${units.precipitation(it.precipitation)}"
                                        }
                                            ?: "${stringResource(R.string.precipitation)} ${stringResource(R.string.unavailable)}") + " · " +
                                        (forecastSnowfallLabel(precipitationHour?.snowfall, units)?.let { "$it · " } ?: "") +
                                        "${units.windSpeed(hour.windSpeed)} " +
                                        stringResource(windDirectionResource(hour.windDirection)),
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                )
                            }
                            if (expanded) {
                                ForecastConfidenceBadge(hourConfidence, units)
                                ExpandedHourDetails(
                                    hour = hour,
                                    precipitationHour = precipitationHour,
                                    units = units,
                                    locale = locale,
                                    modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
                                    displayCondition = condition,
                                    displayIsDay = iconIsDay,
                                    confidence = hourConfidence,
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DayAvailableDetails(day: DailyWeather, units: WeatherUnitFormatter, locale: java.util.Locale) {
    val basic = listOfNotNull(
        day.sunrise.takeIf(String::isNotBlank)?.let { R.string.sunrise to it.takeLast(5) },
        day.sunset.takeIf(String::isNotBlank)?.let { R.string.sunset to it.takeLast(5) },
        day.uvIndexMax?.takeIf { it.isFinite() && it >= 0.0 }?.let {
            R.string.uv_index_max to String.format(locale, "%.1f", it)
        },
        day.windGustsMax?.takeIf { it.isFinite() && it >= 0.0 }?.let { R.string.daily_wind_gusts to units.windSpeed(it) },
    )
    val advanced = listOfNotNull(
        dayDurationValue(day.sunshineDurationSeconds)?.let { R.string.sunshine_duration to it },
        dayDurationValue(day.daylightDurationSeconds)?.let { R.string.daylight_duration to it },
        day.precipitationHours?.takeIf { it.isFinite() && it >= 0.0 }?.let {
            R.string.precipitation_hours to String.format(locale, "%.1f h", it)
        },
        day.snowfallSum?.takeIf { it == 0.0 }?.let { R.string.snowfall to units.snowfall(it) },
        day.rainSum?.takeIf { it.isFinite() && it >= 0.0 }?.let { R.string.rain to units.precipitation(it) },
        day.dominantWindDirection?.let {
            R.string.dominant_wind to "${stringResource(windDirectionResource(it))} (${Math.floorMod(it, 360)}°)"
        },
        day.shortwaveRadiationSum?.takeIf { it.isFinite() && it >= 0.0 }?.let {
            R.string.shortwave_radiation to String.format(locale, "%.1f MJ/m²", it)
        },
        day.et0?.takeIf { it.isFinite() && it >= 0.0 }?.let { R.string.et0_evapotranspiration to units.precipitation(it) },
    )
    var expanded by rememberSaveable(day.date) { mutableStateOf(false) }
    val expansionState = stringResource(if (expanded) R.string.hour_expanded else R.string.hour_collapsed)
    DayMetricGrid(basic)
    if (advanced.isNotEmpty()) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp)
            .semantics { stateDescription = expansionState }) {
            Text(stringResource(R.string.advanced_details))
            Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
        }
        if (expanded) DayMetricGrid(advanced)
    }
}

@Composable
private fun DayMetricGrid(metrics: List<Pair<Int, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        metrics.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                pair.forEach { (label, value) ->
                    DaySummaryMetric(stringResource(label), value, Modifier.weight(1f))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun dayDurationValue(seconds: Double?): String? = seconds?.takeIf { it.isFinite() && it >= 0.0 }
    ?.roundToInt()?.div(60)?.let { stringResource(R.string.duration_hours_minutes, it / 60, it % 60) }

@Composable
private fun DaySummaryMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

internal enum class DailyWindHighlight { WIND, GUSTS }

internal fun dailyWindHighlight(day: DailyWeather): DailyWindHighlight? {
    val wind = day.windSpeedMax.takeIf { it in 0.0..500.0 }
    val gusts = day.windGustsMax?.takeIf { it in 0.0..500.0 }
    // Keep the hourly wind threshold, but only promote a single gust at the default wind alert threshold.
    return when {
        (wind ?: 0.0) < 30.0 && (gusts ?: 0.0) < 50.0 -> null
        gusts != null && (wind == null || gusts > wind) -> DailyWindHighlight.GUSTS
        else -> DailyWindHighlight.WIND
    }
}

internal fun dailyPrecipitationSummary(
    day: DailyWeather,
    units: WeatherUnitFormatter,
): String = "${day.precipitationProbability?.let { "$it%" } ?: "—"} · ${units.precipitation(day.precipitationSum)}"

@Composable
private fun WeatherPanel(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content,
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
}

internal fun formatDay(date: String, locale: java.util.Locale): String {
    val formatter = DateTimeFormatter.ofPattern("EEE", locale)
    return LocalDate.parse(date).format(formatter).replaceFirstChar { it.uppercase(locale) }
}

internal fun formatFullDay(date: String, locale: java.util.Locale): String =
    LocalDate.parse(date).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale))

internal fun hourlyForDay(hourly: List<HourlyWeather>, date: String): List<HourlyWeather> =
    hourly.asSequence()
        .filter { it.time.startsWith("${date}T") }
        .sortedBy { it.localTime }
        .toList()

internal fun dayForPage(days: List<DailyWeather>, page: Int): DailyWeather? = days.getOrNull(page)

internal fun upcomingHours(
    hourly: List<HourlyWeather>,
    currentHour: String,
): List<HourlyWeather> = hourly.asSequence()
    .dropWhile { it.time.take(13) < currentHour }
    .take(HOURLY_OUTLOOK_COUNT)
    .toList()

internal fun formatUpdatedAt(
    epochMillis: Long,
    locale: java.util.Locale,
    timezone: String,
    utcOffsetSeconds: Int?,
): String {
    val instant = Instant.ofEpochMilli(epochMillis)
    val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(locale)
    val localTime = forecastLocalTime(instant, timezone, utcOffsetSeconds)
    return if (localTime != null) formatter.format(localTime) else formatter.format(instant.atOffset(ZoneOffset.UTC)) + " UTC"
}

internal fun windDirectionResource(degrees: Int): Int = when ((Math.floorMod(degrees, 360) + 22) % 360 / 45) {
    0 -> R.string.wind_direction_north
    1 -> R.string.wind_direction_northeast
    2 -> R.string.wind_direction_east
    3 -> R.string.wind_direction_southeast
    4 -> R.string.wind_direction_south
    5 -> R.string.wind_direction_southwest
    6 -> R.string.wind_direction_west
    else -> R.string.wind_direction_northwest
}

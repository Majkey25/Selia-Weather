package cz.majkey.pocasicesko.ui

import android.content.ActivityNotFoundException
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.astro.MoonCalculator
import cz.majkey.pocasicesko.astro.MoonDetails
import cz.majkey.pocasicesko.astro.MoonPhaseKey
import cz.majkey.pocasicesko.data.CzechLocation
import cz.majkey.pocasicesko.data.CalibrationTruthClass
import cz.majkey.pocasicesko.data.ForecastCalculation
import cz.majkey.pocasicesko.data.ForecastCalculationMode
import cz.majkey.pocasicesko.data.ForecastFallbackReason
import cz.majkey.pocasicesko.data.ForecastRegion
import cz.majkey.pocasicesko.data.HistoricalDay
import cz.majkey.pocasicesko.data.HistoryArchive
import cz.majkey.pocasicesko.data.HistorySummary
import cz.majkey.pocasicesko.data.HourlyWeather
import cz.majkey.pocasicesko.data.SKY_OBSCURED_WEATHER_CODE
import cz.majkey.pocasicesko.data.conditionFor
import cz.majkey.pocasicesko.data.WeatherSnapshot
import cz.majkey.pocasicesko.data.summary
import cz.majkey.pocasicesko.data.inDateRange
import cz.majkey.pocasicesko.units.WeatherUnitFormatter
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import java.io.IOException
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import org.json.JSONException

internal enum class WeatherDetail(@param:StringRes val title: Int) {
    CONDITIONS(R.string.weather_details),
    HISTORY(R.string.history_title),
    ASK_AI(R.string.home_ask_ai),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeatherDetailSheet(
    snapshot: WeatherSnapshot,
    location: CzechLocation,
    units: WeatherUnitFormatter,
    loadHistory: suspend (CzechLocation) -> HistoryArchive,
    detail: WeatherDetail = WeatherDetail.CONDITIONS,
    currentTime: LocalDateTime? = null,
    question: MutableState<String> = rememberSaveable(location.latitude, location.longitude) { mutableStateOf("") },
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val today = snapshot.daily.firstOrNull { it.date == currentTime?.toLocalDate()?.toString() }
    val snow = remember(snapshot, currentTime, detail) {
        if (detail == WeatherDetail.CONDITIONS) snapshot.snowOutlook(currentTime) else null
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shareChooserTitle = stringResource(R.string.history_share_chooser)
    var historyState by remember(location) { mutableStateOf<HistoryUiState>(HistoryUiState.Idle) }
    var historyReload by remember(location) { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var showHistoryDays by remember(location) { mutableStateOf(false) }
    var historyShareError by remember(location) { mutableStateOf(false) }
    var historySharing by remember(location) { mutableStateOf(false) }
    var pendingShare by remember(location) { mutableStateOf<PendingHistoryShare?>(null) }
    var historyQuestion by question
    var historyPeriod by rememberSaveable(location.latitude, location.longitude) { mutableStateOf(HistoryPeriod.ALL) }
    var customStart by rememberSaveable(location.latitude, location.longitude) { mutableStateOf<Long?>(null) }
    var customEnd by rememberSaveable(location.latitude, location.longitude) { mutableStateOf<Long?>(null) }
    var showRangePicker by rememberSaveable(location.latitude, location.longitude) { mutableStateOf(false) }
    val customRange = customStart?.let { start -> customEnd?.let { end ->
        historyDateFromUtcMillis(start)..historyDateFromUtcMillis(end)
    } }
    val listState = rememberLazyListState()
    fun shareArchive(archive: HistoryArchive, question: String, range: ClosedRange<LocalDate>) {
        if (historySharing) return
        historySharing = true
        historyShareError = false
        scope.launch {
            try {
                context.startActivity(createHistoryShareIntent(context, archive, shareChooserTitle, question, range))
            } catch (_: IOException) {
                historyShareError = true
            } catch (_: ActivityNotFoundException) {
                historyShareError = true
            } catch (_: IllegalArgumentException) {
                historyShareError = true
            } catch (_: SecurityException) {
                historyShareError = true
            } finally {
                historySharing = false
            }
        }
    }
    val usesArchive = detail != WeatherDetail.CONDITIONS
    LaunchedEffect(usesArchive, location, historyReload, lifecycle) {
        if (usesArchive) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val previous = historyState
            if (previous !is HistoryUiState.Content) historyState = HistoryUiState.Loading
            historyShareError = false
            historyState = try {
                HistoryUiState.Content(loadHistory(location))
            } catch (_: IOException) {
                previous as? HistoryUiState.Content ?: HistoryUiState.Error
            } catch (_: JSONException) {
                previous as? HistoryUiState.Content ?: HistoryUiState.Error
            }
        }
    }
    WeatherSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().fillMaxHeight().navigationBarsPadding()) {
            SheetHeader(
                title = stringResource(detail.title),
                onBack = onDismiss,
                subtitle = location.name,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(if (usesArchive) 26.dp else 8.dp),
            ) {
                if (usesArchive) {
                    if (detail == WeatherDetail.ASK_AI) item {
                        Text(stringResource(R.string.history_ai_intro), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 15.sp, lineHeight = 22.sp)
                    }
                    item {
                        HistoryArchiveSection(
                            askAi = detail == WeatherDetail.ASK_AI,
                            state = historyState,
                            units = units,
                            locale = locale,
                            showDays = showHistoryDays,
                            shareError = historyShareError,
                            sharing = historySharing,
                            question = historyQuestion,
                            onQuestion = { historyQuestion = historyQuestionInput(it) },
                            onLoad = { historyReload++ },
                            onShare = { archive, question, range ->
                                if (!historySharing) pendingShare = PendingHistoryShare(archive, question, range)
                            },
                            onToggleDays = { showHistoryDays = !showHistoryDays },
                            period = historyPeriod,
                            customRange = customRange,
                            onPeriod = {
                                if (it == HistoryPeriod.CUSTOM) showRangePicker = true else historyPeriod = it
                            },
                        )
                    }
                    val history = (historyState as? HistoryUiState.Content)?.archive
                    if (history != null && showHistoryDays) {
                        item {
                            Text(
                                stringResource(R.string.history_daily_title),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        items(history.periodDays(historyPeriod, customRange).asReversed(), key = { it.date.toString() }) { day ->
                            HistoricalDayRow(day, units, locale)
                        }
                    }
                } else {
                    item { AtAGlanceSection(snapshot, units, locale, currentTime?.toString() ?: snapshot.current.time) }
                    item {
                        DetailSection(stringResource(R.string.temperature), collapsible = true, icon = Icons.Rounded.Thermostat) {
                            DetailRow(stringResource(R.string.temperature), units.temperature(snapshot.current.temperature))
                            DetailRow(stringResource(R.string.feels_like), units.temperature(snapshot.current.feelsLike))
                            Text(
                                stringResource(R.string.feels_like_model_note),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.dew_point),
                                snapshot.current.dewPoint?.let(units::temperature),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.wet_bulb_temperature),
                                snapshot.current.wetBulbTemperature?.let(units::temperature),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.apparent_temperature_range),
                                today?.let { day ->
                                    day.apparentTemperatureMin?.let { minimum ->
                                        day.apparentTemperatureMax?.let { maximum ->
                                            "${units.temperature(minimum)} – ${units.temperature(maximum)}"
                                        }
                                    }
                                },
                            )

                        }
                    }
                    item {
                        DetailSection(stringResource(R.string.precipitation_and_clouds), collapsible = true, icon = Icons.Rounded.WaterDrop) {
                            DetailRow(
                                stringResource(R.string.precipitation),
                                units.precipitation(snapshot.current.precipitation),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.rain),
                                snapshot.current.rain?.let(units::precipitation),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.showers),
                                snapshot.current.showers?.let(units::precipitation),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.snowfall),
                                snapshot.current.snowfall?.let(units::snowfall),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.snow_water_equivalent),
                                snapshot.current.snowDepthWaterEquivalent?.let(units::precipitation),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.today_precipitation),
                                today?.let { units.precipitation(it.precipitationSum) },
                            )
                            OptionalDetailRow(
                                stringResource(R.string.today_rain),
                                today?.rainSum?.let(units::precipitation),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.today_snowfall),
                                today?.snowfallSum?.let(units::snowfall),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.precipitation_probability),
                                today?.precipitationProbability?.let { "$it %" },
                            )
                            OptionalDetailRow(
                                stringResource(R.string.precipitation_hours),
                                today?.precipitationHours?.let { String.format(locale, "%.1f h", it) },
                            )
                            if (snapshot.current.weatherCode == SKY_OBSCURED_WEATHER_CODE) {
                                DetailRow(stringResource(R.string.cloud_cover), stringResource(R.string.condition_sky_obscured))
                            } else {
                                DetailRow(stringResource(R.string.cloud_cover), "${snapshot.current.cloudCover} %")
                                OptionalDetailRow(
                                    stringResource(R.string.low_clouds),
                                    snapshot.current.cloudCoverLow?.let { "$it %" },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.middle_clouds),
                                    snapshot.current.cloudCoverMid?.let { "$it %" },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.high_clouds),
                                    snapshot.current.cloudCoverHigh?.let { "$it %" },
                                )
                            }
                        }
                    }
                    if (snow != null) item {
                        DetailSection(stringResource(R.string.snow_depth), collapsible = true, icon = Icons.Rounded.AcUnit) {
                            Text(stringResource(R.string.snow_depth_note), fontSize = 13.sp, lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            OptionalDetailRow(stringResource(R.string.now), snow.currentCm?.let(units::snowfall))
                            val dateTime = DateTimeFormatter.ofPattern("EEE d MMM · HH:mm", locale)
                            snow.peaks.forEach { (time, cm) ->
                                DetailRow(time.format(dateTime), units.snowfall(cm))
                            }
                        }
                    }
                    item {
                        DetailSection(stringResource(R.string.wind), collapsible = true, icon = Icons.Rounded.Air) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.Navigation,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .rotate(windArrowRotation(snapshot.current.windDirection)),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column(Modifier.padding(start = 14.dp)) {
                                    Text(
                                        units.windSpeed(snapshot.current.windSpeed),
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        stringResource(windDirectionResource(snapshot.current.windDirection)).replaceFirstChar { it.uppercase(locale) } +
                                            " (${snapshot.current.windDirection}°)",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            OptionalDetailRow(
                                stringResource(R.string.wind_gusts),
                                snapshot.current.displayWindGusts?.let(units::windSpeed),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.daily_wind_speed),
                                today?.let { units.windSpeed(it.windSpeedMax) },
                            )
                            OptionalDetailRow(
                                stringResource(R.string.daily_wind_gusts),
                                today?.windGustsMax?.let(units::windSpeed),
                            )
                            OptionalDetailRow(
                                stringResource(R.string.dominant_wind),
                                today?.dominantWindDirection?.let {
                                    "${stringResource(windDirectionResource(it))} ($it°)"
                                },
                            )
                        }
                    }
                    item {
                        DetailSection(stringResource(R.string.detail_group_sun_moon), collapsible = true, icon = Icons.Rounded.WbSunny) {
                            DetailSection(stringResource(R.string.sun)) {
                                OptionalDetailRow(stringResource(R.string.sunrise), today?.sunrise?.takeLast(5))
                                OptionalDetailRow(stringResource(R.string.sunset), today?.sunset?.takeLast(5))
                                OptionalDetailRow(
                                    stringResource(R.string.daylight_duration),
                                    durationValue(today?.daylightDurationSeconds),
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.sunshine_duration),
                                    durationValue(today?.sunshineDurationSeconds),
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.shortwave_radiation),
                                    today?.shortwaveRadiationSum?.let {
                                        String.format(locale, "%.1f MJ/m²", it)
                                    },
                                )
                            }
                            val moon = remember(snapshot.current.time, snapshot.timezone, location) {
                                runCatching {
                                    val at = LocalDateTime.parse(snapshot.current.time).atZone(ZoneId.of(snapshot.timezone))
                                    MoonCalculator.calculate(at, location.latitude, location.longitude)
                                }.getOrNull()
                            }
                            MoonSection(moon, locale)
                        }
                    }
                    item {
                        DetailSection(stringResource(R.string.detail_group_other), collapsible = true, icon = Icons.Rounded.Speed) {
                            DetailSection(stringResource(R.string.atmosphere)) {
                                DetailRow(stringResource(R.string.humidity), "${snapshot.current.humidity} %")
                                DetailRow(stringResource(R.string.pressure), units.pressure(snapshot.current.pressure))
                                OptionalDetailRow(
                                    stringResource(R.string.surface_pressure),
                                    snapshot.current.surfacePressure?.let(units::pressure),
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.visibility),
                                    snapshot.current.visibilityMeters?.let(units::visibility),
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.uv_index),
                                    snapshot.current.uvIndex?.let { String.format(locale, "%.1f", it) },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.uv_index_max),
                                    today?.uvIndexMax?.let { String.format(locale, "%.1f", it) },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.freezing_level),
                                    snapshot.current.freezingLevelHeightMeters?.let { units.distance(it / 1_000.0) },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.boundary_layer_height),
                                    snapshot.current.boundaryLayerHeightMeters?.let { units.distance(it / 1_000.0) },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.integrated_water_vapour),
                                    snapshot.current.integratedWaterVapour?.let {
                                        String.format(locale, "%.1f kg/m²", it)
                                    },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.lifted_index),
                                    snapshot.current.liftedIndex?.let { String.format(locale, "%.1f", it) },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.convective_inhibition),
                                    snapshot.current.convectiveInhibition?.let {
                                        String.format(locale, "%.0f J/kg", it)
                                    },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.cape),
                                    snapshot.current.cape?.let { String.format(locale, "%.0f J/kg", it) },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.vapour_pressure_deficit),
                                    snapshot.current.vapourPressureDeficit?.let {
                                        String.format(locale, "%.1f kPa", it)
                                    },
                                )
                            }
                            DetailSection(stringResource(R.string.ground)) {
                                OptionalDetailRow(
                                    stringResource(R.string.soil_temperature),
                                    snapshot.current.soilTemperature0Cm?.let(units::temperature),
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.soil_moisture),
                                    snapshot.current.soilMoisture0To1Cm?.let {
                                        String.format(locale, "%.3f m³/m³", it)
                                    },
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.surface_temperature),
                                    snapshot.current.surfaceTemperature?.let(units::temperature),
                                )
                                OptionalDetailRow(
                                    stringResource(R.string.et0_evapotranspiration),
                                    today?.et0?.let(units::precipitation),
                                )
                            }
                        }
                    }
                    snapshot.calculation?.let { calculation ->
                        item {
                            DetailSection(stringResource(R.string.detail_group_sources), collapsible = true, icon = Icons.Rounded.Info) {
                                ForecastCalculationSection(calculation)
                            }
                        }
                    }
                }
            }
        }
    }
    pendingShare?.let { share ->
        WeatherDialog(
            onDismissRequest = { pendingShare = null },
            icon = { Icon(painterResource(R.drawable.ic_ai), contentDescription = null) },
            title = { Text(stringResource(R.string.history_choose_ai_title)) },
            text = {
                Text(
                    stringResource(R.string.history_choose_ai_message, share.archive.location.name, share.archive.days.size),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (historySharing) return@TextButton
                    pendingShare = null
                    shareArchive(share.archive, share.question, share.range)
                }) { Text(stringResource(R.string.history_choose_ai_action)) }
            },
            dismissButton = { TextButton(onClick = { pendingShare = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    val history = (historyState as? HistoryUiState.Content)?.archive
    if (showRangePicker && history != null) {
        HistoryDateRangeDialog(
            bounds = history.periodRange(HistoryPeriod.ALL),
            initialRange = history.periodRange(historyPeriod, customRange),
            onDismiss = { showRangePicker = false },
            onConfirm = { range ->
                customStart = range.start.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                customEnd = range.endInclusive.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                historyPeriod = HistoryPeriod.CUSTOM
                showRangePicker = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryDateRangeDialog(
    bounds: ClosedRange<LocalDate>,
    initialRange: ClosedRange<LocalDate>,
    onDismiss: () -> Unit,
    onConfirm: (ClosedRange<LocalDate>) -> Unit,
) {
    val start = initialRange.start.coerceIn(bounds.start, bounds.endInclusive)
    val end = initialRange.endInclusive.coerceIn(start, bounds.endInclusive)
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = start.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        initialSelectedEndDateMillis = end.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        initialDisplayedMonthMillis = end.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = bounds.start.year..bounds.endInclusive.year,
        selectableDates = remember(bounds) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = historyDateFromUtcMillis(utcTimeMillis) in bounds
            }
        },
    )
    val selected = historyPickerRange(picker.selectedStartDateMillis, picker.selectedEndDateMillis, bounds)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            WithTextScale { TextButton(onClick = { selected?.let(onConfirm) }, enabled = selected != null) {
                Text(stringResource(android.R.string.ok))
            } }
        },
        dismissButton = { WithTextScale { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } } },
    ) {
        DateRangePicker(
            state = picker,
            modifier = Modifier.heightIn(max = LocalConfiguration.current.screenHeightDp.dp * 0.72f),
            title = { WithTextScale { Text(stringResource(R.string.history_custom_period), Modifier.padding(24.dp)) } },
        )
    }
}

internal fun historyDateFromUtcMillis(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

internal fun historyPickerRange(startMillis: Long?, endMillis: Long?, bounds: ClosedRange<LocalDate>): ClosedRange<LocalDate>? {
    val start = startMillis?.let(::historyDateFromUtcMillis) ?: return null
    val end = endMillis?.let(::historyDateFromUtcMillis) ?: return null
    return (start..end).takeIf { start <= end && start in bounds && end in bounds }
}

@Composable
private fun ForecastCalculationSection(calculation: ForecastCalculation) {
    val contributorText = if (calculation.contributorIds.isEmpty()) {
        stringResource(R.string.unavailable)
    } else {
        calculation.contributorIds.joinToString(", ")
    }
    DetailSection(stringResource(R.string.forecast_calculation_title)) {
        DetailRow(
            stringResource(R.string.forecast_calculation_region),
            stringResource(calculation.region.labelResource()),
        )
        DetailRow(
            stringResource(
                if (calculation.calibratedValueCount > 0) R.string.forecast_calculation_applied_method
                else R.string.forecast_calculation_mode,
            ),
            stringResource(calculation.mode.labelResource()),
        )
        calculation.currentSkyModelId?.let { id ->
            DetailRow(stringResource(R.string.forecast_current_sky_source), forecastModelName(id))
        }
        DetailRow(
            stringResource(R.string.forecast_calculation_models),
            stringResource(
                R.string.forecast_calculation_model_count,
                calculation.contributorIds.size,
                calculation.requestedModelIds.size,
            ),
        )
        calculation.truthClass?.let { truthClass ->
            DetailRow(
                stringResource(R.string.forecast_calculation_truth),
                stringResource(truthClass.labelResource()),
            )
        }
        calculation.artifactGeneratedAtEpochSeconds?.let { generatedAt ->
            DetailRow(
                stringResource(R.string.forecast_calculation_artifact),
                stringResource(
                    R.string.forecast_calculation_artifact_value,
                    requireNotNull(calculation.artifactVersion),
                    Instant.ofEpochSecond(generatedAt).toString(),
                ),
            )
        }
        if (calculation.weights.isNotEmpty()) {
            DetailRow(
                stringResource(
                    if (calculation.calibratedValueCount > 0) R.string.forecast_calculation_first_weights
                    else R.string.forecast_calculation_weights,
                ),
                calculation.weights.entries.joinToString(", ") { (modelId, weight) ->
                    "$modelId ${(weight * 100).roundToInt()}%"
                },
            )
        }
        if (calculation.calibratedValueCount > 0) {
            DetailRow(
                stringResource(R.string.forecast_calculation_value_count),
                calculation.calibratedValueCount.toString(),
            )
            DetailRow(
                stringResource(R.string.forecast_calculation_first_sample),
                "${requireNotNull(calculation.calibrationAppliedAt)} · ${requireNotNull(calculation.calibrationVariable)}",
            )
        }
        Text(
            stringResource(R.string.forecast_calculation_contributors),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 11.dp),
        )
        Text(
            contributorText,
            fontSize = 12.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp, bottom = 11.dp),
        )
        calculation.fallbackReason?.let { reason ->
            DetailRow(
                stringResource(R.string.forecast_calculation_fallback),
                stringResource(reason.labelResource()),
            )
        }
        Text(
            stringResource(R.string.forecast_calculation_note),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

private sealed interface HistoryUiState {
    data object Idle : HistoryUiState
    data object Loading : HistoryUiState
    data class Content(val archive: HistoryArchive) : HistoryUiState
    data object Error : HistoryUiState
}

private data class PendingHistoryShare(val archive: HistoryArchive, val question: String, val range: ClosedRange<LocalDate>)

@Composable
private fun HistoryArchiveSection(
    askAi: Boolean,
    state: HistoryUiState,
    units: WeatherUnitFormatter,
    locale: java.util.Locale,
    showDays: Boolean,
    shareError: Boolean,
    sharing: Boolean,
    question: String,
    onQuestion: (String) -> Unit,
    onLoad: () -> Unit,
    onShare: (HistoryArchive, String, ClosedRange<LocalDate>) -> Unit,
    onToggleDays: () -> Unit,
    period: HistoryPeriod,
    customRange: ClosedRange<LocalDate>?,
    onPeriod: (HistoryPeriod) -> Unit,
) {
    val unavailable = stringResource(R.string.unavailable)
    Column {
        when (state) {
            HistoryUiState.Idle -> {
                Text(
                    stringResource(R.string.history_description),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                Button(
                    onClick = onLoad,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.history_load))
                }
            }
            HistoryUiState.Loading -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                Text(stringResource(R.string.history_loading_archive))
            }
            HistoryUiState.Error -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.history_unavailable),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onLoad) { Text(stringResource(R.string.retry)) }
            }
            is HistoryUiState.Content -> {
                val archive = state.archive
                val range = remember(archive, period, customRange) { archive.periodRange(period, customRange) }
                val summary = remember(archive, range) { archive.rangeSummary(range) }
                val dateFormatter = remember(locale) {
                    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HistoryPeriod.entries.forEach { option ->
                        FilterChip(
                            selected = period == option,
                            onClick = { onPeriod(option) },
                            label = { Text(stringResource(option.labelResource())) },
                        )
                    }
                }
                Text(
                    stringResource(
                        R.string.history_period,
                        range.start.format(dateFormatter),
                        range.endInclusive.format(dateFormatter),
                    ),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (askAi) {
                    OutlinedTextField(
                        value = question,
                        enabled = !sharing,
                        onValueChange = onQuestion,
                        label = { Text(stringResource(R.string.history_question)) },
                        placeholder = { Text(stringResource(R.string.history_question_hint)) },
                        supportingText = {
                            Text(stringResource(R.string.history_question_count, question.length, MAX_HISTORY_QUESTION_CHARS))
                        },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                    Button(
                        onClick = { onShare(archive, question, range) },
                        enabled = !sharing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Icon(painterResource(R.drawable.ic_ai), contentDescription = null, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.history_choose_ai_action))
                    }
                    Text(
                        stringResource(R.string.history_ai_share_note, archive.days.size),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (shareError) {
                        Text(
                            stringResource(R.string.history_share_failed),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.history_dates_coverage, summary?.dayCount ?: 0, ChronoUnit.DAYS.between(range.start, range.endInclusive) + 1),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                    if (summary == null) {
                        Text(stringResource(R.string.history_no_period_data), modifier = Modifier.padding(vertical = 12.dp))
                    } else {
                        Row(Modifier.fillMaxWidth()) {
                            GlanceValue(
                                stringResource(R.string.history_total_precipitation) + " · " +
                                    stringResource(R.string.history_coverage, summary.precipitationDayCount, summary.calendarDayCount),
                                summary.totalPrecipitationMm?.let(units::precipitation) ?: unavailable,
                                Modifier.weight(1f),
                            )
                            GlanceValue(
                                stringResource(R.string.history_wet_days),
                                summary.wetDayCount?.let { stringResource(R.string.history_wet_days_value, it) } ?: unavailable,
                                Modifier.weight(1f),
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth()) {
                            GlanceValue(
                                stringResource(R.string.history_average_temperature) + " · " +
                                    stringResource(R.string.history_coverage, summary.temperatureDayCount, summary.calendarDayCount),
                                summary.averageTemperatureC?.let(units::temperature) ?: unavailable,
                                Modifier.weight(1f),
                            )
                            GlanceValue(
                                stringResource(R.string.history_temperature_range) + " · " +
                                    stringResource(R.string.history_temperature_coverage, summary.temperatureMinimumDayCount,
                                        summary.temperatureMaximumDayCount, summary.calendarDayCount),
                                historicalTemperatureRange(summary.minimumTemperatureC, summary.maximumTemperatureC, units, unavailable),
                                Modifier.weight(1f),
                            )
                        }
                        OptionalDetailRow(
                            stringResource(R.string.history_solar_energy) + " · " +
                                stringResource(R.string.history_coverage, summary.solarEnergyDayCount, summary.calendarDayCount),
                            summary.totalSolarEnergyMegajoulesPerSquareMeter?.let {
                                String.format(locale, "%.0f MJ/m²", it)
                            },
                        )
                        OptionalDetailRow(
                            stringResource(R.string.humidity) + " · " +
                                stringResource(R.string.history_coverage, summary.humidityDayCount, summary.calendarDayCount),
                            summary.averageRelativeHumidityPercent?.let { String.format(locale, "%.0f %%", it) },
                        )
                        OptionalDetailRow(
                            stringResource(R.string.wind) + " · " +
                                stringResource(R.string.history_coverage, summary.windDayCount, summary.calendarDayCount),
                            summary.averageWindSpeedMetersPerSecond?.let { units.windSpeed(it * 3.6) },
                        )
                    }
                    OutlinedButton(
                        onClick = onToggleDays,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                    ) {
                        Icon(Icons.Rounded.CalendarToday, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                if (showDays) R.string.history_hide_days else R.string.history_show_days,
                            ),
                        )
                    }
                }
                DetailSection(stringResource(R.string.detail_group_sources), collapsible = true) {
                    Text(stringResource(R.string.history_source_note), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp, lineHeight = 20.sp)
                }
            }
        }
    }
}

internal enum class HistoryPeriod(val dayCount: Long?) {
    LAST_30(30), LAST_365(365), ALL(null), CUSTOM(null),
}

internal fun HistoryArchive.periodRange(
    period: HistoryPeriod,
    customRange: ClosedRange<LocalDate>? = null,
): ClosedRange<LocalDate> {
    if (period == HistoryPeriod.CUSTOM && customRange != null) {
        require(customRange.start <= customRange.endInclusive) { "History range starts after its end." }
        return customRange
    }
    val end = days.maxOf(HistoricalDay::date)
    val start = period.dayCount?.let { end.minusDays(it - 1) } ?: days.minOf(HistoricalDay::date)
    return start..end
}

internal fun HistoryArchive.periodDays(period: HistoryPeriod, customRange: ClosedRange<LocalDate>? = null): List<HistoricalDay> {
    val range = periodRange(period, customRange)
    return days.filter { it.date in range }
}

internal fun HistoryArchive.rangeSummary(range: ClosedRange<LocalDate>): HistorySummary? =
    inDateRange(range.start, range.endInclusive)?.summary()
        ?.copy(calendarDayCount = ChronoUnit.DAYS.between(range.start, range.endInclusive) + 1)

private fun HistoryPeriod.labelResource(): Int = when (this) {
    HistoryPeriod.LAST_30 -> R.string.history_last_30
    HistoryPeriod.LAST_365 -> R.string.history_last_365
    HistoryPeriod.ALL -> R.string.history_all_available
    HistoryPeriod.CUSTOM -> R.string.history_custom_period
}

@Composable
private fun HistoricalDayRow(
    day: HistoricalDay,
    units: WeatherUnitFormatter,
    locale: java.util.Locale,
) {
    val dateFormatter = remember(locale) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    }
    var expanded by rememberSaveable(day.date.toString()) { mutableStateOf(false) }
    val unavailable = stringResource(R.string.unavailable)
    val expansionState = stringResource(if (expanded) R.string.hour_expanded else R.string.hour_collapsed)
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable { expanded = !expanded }
                .semantics { stateDescription = expansionState }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(day.date.format(dateFormatter), fontWeight = FontWeight.Medium)
                Text(
                    historicalTemperatureRange(day.temperatureMinimumC, day.temperatureMaximumC, units, unavailable),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(day.precipitationMm?.let(units::precipitation) ?: unavailable, fontWeight = FontWeight.Medium)
                day.solarEnergyMegajoulesPerSquareMeter?.let {
                    Text(
                        String.format(locale, "%.1f MJ/m²", it),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                }
            }
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp).size(20.dp),
            )
        }
        if (expanded) historicalDayMetrics(day, units, locale).forEach { metric ->
            DetailRow(stringResource(metric.label), metric.value ?: unavailable, historicalMetricIcon(metric.label))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

internal data class HistoricalDayMetric(@param:StringRes val label: Int, val value: String?)

internal fun historicalDayMetrics(day: HistoricalDay, units: WeatherUnitFormatter, locale: java.util.Locale): List<HistoricalDayMetric> = listOf(
    HistoricalDayMetric(R.string.history_average_temperature, day.temperatureMeanC?.let(units::temperature)),
    HistoricalDayMetric(R.string.history_temperature_maximum, day.temperatureMaximumC?.let(units::temperature)),
    HistoricalDayMetric(R.string.history_temperature_minimum, day.temperatureMinimumC?.let(units::temperature)),
    HistoricalDayMetric(R.string.precipitation, day.precipitationMm?.let(units::precipitation)),
    HistoricalDayMetric(R.string.humidity, day.relativeHumidityPercent?.let { String.format(locale, "%.0f %%", it) }),
    HistoricalDayMetric(R.string.history_average_wind, day.windSpeedMetersPerSecond?.let { units.windSpeed(it * 3.6) }),
    HistoricalDayMetric(R.string.history_solar_energy, day.solarEnergyMegajoulesPerSquareMeter?.let { String.format(locale, "%.1f MJ/m²", it) }),
    HistoricalDayMetric(R.string.dew_point, day.dewPointC?.let(units::temperature)),
    HistoricalDayMetric(R.string.wet_bulb_temperature, day.wetBulbTemperatureC?.let(units::temperature)),
    HistoricalDayMetric(R.string.surface_pressure, day.surfacePressureHpa?.let(units::pressure)),
    HistoricalDayMetric(R.string.history_wind_maximum, day.windSpeedMaximumMetersPerSecond?.let { units.windSpeed(it * 3.6) }),
    HistoricalDayMetric(R.string.history_wind_minimum, day.windSpeedMinimumMetersPerSecond?.let { units.windSpeed(it * 3.6) }),
    HistoricalDayMetric(R.string.history_wind_direction, day.windDirectionDegrees?.let { String.format(locale, "%.0f°", it) }),
    HistoricalDayMetric(R.string.history_clear_sky_solar_energy, day.clearSkySolarEnergyMegajoulesPerSquareMeter?.let { String.format(locale, "%.1f MJ/m²", it) }),
    HistoricalDayMetric(R.string.cloud_cover, day.cloudCoverPercent?.let { String.format(locale, "%.0f %%", it) }),
)

internal fun historicalMetricIcon(@StringRes label: Int): ImageVector? = when (label) {
    R.string.history_average_temperature, R.string.history_temperature_maximum, R.string.history_temperature_minimum,
    R.string.dew_point, R.string.wet_bulb_temperature -> Icons.Rounded.Thermostat
    R.string.precipitation, R.string.humidity -> Icons.Rounded.WaterDrop
    R.string.history_average_wind, R.string.history_wind_maximum, R.string.history_wind_minimum -> Icons.Rounded.Air
    R.string.history_wind_direction -> Icons.Rounded.Navigation
    R.string.surface_pressure -> Icons.Rounded.Speed
    R.string.history_solar_energy, R.string.history_clear_sky_solar_energy -> Icons.Rounded.WbSunny
    R.string.cloud_cover -> Icons.Rounded.Cloud
    else -> null
}

internal fun historicalTemperatureRange(minimum: Double?, maximum: Double?, units: WeatherUnitFormatter, unavailable: String): String =
    if (minimum == null && maximum == null) unavailable
    else "${minimum?.let(units::temperature) ?: unavailable} – ${maximum?.let(units::temperature) ?: unavailable}"

@Composable
private fun AtAGlanceSection(
    snapshot: WeatherSnapshot,
    units: WeatherUnitFormatter,
    locale: java.util.Locale,
    referenceTime: String,
) {
    val maximumProbability = maximumPrecipitationProbability(snapshot.hourly, referenceTime)
        ?.let { "$it %" }
    val nextRain = nextWetHour(snapshot.hourly, referenceTime)?.let { nextPrecipitationLabel(it, locale) }
        ?: stringResource(precipitationOutlookResource(snapshot.hourly, referenceTime))
    val condition = conditionFor(snapshot.current.weatherCode, snapshot.current.isDay)
    DetailSection(stringResource(R.string.at_a_glance)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            WeatherIcon(condition.kind, snapshot.current.isDay, contentDescription = null,
                modifier = Modifier.size(40.dp),
                conditionKey = condition.key, weatherCode = condition.weatherCode)
            Column(Modifier.weight(1f)) {
                Text(units.temperature(snapshot.current.temperature), fontSize = 48.sp, lineHeight = 56.sp,
                    fontWeight = FontWeight.Light)
                Text(stringResource(condition.labelResource()), fontSize = 16.sp, lineHeight = 22.sp)
                Text("${stringResource(R.string.feels_like)} ${units.temperature(snapshot.current.feelsLike)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            GlanceValue(stringResource(R.string.precipitation), units.precipitation(snapshot.current.precipitation),
                Modifier.weight(1f), Icons.Rounded.WaterDrop)
            GlanceValue(
                stringResource(R.string.max_precipitation_probability),
                maximumProbability ?: stringResource(R.string.unavailable),
                Modifier.weight(1f),
                Icons.Rounded.WaterDrop,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            GlanceValue(stringResource(R.string.wind), units.windSpeed(snapshot.current.windSpeed),
                Modifier.weight(1f), Icons.Rounded.Air)
            GlanceValue(
                stringResource(R.string.uv_index),
                snapshot.current.uvIndex?.let { String.format(locale, "%.1f", it) }
                    ?: stringResource(R.string.unavailable),
                Modifier.weight(1f),
                Icons.Rounded.WbSunny,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            GlanceValue(stringResource(R.string.next_rain), nextRain, Modifier.weight(1f), Icons.Rounded.WaterDrop)
            GlanceValue(
                stringResource(R.string.freezing_level),
                snapshot.current.freezingLevelHeightMeters?.let { units.distance(it / 1_000.0) }
                    ?: stringResource(R.string.unavailable),
                Modifier.weight(1f),
                Icons.Rounded.Thermostat,
            )
        }
    }
}

@Composable
private fun GlanceValue(label: String, value: String, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Column(modifier.padding(vertical = 10.dp, horizontal = 2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            icon?.let { Icon(it, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.weight(1f))
        }
        Text(
            value,
            fontWeight = FontWeight.Medium,
            fontSize = 17.sp,
            lineHeight = 23.sp,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

internal fun nextWetHour(hourly: List<HourlyWeather>, currentTime: String): HourlyWeather? =
    detailUpcomingHours(hourly, currentTime).firstOrNull { hour ->
        hourlyRainLevel(hour) != HourlyRainLevel.NONE
    }

internal fun precipitationOutlookResource(hourly: List<HourlyWeather>, currentTime: String): Int = when {
    detailUpcomingHours(hourly, currentTime).any { (it.precipitationSpread?.wetModelCount ?: 0) > 0 } ->
        R.string.hour_summary_uncertain
    maximumPrecipitationProbability(hourly, currentTime) == null -> R.string.unavailable
    else -> R.string.no_rain_next_24h
}

internal fun nextPrecipitationLabel(hour: HourlyWeather, locale: java.util.Locale): String? =
    hourlyPrecipitationInterval(hour.time, locale)

internal fun maximumPrecipitationProbability(hourly: List<HourlyWeather>, currentTime: String): Int? {
    val probabilities = detailUpcomingHours(hourly, currentTime).map { it.precipitationProbability ?: return null }
    return probabilities.maxOrNull()
}

private fun detailUpcomingHours(hourly: List<HourlyWeather>, currentTime: String): List<HourlyWeather> {
    val now = runCatching { LocalDateTime.parse(currentTime) }.getOrNull() ?: return emptyList()
    val end = runCatching { now.plusHours(24) }.getOrNull() ?: return emptyList()
    return hourly.asSequence()
        .mapNotNull { hour ->
            val time = hour.localTime ?: return@mapNotNull null
            if (time > now && time <= end) time to hour else null
        }
        .sortedBy { it.first }
        .map { it.second }
        .toList()
}

@Composable
private fun MoonSection(moon: MoonDetails?, locale: java.util.Locale) {
    DetailSection(stringResource(R.string.moon)) {
        if (moon == null) {
            Text(
                stringResource(R.string.unavailable),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            return@DetailSection
        }
        val moonDescription = stringResource(moon.phase.labelResource())
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MoonPhaseCanvas(
                moon,
                Modifier
                    .size(146.dp)
                    .semantics { contentDescription = moonDescription },
            )
            Column(Modifier.padding(start = 18.dp)) {
                Text(moonDescription, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    stringResource(
                        R.string.moon_illumination_value,
                        (moon.illuminatedFraction * 100).roundToInt(),
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(if (moon.waxing) R.string.moon_waxing else R.string.moon_waning),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OptionalDetailRow(stringResource(R.string.moonrise), moon.rise?.format(TIME_FORMATTER))
        OptionalDetailRow(stringResource(R.string.moonset), moon.set?.format(TIME_FORMATTER))
        DetailRow(stringResource(R.string.altitude), "%.1f°".format(locale, moon.altitudeDegrees))
        DetailRow(stringResource(R.string.azimuth), "%.1f°".format(locale, moon.azimuthDegrees))
        DetailRow(stringResource(R.string.next_new_moon), moon.nextNewMoon.formatFor(locale))
        DetailRow(stringResource(R.string.next_full_moon), moon.nextFullMoon.formatFor(locale))
        Text(
            stringResource(R.string.moon_accuracy_note),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

internal data class SnowOutlook(val currentCm: Double?, val peaks: List<Pair<LocalDateTime, Double>>)

internal fun WeatherSnapshot.snowOutlook(now: LocalDateTime?): SnowOutlook? {
    val reference = LocalDateTime.parse(current.time)
    val localNow = now ?: reference
    val cutoff = maxOf(localNow, reference)
    val hourStart = localNow.truncatedTo(ChronoUnit.HOURS)
    val currentCm = current.snowDepthCm?.takeIf { reference.truncatedTo(ChronoUnit.HOURS) == hourStart }
        ?: hourly.singleOrNull { it.localTime == hourStart }?.snowDepthCm
    val peaks = hourly.mapNotNull { hour ->
        val time = hour.localTime ?: return@mapNotNull null
        val cm = hour.snowDepthCm ?: return@mapNotNull null
        if (time > cutoff) time to cm else null
    }.groupBy { it.first.toLocalDate() }.values.map { day -> day.maxBy { it.second } }
    if ((currentCm ?: 0.0) <= 0.0 && peaks.none { it.second > 0.0 }) return null
    return SnowOutlook(currentCm, peaks)
}

@Composable
private fun DetailSection(title: String, collapsible: Boolean = false, icon: ImageVector? = null, content: @Composable () -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    val expansionState = stringResource(if (expanded) R.string.hour_expanded else R.string.hour_collapsed)
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).then(
                if (collapsible) Modifier.clickable { expanded = !expanded }
                    .semantics { stateDescription = expansionState } else Modifier,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            icon?.let { Icon(it, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp)) }
            Text(title, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (collapsible) Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null, modifier = Modifier.size(20.dp))
        }
        if (collapsible) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        if (!collapsible || expanded) {
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, icon: ImageVector? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon?.let {
            Icon(it, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
            fontSize = 14.sp, lineHeight = 20.sp)
        Text(value, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), textAlign = TextAlign.End,
            fontSize = 14.sp, lineHeight = 20.sp)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun OptionalDetailRow(label: String, value: String?) {
    DetailRow(label, value ?: stringResource(R.string.unavailable))
}

@Composable
private fun durationValue(seconds: Double?): String? = seconds?.roundToInt()?.div(60)?.let {
    stringResource(R.string.duration_hours_minutes, it / 60, it % 60)
}

private fun ZonedDateTime.formatFor(locale: java.util.Locale): String = format(
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale),
)

@StringRes
private fun ForecastRegion.labelResource(): Int = when (this) {
    ForecastRegion.CZECHIA -> R.string.forecast_region_czechia
    ForecastRegion.EUROPE -> R.string.forecast_region_europe
    ForecastRegion.NORTH_AMERICA -> R.string.forecast_region_north_america
    ForecastRegion.SOUTH_AMERICA -> R.string.forecast_region_south_america
    ForecastRegion.AFRICA -> R.string.forecast_region_africa
    ForecastRegion.SOUTH_CENTRAL_ASIA -> R.string.forecast_region_south_central_asia
    ForecastRegion.EAST_ASIA -> R.string.forecast_region_east_asia
    ForecastRegion.NORTHERN_ASIA -> R.string.forecast_region_northern_asia
    ForecastRegion.OCEANIA -> R.string.forecast_region_oceania
    ForecastRegion.GLOBAL -> R.string.forecast_region_global
}

@StringRes
private fun ForecastCalculationMode.labelResource(): Int = when (this) {
    ForecastCalculationMode.CALIBRATED -> R.string.forecast_mode_calibrated
    ForecastCalculationMode.DIAGNOSTIC_MEDIAN -> R.string.forecast_mode_diagnostic_median
    ForecastCalculationMode.BEST_MATCH -> R.string.forecast_mode_best_match
}

@StringRes
private fun CalibrationTruthClass.labelResource(): Int = when (this) {
    CalibrationTruthClass.STATION -> R.string.forecast_truth_station
    CalibrationTruthClass.RADAR_GAUGE -> R.string.forecast_truth_radar_gauge
    CalibrationTruthClass.SATELLITE_PRECIPITATION -> R.string.forecast_truth_satellite
    CalibrationTruthClass.REANALYSIS -> R.string.forecast_truth_reanalysis
}

@StringRes
private fun ForecastFallbackReason.labelResource(): Int = when (this) {
    ForecastFallbackReason.INSUFFICIENT_CONTRIBUTORS -> R.string.forecast_fallback_insufficient
    ForecastFallbackReason.PROVIDER_UNAVAILABLE -> R.string.forecast_fallback_provider
}

@StringRes
internal fun MoonPhaseKey.labelResource(): Int = when (this) {
    MoonPhaseKey.NEW_MOON -> R.string.moon_phase_new
    MoonPhaseKey.WAXING_CRESCENT -> R.string.moon_phase_waxing_crescent
    MoonPhaseKey.FIRST_QUARTER -> R.string.moon_phase_first_quarter
    MoonPhaseKey.WAXING_GIBBOUS -> R.string.moon_phase_waxing_gibbous
    MoonPhaseKey.FULL_MOON -> R.string.moon_phase_full
    MoonPhaseKey.WANING_GIBBOUS -> R.string.moon_phase_waning_gibbous
    MoonPhaseKey.LAST_QUARTER -> R.string.moon_phase_last_quarter
    MoonPhaseKey.WANING_CRESCENT -> R.string.moon_phase_waning_crescent
}

private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm")

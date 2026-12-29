package cz.majkey.pocasicesko.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import cz.majkey.pocasicesko.data.CzechLocation
import cz.majkey.pocasicesko.data.DeviceLocationRepository
import cz.majkey.pocasicesko.data.ForecastProgress
import cz.majkey.pocasicesko.data.HistoryArchive
import cz.majkey.pocasicesko.data.TemperatureOutlookPoint
import cz.majkey.pocasicesko.data.TemperatureOutlookRange
import cz.majkey.pocasicesko.data.LocationPermissionException
import cz.majkey.pocasicesko.data.LocationMode
import cz.majkey.pocasicesko.data.SystemLocationDisabledException
import cz.majkey.pocasicesko.data.WeatherHttpException
import cz.majkey.pocasicesko.data.WeatherRepository
import cz.majkey.pocasicesko.data.WeatherSnapshot
import cz.majkey.pocasicesko.data.WeatherWarningsRepository
import cz.majkey.pocasicesko.data.WeatherWarningsResult
import cz.majkey.pocasicesko.data.conditionFor
import cz.majkey.pocasicesko.data.shouldRefreshFollowedLocation
import cz.majkey.pocasicesko.data.withRecentCurrent
import cz.majkey.pocasicesko.locale.AppLocale
import cz.majkey.pocasicesko.monetization.AdsController
import cz.majkey.pocasicesko.monetization.BillingMessage
import cz.majkey.pocasicesko.monetization.EntitlementState
import cz.majkey.pocasicesko.monetization.PremiumBillingController
import cz.majkey.pocasicesko.notification.DailyBriefingScheduler
import cz.majkey.pocasicesko.notification.WeatherAlertScheduler
import cz.majkey.pocasicesko.notification.WeatherAlertSettings
import cz.majkey.pocasicesko.notification.WeatherAlerts
import cz.majkey.pocasicesko.notification.OfficialWarningNotifications
import cz.majkey.pocasicesko.units.MeasurementSystem
import cz.majkey.pocasicesko.units.MeasurementUnits
import cz.majkey.pocasicesko.widget.WeatherWidgetProvider
import cz.majkey.pocasicesko.widget.WidgetConfigActivity
import cz.majkey.pocasicesko.R
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.YearMonth
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil

internal enum class Destination {
    WEATHER,
    MAPS,
}

internal enum class LocationPermissionAction {
    LOAD_LOCATION,
    REQUEST_PERMISSION,
    OPEN_SETTINGS,
}

internal fun locationPermissionAction(
    granted: Boolean,
    permanentlyDenied: Boolean,
): LocationPermissionAction = when {
    granted -> LocationPermissionAction.LOAD_LOCATION
    permanentlyDenied -> LocationPermissionAction.OPEN_SETTINGS
    else -> LocationPermissionAction.REQUEST_PERMISSION
}

private sealed interface WeatherUiState {
    data object Loading : WeatherUiState

    data class Content(
        val snapshot: WeatherSnapshot,
        val location: CzechLocation,
        val fromCache: Boolean,
        val refreshing: Boolean,
        val refreshError: String? = null,
    ) : WeatherUiState

    data class Error(val message: String) : WeatherUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeatherApp(
    repository: WeatherRepository,
    adsController: AdsController?,
    premiumBillingController: PremiumBillingController?,
    paymentsEnabled: Boolean,
    onLanguage: (String) -> Unit,
    initialWarnings: Boolean = false,
    warningsRequests: Int = 0,
) {
    val context = LocalContext.current
    val deviceLocationRepository = remember { DeviceLocationRepository(context) }
    val pagerState = rememberPagerState { Destination.entries.size }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // State saved by a version with more tabs can name a page that no longer exists.
    val destination = Destination.entries.getOrElse(pagerState.currentPage) { Destination.WEATHER }
    val navigationScope = rememberCoroutineScope()
    val notificationSyncMutex = remember { Mutex() }
    suspend fun syncAlerts() = notificationSyncMutex.withLock {
        withContext(Dispatchers.IO) { WeatherAlertScheduler.sync(context.applicationContext) }
    }
    var navigationJob by remember { mutableStateOf<Job?>(null) }
    var radarVisited by remember { mutableStateOf(destination == Destination.MAPS) }
    var radarFullscreen by rememberSaveable { mutableStateOf(false) }
    fun navigateTo(selected: Destination) {
        navigationJob?.cancel()
        navigationJob = navigationScope.launch {
            pagerState.animateScrollToPage(selected.ordinal, animationSpec = tween(320))
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.targetPage }.first { it == Destination.MAPS.ordinal }
        radarVisited = true
    }
    LaunchedEffect(destination) {
        focusManager.clearFocus()
        keyboard?.hide()
    }
    BackHandler(enabled = destination != Destination.WEATHER && !radarFullscreen) {
        navigateTo(Destination.WEATHER)
    }
    BackHandler(enabled = destination == Destination.MAPS && radarFullscreen) {
        radarFullscreen = false
    }
    var location by remember { mutableStateOf(repository.lastLocation()) }
    var locationMode by remember { mutableStateOf(repository.locationMode()) }
    var followedLocationUnavailable by remember { mutableStateOf(false) }
    var followedLocationUpdating by remember { mutableStateOf(locationMode == LocationMode.FOLLOW_DEVICE) }
    var lastFollowLocationAttempt by remember { mutableStateOf<Long?>(null) }
    var backgroundLocationAllowed by remember { mutableStateOf(deviceLocationRepository.hasLocationPermission(true)) }
    val forecastReload = remember { ForecastReload() }
    var showLocationSearch by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showNotificationSettings by rememberSaveable { mutableStateOf(false) }
    var notificationSection by rememberSaveable { mutableStateOf(NotificationSettingsSection.GENERAL) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var appearance by remember { mutableStateOf(AppearanceSettings.load(context)) }
    var showWarnings by rememberSaveable { mutableStateOf(initialWarnings) }
    LaunchedEffect(warningsRequests) { if (warningsRequests > 0) showWarnings = true }
    val warningsRepository = remember { WeatherWarningsRepository(context.applicationContext) }
    val warningsLifecycle = LocalLifecycleOwner.current.lifecycle
    var warnings by remember(location) { mutableStateOf<WeatherWarningsResult?>(null) }
    var warningsRefreshing by remember(location) { mutableStateOf(false) }
    var warningsReloadKey by remember { mutableIntStateOf(0) }
    var alertSettings by remember { mutableStateOf(WeatherAlertSettings.load(context)) }
    var showBackgroundDisclosure by remember { mutableStateOf(WeatherAlertSettings.needsBackgroundDisclosure(context)) }
    var notificationsAllowed by remember { mutableStateOf(WeatherAlertScheduler.notificationsAllowed(context)) }
    var requestedAlertsPermission by rememberSaveable { mutableStateOf(false) }
    var notificationChannelsVersion by remember { mutableIntStateOf(0) }
    val blockedChannels = remember(notificationChannelsVersion) {
        context.getSystemService(NotificationManager::class.java).notificationChannels
            .filter { it.importance == NotificationManager.IMPORTANCE_NONE }.map { it.id }.toSet()
    }
    var widgetIds by remember { mutableStateOf(emptyList<Int>()) }
    var measurementSystem by remember { mutableStateOf(MeasurementUnits.current(context)) }
    var dailyBriefingEnabled by remember {
        mutableStateOf(DailyBriefingScheduler.isEnabled(context))
    }
    var briefingTime by remember { mutableStateOf(DailyBriefingScheduler.time(context)) }
    var exactAlarmsAllowed by remember { mutableStateOf(DailyBriefingScheduler.exactAlarmsAllowed(context)) }
    var state by remember(location) { mutableStateOf<WeatherUiState>(WeatherUiState.Loading) }
    val latestState by rememberUpdatedState(state)
    val forecastLoadFailed = stringResource(R.string.forecast_load_failed)
    val serverError = stringResource(R.string.server_error)
    val serviceUnreachable = stringResource(R.string.service_unreachable)
    val supportUnavailable = stringResource(R.string.support_unavailable)
    val widgetAddUnavailable = stringResource(R.string.widget_add_unavailable)
    var supportError by remember { mutableStateOf<String?>(null) }
    val entitlement = premiumBillingController?.entitlement?.collectAsState()?.value
        ?: EntitlementState.FREE
    val premiumOffers = premiumBillingController?.offers?.collectAsState()?.value.orEmpty()
    val billingMessage = premiumBillingController?.message?.collectAsState()?.value
        ?: BillingMessage.NONE
    val privacyOptionsRequired = adsController?.privacyOptionsRequired?.collectAsState()?.value
        ?: false
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            DailyBriefingScheduler.setEnabled(context, true)
            dailyBriefingEnabled = DailyBriefingScheduler.isEnabled(context)
        }
        notificationsAllowed = WeatherAlertScheduler.notificationsAllowed(context)
        navigationScope.launch { syncAlerts() }
    }
    val alertPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsAllowed = WeatherAlertScheduler.notificationsAllowed(context)
        navigationScope.launch { syncAlerts() }
    }

    fun saveAlertSettings(selected: WeatherAlertSettings) {
        alertSettings = selected.normalized()
        alertSettings.save(context)
        dailyBriefingEnabled = DailyBriefingScheduler.isEnabled(context)
        DailyBriefingScheduler.schedule(context)
        navigationScope.launch { syncAlerts() }
    }

    fun acceptBackgroundChoice(allowed: Boolean) {
        saveAlertSettings(alertSettings.copy(backgroundAlertsAllowed = allowed))
        showBackgroundDisclosure = false
        if (allowed && Build.VERSION.SDK_INT >= 33 && !notificationsAllowed) {
            requestedAlertsPermission = true
            alertPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun setDailyBriefing(enabled: Boolean) {
        if (!enabled) {
            DailyBriefingScheduler.setEnabled(context, false)
            dailyBriefingEnabled = false
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            DailyBriefingScheduler.setEnabled(context, true)
            dailyBriefingEnabled = DailyBriefingScheduler.isEnabled(context)
        }
    }

    fun openSystemNotifications(channel: String? = null) {
        val intent = Intent(if (channel == null) Settings.ACTION_APP_NOTIFICATION_SETTINGS else Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        if (channel != null) intent.putExtra(Settings.EXTRA_CHANNEL_ID, channel)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, supportUnavailable, Toast.LENGTH_LONG).show()
        }
    }

    DisposableEffect(context) {
        val lifecycle = (context.findActivity() as? LifecycleOwner)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationChannelsVersion++
                notificationsAllowed = WeatherAlertScheduler.notificationsAllowed(context)
                navigationScope.launch {
                    syncAlerts()
                    exactAlarmsAllowed = DailyBriefingScheduler.exactAlarmsAllowed(context)
                    DailyBriefingScheduler.schedule(context)
                    widgetIds = AppWidgetManager.getInstance(context).getAppWidgetIds(
                        ComponentName(context, WeatherWidgetProvider::class.java),
                    ).sorted()
                }
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(warningsLifecycle, showLocationSearch) {
        warningsLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                locationMode = repository.locationMode()
                backgroundLocationAllowed = deviceLocationRepository.hasLocationPermission(true)
                val elapsedMillis = SystemClock.elapsedRealtime()
                if (locationMode == LocationMode.FOLLOW_DEVICE && !showLocationSearch &&
                    shouldRefreshFollowedLocation(lastFollowLocationAttempt, elapsedMillis)) {
                    lastFollowLocationAttempt = elapsedMillis
                    followedLocationUpdating = true
                    try {
                        val updatedLocation = repository.refreshFollowedLocation()
                        // Even at the same coordinates, the check needs the newly accepted fix.
                        if (location == updatedLocation) warningsReloadKey++
                        location = updatedLocation
                        followedLocationUnavailable = false
                    } catch (failure: Exception) {
                        if (failure is CancellationException && !currentCoroutineContext().isActive) {
                            lastFollowLocationAttempt = null
                            throw failure
                        }
                        if (failure is LocationPermissionException || failure is SystemLocationDisabledException) {
                            lastFollowLocationAttempt = null
                        }
                        locationMode = repository.locationMode()
                        if (failure is CancellationException) location = repository.lastLocation()
                        followedLocationUnavailable = failure !is CancellationException && locationMode == LocationMode.FOLLOW_DEVICE
                    } finally {
                        followedLocationUpdating = false
                    }
                }
                val content = latestState as? WeatherUiState.Content
                if (content != null && content.location == location &&
                    shouldRefreshWeatherOnResume(content.snapshot.updatedAtEpochMillis, forecastReload.lastAttemptMillis,
                        content.refreshing, System.currentTimeMillis())
                ) forecastReload.request()
                delay(60_000L)
            }
        }
    }

    val requestedLocation = location
    val reloadKey = forecastReload.key
    LaunchedEffect(requestedLocation, reloadKey) {
        val cached = repository.savedForecast(requestedLocation)
        if (requestedLocation != location || reloadKey != forecastReload.key) return@LaunchedEffect
        val refresh = forecastReload.startLoad(requestedLocation, cached?.updatedAtEpochMillis, System.currentTimeMillis())
        state = cached?.let { WeatherUiState.Content(it, requestedLocation, fromCache = true, refreshing = refresh) }
            ?: WeatherUiState.Loading
        if (!refresh) return@LaunchedEffect
        var available = cached
        try {
            val fresh = repository.fetchForecast(requestedLocation, onProgress = { partial, stage ->
                // The saved forecast already blends all models. Replace it only with another full blend.
                if (cached == null || stage == ForecastProgress.ALL_MODELS) withContext(Dispatchers.Main) {
                    val shown = partial.withRecentCurrent(cached)
                    available = shown
                    state = WeatherUiState.Content(shown, requestedLocation, fromCache = false, refreshing = true)
                }
            })
            state = WeatherUiState.Content(fresh, requestedLocation, fromCache = false, refreshing = false)
            WeatherAlerts.evaluateAndNotify(context, requestedLocation, fresh)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val message = when (error) {
                is WeatherHttpException -> serverError
                is java.io.IOException -> serviceUnreachable
                else -> forecastLoadFailed
            }
            state = available?.let {
                WeatherUiState.Content(it, requestedLocation, fromCache = it === cached, refreshing = false, refreshError = message)
            } ?: WeatherUiState.Error(message)
        }
    }

    LaunchedEffect(requestedLocation, reloadKey, warningsReloadKey, warningsLifecycle) {
        // Reading the warning feed competes with the first forecast for the processor. Let a saved forecast show first.
        withTimeoutOrNull(2_000) { snapshotFlow { latestState }.first { it != WeatherUiState.Loading } }
        warningsLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                warningsRefreshing = true
                try {
                    val result = warningsRepository.fetch(requestedLocation, AppLocale.languageTag(context))
                    warnings = result
                    OfficialWarningNotifications.publish(context, requestedLocation, result)
                } finally {
                    warningsRefreshing = false
                }
                val expiry = warnings?.warnings?.mapNotNull { it.expires }?.minOrNull()
                val untilExpiry = expiry?.let { Duration.between(Instant.now(), it).seconds.coerceIn(1, 300) * 1000 } ?: 300_000L
                delay(untilExpiry)
            }
        }
    }

    val content = state as? WeatherUiState.Content
    ReportDrawnWhen { state != WeatherUiState.Loading }
    val snapshot = content?.snapshot
    WeatherTheme(config = appearance, kind = snapshot?.current?.let { conditionFor(it.weatherCode, it.isDay).kind },
        isDay = snapshot?.current?.isDay ?: true) {
        val density = LocalDensity.current
        val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
        var navigationHeightDp by remember { mutableIntStateOf(76) }
        if (showBackgroundDisclosure) WeatherDialog(
            onDismissRequest = { acceptBackgroundChoice(false) },
            title = { Text(stringResource(R.string.notification_background_consent_title)) },
            text = { Text(stringResource(if (locationMode == LocationMode.FOLLOW_DEVICE)
                R.string.location_follow_disclosure else R.string.notification_background_disclosure),
                modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { acceptBackgroundChoice(true) }) {
                Text(stringResource(R.string.notification_background_allow))
            } },
            dismissButton = { TextButton(onClick = { acceptBackgroundChoice(false) }) {
                Text(stringResource(R.string.notification_background_decline))
            } },
        )
        Box(Modifier.fillMaxSize().imePadding()) {
            WeatherBackdrop(snapshot = snapshot, appearance = appearance)
            Scaffold(
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onBackground,
            ) { padding ->
                val direction = LocalLayoutDirection.current
                val bottom = maxOf(navigationHeightDp.dp, padding.calculateBottomPadding())
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize().testTag("main-pages"),
                    beyondViewportPageCount = 1,
                    userScrollEnabled = !radarFullscreen && pagerState.settledPage != Destination.MAPS.ordinal,
                    key = { Destination.entries[it] },
                ) { page ->
                when (Destination.entries[page]) {
                    Destination.WEATHER -> WeatherDestination(
                        state = state,
                        location = location,
                        measurementSystem = measurementSystem,
                        loadHistory = repository::fetchHistory,
                        loadTemperatureOutlook = repository::fetchTemperatureOutlook,
                        padding = PaddingValues(
                            start = padding.calculateStartPadding(direction),
                            top = padding.calculateTopPadding(),
                            end = padding.calculateEndPadding(direction),
                            bottom = bottom + 8.dp,
                        ),
                        onSearch = { showLocationSearch = true },
                        onRetry = { forecastReload.request(location) },
                        onSettings = { showSettings = true },
                        warnings = warnings,
                        onWarnings = { showWarnings = true; warningsReloadKey++ },
                        locationStatus = if (locationMode == LocationMode.FOLLOW_DEVICE) stringResource(when {
                            followedLocationUpdating -> R.string.location_follow_updating
                            followedLocationUnavailable -> R.string.location_follow_unavailable
                            !backgroundLocationAllowed -> R.string.location_follow_foreground_only
                            else -> R.string.location_follow_active
                        }) else null,
                    )

                    Destination.MAPS -> if (radarVisited) MapHubScreen(
                        location = location,
                        padding = padding,
                        fullscreen = radarFullscreen,
                        timezone = content?.takeIf { it.location == location }?.snapshot?.timezone,
                        onToggleFullscreen = { radarFullscreen = !radarFullscreen },
                        active = Destination.MAPS.ordinal in setOf(pagerState.settledPage, pagerState.targetPage),
                        onNavigate = ::navigateTo,
                        bottomInsetDp = ceil((bottom - padding.calculateBottomPadding()).value).toInt(),
                    )
                }
                }
            }
            if (!keyboardVisible && !(destination == Destination.MAPS && radarFullscreen)) FloatingNavigation(
                destination = destination,
                pagePosition = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
                modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged {
                    navigationHeightDp = ceil(it.height / density.density).toInt()
                },
                onDestination = { selected ->
                    if (destination == Destination.MAPS && selected == Destination.WEATHER) {
                        adsController?.maybeShowInterstitial(entitlement) { navigateTo(selected) }
                            ?: navigateTo(selected)
                    } else {
                        navigateTo(selected)
                    }
                },
            )

            if (showLocationSearch) {
                LocationSearchSheet(
                    repository = repository,
                    deviceLocationRepository = deviceLocationRepository,
                    selectedLocation = location,
                    onDismiss = { showLocationSearch = false },
                    onSelect = { selected ->
                        repository.selectLocation(selected)
                        locationMode = LocationMode.FIXED
                        followedLocationUnavailable = false
                        followedLocationUpdating = false
                        location = selected
                        showLocationSearch = false
                    },
                    onFollow = { selected ->
                        locationMode = repository.locationMode()
                        lastFollowLocationAttempt = SystemClock.elapsedRealtime()
                        backgroundLocationAllowed = deviceLocationRepository.hasLocationPermission(true)
                        followedLocationUnavailable = false
                        followedLocationUpdating = false
                        location = selected
                        forecastReload.request(selected)
                        showLocationSearch = false
                    },
                    onFollowModeChanged = {
                        locationMode = repository.locationMode()
                        lastFollowLocationAttempt = null
                        followedLocationUpdating = false
                        followedLocationUnavailable = true
                    },
                )
            }
            if (showWarnings) {
                WeatherWarningsSheet(location, warnings, warningsRefreshing,
                    onRefresh = { warningsReloadKey++ },
                    onOpenSource = { url ->
                        if (Uri.parse(url).scheme == "https") {
                            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            catch (_: ActivityNotFoundException) { Toast.makeText(context, supportUnavailable, Toast.LENGTH_LONG).show() }
                        }
                    },
                    onDismiss = { showWarnings = false }, timezone = snapshot?.timezone)
            }
            if (showNotificationSettings) {
                NotificationSettingsSheet(
                    followDeviceLocation = locationMode == LocationMode.FOLLOW_DEVICE,
                    settings = alertSettings,
                    measurementSystem = measurementSystem,
                    dailyBriefingEnabled = dailyBriefingEnabled,
                    notificationsAllowed = notificationsAllowed,
                    blockedChannels = blockedChannels,
                    onSettingsChange = ::saveAlertSettings,
                    onDailyBriefingChange = ::setDailyBriefing,
                    briefingTime = briefingTime,
                    onBriefingTimeChange = { selected ->
                        briefingTime = selected
                        DailyBriefingScheduler.setTime(context, selected)
                    },
                    exactAlarmsAllowed = exactAlarmsAllowed,
                    onRequestExactAlarms = {
                        if (Build.VERSION.SDK_INT >= 31) {
                            try { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:${context.packageName}"))) }
                            catch (_: ActivityNotFoundException) { Toast.makeText(context, supportUnavailable, Toast.LENGTH_LONG).show() }
                        }
                    },
                    onRequestPermission = {
                        if (Build.VERSION.SDK_INT >= 33 && !requestedAlertsPermission &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            requestedAlertsPermission = true
                            alertPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else openSystemNotifications()
                    },
                    onChannelSettings = ::openSystemNotifications,
                    onBackgroundSettings = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")))
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, supportUnavailable, Toast.LENGTH_LONG).show()
                        }
                    },
                    initialSection = notificationSection,
                    onDismiss = { showNotificationSettings = false; showSettings = true },
                )
            }
            if (showSettings) {
                SettingsSheet(
                    selectedTag = AppLocale.selectedTag(context),
                    selectedMeasurementSystem = measurementSystem,
                    entitlement = entitlement,
                    premiumOffers = premiumOffers,
                    billingMessage = billingMessage,
                    paymentsEnabled = paymentsEnabled,
                    privacyOptionsRequired = privacyOptionsRequired,
                    widgetIds = widgetIds,
                    onLanguage = onLanguage,
                    onMeasurementSystem = { selected ->
                        MeasurementUnits.save(context, selected)
                        measurementSystem = selected
                        WeatherWidgetProvider.updateAll(context)
                    },
                    onNotifications = {
                        showSettings = false
                        notificationSection = NotificationSettingsSection.GENERAL
                        showNotificationSettings = true
                    },
                    onWarningSettings = {
                        showSettings = false
                        notificationSection = NotificationSettingsSection.OFFICIAL
                        showNotificationSettings = true
                    },
                    onAppearance = { showSettings = false; showAppearance = true },
                    onAddWidget = {
                        val manager = AppWidgetManager.getInstance(context)
                        val requested = manager.isRequestPinAppWidgetSupported && manager.requestPinAppWidget(
                            ComponentName(context, WeatherWidgetProvider::class.java),
                            null,
                            null,
                        )
                        supportError = if (requested) null else widgetAddUnavailable
                    },
                    onEditWidget = { widgetId ->
                        widgetIds = AppWidgetManager.getInstance(context).getAppWidgetIds(
                            ComponentName(context, WeatherWidgetProvider::class.java),
                        ).sorted()
                        if (widgetId in widgetIds) {
                            context.startActivity(
                                Intent(context, WidgetConfigActivity::class.java)
                                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
                            )
                        }
                    },
                    onWeatherDataAttribution = {
                        try {
                            context.startActivity(weatherDataIntent())
                            supportError = null
                        } catch (_: ActivityNotFoundException) {
                            supportError = supportUnavailable
                        }
                    },
                    onSupport = {
                        try {
                            supportIntent()?.let(context::startActivity)
                            supportError = null
                        } catch (_: ActivityNotFoundException) {
                            supportError = supportUnavailable
                        }
                    },
                    onLegalPage = { page ->
                        try {
                            context.startActivity(legalIntent(page))
                            supportError = null
                        } catch (_: ActivityNotFoundException) {
                            supportError = supportUnavailable
                        }
                    },
                    supportError = supportError,
                    onPurchase = { premiumBillingController?.launch(it) },
                    onRestorePurchases = { premiumBillingController?.refresh() },
                    onPrivacyOptions = { adsController?.showPrivacyOptions() },
                    onClearBillingMessage = { premiumBillingController?.clearMessage() },
                    onDismiss = { showSettings = false },
                )
            }
            if (showAppearance) {
                AppearanceSheet(
                    selectedAppearance = appearance,
                    onAppearance = { selected ->
                        AppearanceSettings.save(context, selected)
                        appearance = selected
                        WeatherWidgetProvider.updateAll(context)
                    },
                    onDismiss = { showAppearance = false; showSettings = true },
                )
            }
        }
    }
}

@Composable
private fun WeatherDestination(
    state: WeatherUiState,
    location: CzechLocation,
    measurementSystem: MeasurementSystem,
    loadHistory: suspend (CzechLocation) -> HistoryArchive,
    loadTemperatureOutlook: suspend (CzechLocation, TemperatureOutlookRange, YearMonth) -> List<TemperatureOutlookPoint>,
    padding: PaddingValues,
    onSearch: () -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    warnings: WeatherWarningsResult?,
    onWarnings: () -> Unit,
    locationStatus: String? = null,
) {
    when (state) {
        WeatherUiState.Loading -> Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }

        is WeatherUiState.Error -> ErrorState(
            message = state.message,
            padding = padding,
            onSearch = onSearch,
            onRetry = onRetry,
            onSettings = onSettings,
            warnings = warnings,
            onWarnings = onWarnings,
        )

        is WeatherUiState.Content -> ForecastScreen(
            snapshot = state.snapshot,
            location = location,
            padding = padding,
            fromCache = state.fromCache,
            refreshing = state.refreshing,
            refreshError = state.refreshError,
            measurementSystem = measurementSystem,
            loadHistory = loadHistory,
            loadTemperatureOutlook = loadTemperatureOutlook,
            onSearch = onSearch,
            onRefresh = onRetry,
            onSettings = onSettings,
            warnings = warnings,
            onWarnings = onWarnings,
            locationStatus = locationStatus,
        )
    }
}

internal fun navigationIndicatorFraction(pagePosition: Float, direction: LayoutDirection): Float {
    val progress = pagePosition.coerceIn(0f, 1f)
    return if (direction == LayoutDirection.Rtl) 1f - progress else progress
}

@Composable
internal fun FloatingNavigation(
    destination: Destination,
    modifier: Modifier = Modifier,
    pagePosition: () -> Float = { destination.ordinal.toFloat() },
    onDestination: (Destination) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val gap = 4.dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 8.dp, end = 8.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = if (LocalDensity.current.fontScale > 1.3f) 340.dp else 280.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(50))
                .testTag("main-navigation"),
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                modifier = Modifier.height(64.dp).padding(6.dp)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        // The pager drives the pill, including reversals. Tint only the part of each
                        // label inside it so both sides stay readable when a drag stops halfway.
                        val width = (size.width - gap.roundToPx()) / 2f
                        val fraction = navigationIndicatorFraction(pagePosition(), layoutDirection)
                        val start = Offset((size.width - width) * fraction, 0f)
                        val pill = Size(width, size.height)
                        val radius = CornerRadius(size.height / 2f)
                        drawRoundRect(colors.onPrimary, start, pill, radius, blendMode = BlendMode.SrcAtop)
                        drawRoundRect(colors.primary, start, pill, radius, blendMode = BlendMode.DstOver)
                    },
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NavigationItem(
                    selected = destination == Destination.WEATHER,
                    label = stringResource(R.string.nav_weather),
                    icon = { Icon(Icons.Rounded.WbSunny, contentDescription = null) },
                    modifier = Modifier.weight(1f),
                    onClick = { onDestination(Destination.WEATHER) },
                )
                NavigationItem(
                    selected = destination == Destination.MAPS,
                    label = stringResource(R.string.nav_maps),
                    icon = { Icon(Icons.Rounded.Radar, contentDescription = null) },
                    modifier = Modifier.weight(1f),
                    onClick = { onDestination(Destination.MAPS) },
                )
            }
        }
    }
}

@Composable
private fun NavigationItem(
    selected: Boolean,
    label: String,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(50))
            .semantics { contentDescription = label; this.selected = selected; role = Role.Tab },
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(50),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Large text needs the whole width for the label.
            if (LocalDensity.current.fontScale <= 1.3f) {
                icon()
                Spacer(Modifier.width(7.dp))
            }
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 16.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun WeatherBackdrop(snapshot: WeatherSnapshot?, appearance: AppearanceConfig) {
    val rendered = LocalWeatherAppearance.current
    val palette = rendered.palette
    Canvas(Modifier.fillMaxSize()) {
        drawRect(brush = Brush.verticalGradient(palette.background))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.primaryGlow, Color.Transparent),
                center = Offset(size.width * 0.14f, size.height * 0.18f),
                radius = size.width * 0.78f,
            ),
            radius = size.width * 0.78f,
            center = Offset(size.width * 0.14f, size.height * 0.18f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.secondaryGlow, Color.Transparent),
                center = Offset(size.width * 0.9f, size.height * 0.38f),
                radius = size.width * 0.7f,
            ),
            radius = size.width * 0.7f,
            center = Offset(size.width * 0.9f, size.height * 0.38f),
        )
        if (appearance.theme(rendered.dark) == AppAppearance.WEATHER && rendered.dark && snapshot?.current?.isDay == false) {
            NIGHT_STARS.forEach { star ->
                drawCircle(
                    color = Color.White.copy(alpha = star.third),
                    radius = 1.2.dp.toPx(),
                    center = Offset(size.width * star.first, size.height * star.second),
                )
            }
        }
    }
}

@Composable
internal fun ErrorState(
    message: String,
    padding: PaddingValues,
    onSearch: () -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    warnings: WeatherWarningsResult?,
    onWarnings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp)
            .padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.WbSunny, contentDescription = null, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(18.dp))
        Text(stringResource(R.string.forecast_unavailable), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = onSearch) { Text(stringResource(R.string.locations)) }
        Row {
            TextButton(onClick = onSettings) { Text(stringResource(R.string.settings)) }
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
        WarningsAction(warnings, onWarnings)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocationSearchSheet(
    repository: WeatherRepository,
    deviceLocationRepository: DeviceLocationRepository,
    selectedLocation: CzechLocation,
    onDismiss: () -> Unit,
    onSelect: (CzechLocation) -> Unit,
    onFollow: (CzechLocation) -> Unit = onSelect,
    onFollowModeChanged: () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<CzechLocation>()) }
    var favorites by remember { mutableStateOf(repository.favoriteLocations()) }
    var searching by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var locationPermissionPermanentlyDenied by remember { mutableStateOf(false) }
    var pickingPoint by rememberSaveable { mutableStateOf(false) }
    var pinnedSaveError by remember { mutableStateOf<String?>(null) }
    var pendingFollow by rememberSaveable { mutableStateOf(false) }
    var pendingLocationRevision by rememberSaveable { mutableStateOf<Long?>(null) }
    var showFollowDisclosure by rememberSaveable { mutableStateOf(false) }
    var locationLookupJob by remember { mutableStateOf<Job?>(null) }
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locationPermissionRequired = stringResource(R.string.location_permission_required)
    val locationLookupFailed = stringResource(R.string.location_lookup_failed)
    val enableSystemLocation = stringResource(R.string.enable_system_location)
    val favoriteLimit = stringResource(R.string.favorite_limit)
    val searchFailed = stringResource(R.string.search_failed)
    val searchWorldwide = stringResource(R.string.search_in_czechia)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun locationError(failure: Exception): String = when (failure) {
        is LocationPermissionException -> locationPermissionRequired
        is SystemLocationDisabledException -> enableSystemLocation
        else -> locationLookupFailed
    }

    fun cancelLocationLookup() {
        locationLookupJob?.cancel()
        locationLookupJob = null
        locating = false
        pendingLocationRevision = null
    }

    fun selectFixedLocation(selected: CzechLocation) {
        cancelLocationLookup()
        onSelect(selected)
    }

    fun loadDeviceLocation() {
        if (locating) return
        val selectionRevision = pendingLocationRevision ?: return
        if (selectionRevision != repository.locationSelectionRevision() ||
            pendingFollow && repository.locationMode() != LocationMode.FOLLOW_DEVICE) return
        locationLookupJob = scope.launch {
            locating = true
            error = null
            try {
                val follow = pendingFollow
                val fix = deviceLocationRepository.currentFix()
                repository.selectCurrentFix(fix, followDevice = follow, expectedSelectionRevision = selectionRevision)
                // Following can keep the stored place when the fix is nearby.
                if (follow) onFollow(repository.lastLocation()) else onSelect(fix.location)
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = locationError(failure)
            } finally {
                locating = false
            }
        }
    }

    fun toggleFavorite(location: CzechLocation) {
        try {
            repository.toggleFavorite(location)
            favorites = repository.favoriteLocations()
            error = null
        } catch (_: IllegalStateException) {
            error = "$favoriteLimit (12)"
        }
    }

    fun savePinnedLocation(location: CzechLocation) {
        try {
            if (!favorites.containsLocation(location)) repository.toggleFavorite(location)
            favorites = repository.favoriteLocations()
            pinnedSaveError = null
            selectFixedLocation(location)
        } catch (_: IllegalStateException) {
            pinnedSaveError = "$favoriteLimit (12)"
        }
    }

    val backgroundPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        loadDeviceLocation()
    }
    val backgroundSettingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        loadDeviceLocation()
    }

    fun openFollowSettings() {
        if (pendingLocationRevision == null) {
            if (repository.locationMode() != LocationMode.FOLLOW_DEVICE) return
            pendingLocationRevision = repository.locationSelectionRevision()
        }
        pendingFollow = true
        try {
            backgroundSettingsLauncher.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")))
        } catch (_: ActivityNotFoundException) {
            loadDeviceLocation()
        }
    }

    fun continueDeviceLocation() {
        if (pendingLocationRevision != repository.locationSelectionRevision() ||
            pendingFollow && repository.locationMode() != LocationMode.FOLLOW_DEVICE) return
        if (!pendingFollow || deviceLocationRepository.hasLocationPermission(true)) {
            loadDeviceLocation()
        } else if (Build.VERSION.SDK_INT == 29) {
            backgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            openFollowSettings()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) {
            locationPermissionPermanentlyDenied = false
            continueDeviceLocation()
        } else {
            locationPermissionPermanentlyDenied = context.locationPermissionPermanentlyDenied()
            error = locationPermissionRequired
        }
    }

    fun openLocationSettings() {
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}"),
                ),
            )
        }.onFailure { error = locationPermissionRequired }
    }

    fun requestDeviceLocation(follow: Boolean = false) {
        cancelLocationLookup()
        pendingFollow = follow
        pendingLocationRevision = if (follow) repository.beginFollowingLocation().also { onFollowModeChanged() }
            else repository.locationSelectionRevision()
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        when (locationPermissionAction(granted, locationPermissionPermanentlyDenied)) {
            LocationPermissionAction.LOAD_LOCATION -> continueDeviceLocation()
            LocationPermissionAction.OPEN_SETTINGS -> openLocationSettings()
            LocationPermissionAction.REQUEST_PERMISSION -> permissionLauncher.launch(
                LOCATION_PERMISSIONS,
            )
        }
    }

    LaunchedEffect(query) {
        val cleaned = query.trim()
        if (cleaned.length < 2) {
            results = emptyList()
            searching = false
            error = null
            return@LaunchedEffect
        }
        results = emptyList()
        searching = true
        error = null
        delay(350)
        try {
            results = repository.searchLocations(cleaned)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            results = emptyList()
            error = searchFailed
        } finally {
            if (currentCoroutineContext().isActive) searching = false
        }
    }

    WeatherSheet(onDismissRequest = { cancelLocationLookup(); onDismiss() }, sheetState = sheetState) {
        if (pickingPoint) {
            PinnedLocationPicker(
                initialLocation = selectedLocation,
                saveError = pinnedSaveError,
                onBack = {
                    pickingPoint = false
                    pinnedSaveError = null
                },
                onSave = ::savePinnedLocation,
            )
        } else Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 30.dp),
        ) {
            Text(stringResource(R.string.locations), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = searchWorldwide },
                label = { Text(stringResource(R.string.city_or_municipality)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (searching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            )
            Spacer(Modifier.height(12.dp))
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
                if (locationPermissionPermanentlyDenied) {
                    TextButton(onClick = ::openLocationSettings) {
                        Text(stringResource(R.string.open_app_settings))
                    }
                }
            }
            results.forEach { result ->
                LocationRow(
                    location = result,
                    favorite = favorites.containsLocation(result),
                    onSelect = { selectFixedLocation(result) },
                    onFavorite = { toggleFavorite(result) },
                )
            }
            if (!searching && error == null && query.trim().length >= 2 && results.isEmpty()) {
                Text(
                    stringResource(R.string.no_czech_result),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 14.dp),
                )
            }
            Text(stringResource(R.string.location_mode), style = MaterialTheme.typography.titleSmall)
            Column {
                FilterChip(selected = repository.locationMode() == LocationMode.FIXED,
                    onClick = { selectFixedLocation(selectedLocation) },
                    leadingIcon = { Icon(Icons.Rounded.LocationOn, null, Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.location_fixed)) })
                FilterChip(selected = repository.locationMode() == LocationMode.FOLLOW_DEVICE,
                    onClick = { cancelLocationLookup(); showFollowDisclosure = true },
                    leadingIcon = { Icon(Icons.Rounded.MyLocation, null, Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.location_follow)) })
            }
            if (repository.locationMode() == LocationMode.FOLLOW_DEVICE) {
                Text(stringResource(R.string.location_follow_help), style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 12.dp))
                if (!deviceLocationRepository.hasLocationPermission(true)) {
                    Text(stringResource(R.string.location_follow_foreground_only), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { cancelLocationLookup(); openFollowSettings() }) {
                        Text(stringResource(R.string.open_app_settings))
                    }
                }
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { requestDeviceLocation() },
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.use_my_location), fontWeight = FontWeight.SemiBold)
                        Text(
                            stringResource(R.string.location_purpose),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                    if (locating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.dp,
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .clickable {
                        cancelLocationLookup()
                        pinnedSaveError = null
                        pickingPoint = true
                    },
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Map, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(stringResource(R.string.choose_point_on_map), fontWeight = FontWeight.SemiBold)
                        Text(
                            stringResource(R.string.pinned_location_purpose),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.current_location), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    Text(selectedLocation.name, fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = { toggleFavorite(selectedLocation) }) {
                    Icon(
                        imageVector = if (favorites.containsLocation(selectedLocation)) {
                            Icons.Rounded.Star
                        } else {
                            Icons.Rounded.StarBorder
                        },
                        contentDescription = stringResource(R.string.toggle_favorite),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            if (favorites.isNotEmpty()) {
                Text(
                    stringResource(R.string.favorites),
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                favorites.forEach { favorite ->
                    LocationRow(
                        location = favorite,
                        favorite = true,
                        onSelect = { selectFixedLocation(favorite) },
                        onFavorite = { toggleFavorite(favorite) },
                    )
                }
            }

        }
    }
    if (showFollowDisclosure) {
        WeatherDialog(
            onDismissRequest = { showFollowDisclosure = false },
            icon = { Icon(Icons.Rounded.MyLocation, contentDescription = null) },
            title = { Text(stringResource(R.string.location_follow)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.location_follow_disclosure))
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.location_follow_permission_help,
                    if (Build.VERSION.SDK_INT >= 30) context.packageManager.backgroundPermissionOptionLabel.toString()
                    else stringResource(R.string.location_always_allow)))
            } },
            confirmButton = { TextButton(onClick = {
                showFollowDisclosure = false
                requestDeviceLocation(follow = true)
            }) { Text(stringResource(R.string.notification_background_allow)) } },
            dismissButton = { TextButton(onClick = { showFollowDisclosure = false }) {
                Text(stringResource(android.R.string.cancel))
            } },
        )
    }
}

@Composable
private fun LocationRow(
    location: CzechLocation,
    favorite: Boolean,
    onSelect: () -> Unit,
    onFavorite: () -> Unit,
) {
    ListItem(
        headlineContent = {
            Text(location.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = { Text(location.localizedRegion()) },
        leadingContent = { Icon(Icons.Rounded.LocationOn, contentDescription = null) },
        trailingContent = {
            IconButton(onClick = onFavorite) {
                Icon(
                    imageVector = if (favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = stringResource(
                        if (favorite) R.string.remove_favorite else R.string.add_favorite,
                    ),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

private fun List<CzechLocation>.containsLocation(location: CzechLocation): Boolean = any {
    kotlin.math.abs(it.latitude - location.latitude) <= 0.000_001 &&
        kotlin.math.abs(it.longitude - location.longitude) <= 0.000_001
}

private fun Context.locationPermissionPermanentlyDenied(): Boolean {
    val activity = findActivity() ?: return false
    return LOCATION_PERMISSIONS.none(activity::shouldShowRequestPermissionRationale)
}

internal fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_COARSE_LOCATION,
    Manifest.permission.ACCESS_FINE_LOCATION,
)

internal class ForecastReload {
    var key by mutableIntStateOf(0)
        private set
    var lastAttemptMillis: Long? = null
        private set
    private var pendingForce: CzechLocation? = null

    fun request(forceFor: CzechLocation? = null) {
        if (forceFor != null) pendingForce = forceFor
        key++
    }

    fun startLoad(location: CzechLocation, updatedAtMillis: Long?, nowMillis: Long): Boolean {
        val refresh = shouldRefreshWeatherOnLoad(updatedAtMillis, pendingForce == location, nowMillis)
        pendingForce = null
        lastAttemptMillis = if (refresh) nowMillis else null
        return refresh
    }
}

internal fun shouldRefreshWeatherOnResume(
    updatedAtMillis: Long,
    lastAttemptMillis: Long?,
    refreshing: Boolean,
    nowMillis: Long,
): Boolean = !refreshing &&
    (nowMillis - updatedAtMillis !in 0 until FOREGROUND_REFRESH_AGE_MILLIS) &&
    (lastAttemptMillis == null || nowMillis - lastAttemptMillis !in 0 until FOREGROUND_REFRESH_AGE_MILLIS)

internal fun shouldRefreshWeatherOnLoad(updatedAtMillis: Long?, forceRefresh: Boolean, nowMillis: Long): Boolean =
    forceRefresh || updatedAtMillis == null || nowMillis - updatedAtMillis !in 0 until FOREGROUND_REFRESH_AGE_MILLIS

private const val FOREGROUND_REFRESH_AGE_MILLIS = 15 * 60 * 1_000L

private val NIGHT_STARS = listOf(
    Triple(0.12f, 0.11f, 0.34f),
    Triple(0.27f, 0.22f, 0.22f),
    Triple(0.61f, 0.13f, 0.28f),
    Triple(0.78f, 0.25f, 0.2f),
    Triple(0.9f, 0.1f, 0.3f),
    Triple(0.48f, 0.31f, 0.18f),
)

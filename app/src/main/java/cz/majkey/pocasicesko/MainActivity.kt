package cz.majkey.pocasicesko

import android.os.Bundle
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import cz.majkey.pocasicesko.data.WeatherRepository
import cz.majkey.pocasicesko.locale.AppLocale
import cz.majkey.pocasicesko.monetization.AdsController
import cz.majkey.pocasicesko.monetization.PremiumBillingController
import cz.majkey.pocasicesko.ui.WeatherApp
import cz.majkey.pocasicesko.notification.OfficialWarningNotifications

class MainActivity : ComponentActivity() {
    private var adsController: AdsController? = null
    private var premiumBillingController: PremiumBillingController? = null
    private var warningsRequests by mutableIntStateOf(0)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && BuildConfig.DISTRIBUTION_CHANNEL == "play") {
            checkPlayAgeSignalsOnLaunch()
        }
        adsController = if (BuildConfig.MONETIZATION_CONFIGURED) AdsController(this) else null
        premiumBillingController =
            if (BuildConfig.PAYMENTS_ENABLED) PremiumBillingController(this) else null
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val repository = WeatherRepository(applicationContext)
        repository.readSavedForecastAhead(lifecycleScope)
        setContent {
            WeatherApp(
                repository = repository,
                adsController = adsController,
                premiumBillingController = premiumBillingController,
                paymentsEnabled = BuildConfig.PAYMENTS_ENABLED,
                onLanguage = { tag -> AppLocale.set(this, tag) },
                initialWarnings = intent.getBooleanExtra(OfficialWarningNotifications.EXTRA_SHOW_WARNINGS, false),
                warningsRequests = warningsRequests,
            )
        }
        premiumBillingController?.start()
        adsController?.start()
    }

    /** A notification or widget tap reaches the open screen instead of stacking another one. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(OfficialWarningNotifications.EXTRA_SHOW_WARNINGS, false)) warningsRequests++
    }

    override fun onResume() {
        super.onResume()
        premiumBillingController?.start()
    }

    override fun onDestroy() {
        premiumBillingController?.close()
        super.onDestroy()
    }
}

package cz.majkey.pocasicesko.data

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherRepositoryTest {
    private open class TestConnection : HttpURLConnection(URL("https://example.test/")) {
        val disconnected = CountDownLatch(1)
        lateinit var disconnectThread: Thread
        override fun usingProxy() = false
        override fun connect() { connected = true }
        override fun disconnect() {
            connected = false
            disconnectThread = Thread.currentThread()
            disconnected.countDown()
        }
        fun isConnected() = connected
    }

    @Test
    fun cancellationReleasesBlockedHeadersOffTheCancellingThreadAndPreservesTheCause() {
        val parent = Job()
        val cancelled = CancellationException("Location changed")
        val connection = object : TestConnection() {
            override fun getResponseCode(): Int {
                parent.cancel(cancelled)
                assertTrue(disconnected.await(5, TimeUnit.SECONDS))
                assertNotSame(Thread.currentThread(), disconnectThread)
                throw SocketException("Socket closed")
            }
        }
        assertSame(cancelled, assertThrows(CancellationException::class.java) {
            WeatherRepository.requestWeatherJson(connection, parent, 15_000)
        })
    }

    @Test
    fun cancellationBeforeConnectFinishesReleasesTheLateConnectionWithoutRequestingHeaders() {
        val parent = Job()
        val connection = object : TestConnection() {
            override fun connect() {
                parent.cancel()
                assertTrue(disconnected.await(5, TimeUnit.SECONDS))
                super.connect()
            }

            override fun getResponseCode(): Int = throw AssertionError("Unexpected HTTP request")
        }
        assertThrows(CancellationException::class.java) {
            WeatherRepository.requestWeatherJson(connection, parent, 5_000)
        }
        assertFalse(connection.isConnected())
    }

    @Test
    fun cancellationDuringTheLastReadDoesNotReturnAPartialBody() {
        val parent = Job()
        val connection = object : TestConnection() {
            override fun getResponseCode() = HTTP_OK
            override fun getInputStream() = object : InputStream() {
                override fun read(): Int {
                    parent.cancel()
                    assertTrue(disconnected.await(5, TimeUnit.SECONDS))
                    return -1
                }
            }
        }
        assertThrows(CancellationException::class.java) {
            WeatherRepository.requestWeatherJson(connection, parent, 15_000)
        }
    }

    @Test
    fun transportKeepsTheOriginalFailureAndRegionalTimeout() {
        val timeout = SocketTimeoutException()
        val connection = object : TestConnection() {
            override fun getResponseCode(): Int = throw timeout
            override fun disconnect() {
                super.disconnect()
                throw SocketException("Socket already closed")
            }
        }
        val parent = Job()
        assertSame(timeout, assertThrows(SocketTimeoutException::class.java) {
            WeatherRepository.requestWeatherJson(connection, parent, 5_000)
        })
        assertEquals(5_000, connection.connectTimeout)
        assertEquals(5_000, connection.readTimeout)
        assertFalse(connection.isConnected())
        assertTrue(parent.children.none())
    }

    @Test
    fun stageDiagnosticsMeasureMonotonicTimeWithoutLoggingResultsOrExceptionMessages() {
        val lines = mutableListOf<String>()
        var clock = 100L
        val privateData = "https://example.test/?latitude=50.12345&longitude=14.98765 raw-weather-payload"
        val result = loggedForecastStage(
            ForecastFetchStage.BEST_MATCH,
            monotonicMillis = { clock.also { clock += 25 } },
            writeLog = { lines.add(it) },
        ) { privateData }
        assertEquals(privateData, result)
        assertEquals("stage=BEST_MATCH elapsed_ms=25 outcome=ok error=- http_status=-", lines.single())
        val timeout = SocketTimeoutException(privateData)
        val caught = assertThrows(SocketTimeoutException::class.java) {
            loggedForecastStage(
                ForecastFetchStage.MODELS,
                monotonicMillis = { clock.also { clock += 50 } },
                writeLog = { lines.add(it) },
            ) { throw timeout }
        }
        assertSame(timeout, caught)
        assertEquals("stage=MODELS elapsed_ms=50 outcome=failed error=SocketTimeoutException http_status=-", lines.last())
        assertFalse(lines.joinToString().contains(privateData))
    }

    @Test
    fun stageDiagnosticsRecordKnownHttpStatusAndDoNotSwallowCancellation() {
        val lines = mutableListOf<String>()
        val httpError = WeatherHttpException(429)
        assertSame(httpError, assertThrows(WeatherHttpException::class.java) {
            loggedForecastStage(ForecastFetchStage.MODELS, { 0L }, { lines.add(it) }) { throw httpError }
        })
        assertEquals("stage=MODELS elapsed_ms=0 outcome=failed error=WeatherHttpException http_status=429", lines.last())
        val cancelled = CancellationException("Private cancellation context")
        assertSame(cancelled, assertThrows(CancellationException::class.java) {
            loggedForecastStage(ForecastFetchStage.METAR, { 0L }, { lines.add(it) }) { throw cancelled }
        })
        assertEquals("stage=METAR elapsed_ms=0 outcome=cancelled error=CancellationException http_status=-", lines.last())
    }

    @Test
    fun unavailableOptionalStagesAndBrokenLoggingPreserveResults() {
        val lines = mutableListOf<String>()
        assertEquals(null, loggedForecastStage<String?>(ForecastFetchStage.CALIBRATION, { 0L }, { lines.add(it) }) { null })
        assertEquals("stage=CALIBRATION elapsed_ms=0 outcome=unavailable error=- http_status=-", lines.single())
        assertEquals(emptyList<String>(), loggedForecastStage(ForecastFetchStage.CHMI, { 0L }, { lines.add(it) }) { emptyList<String>() })
        assertTrue(lines.last().contains("outcome=unavailable"))
        assertEquals(42, loggedForecastStage(ForecastFetchStage.BLEND, { 0L }, { error("Log failure") }) { 42 })
        val cancelled = CancellationException()
        assertSame(cancelled, assertThrows(CancellationException::class.java) {
            loggedForecastStage(ForecastFetchStage.METAR, { 0L }, { error("Log failure") }) { throw cancelled }
        })
        val fatal = AssertionError("Private fatal context")
        assertSame(fatal, assertThrows(AssertionError::class.java) {
            loggedForecastStage(ForecastFetchStage.BLEND, { 0L }, { lines.add(it) }) { throw fatal }
        })
        assertEquals("stage=BLEND elapsed_ms=0 outcome=failed error=- http_status=-", lines.last())
    }

    @Test
    fun requestsSevenPastDaysAndFourteenForecastDays() {
        val url = WeatherRepository.forecastUrl(CzechLocation("Praha", REGION_PRAGUE, 50.0755, 14.4378))

        for (group in listOf("current", "hourly")) {
            val fields = url.substringAfter("&$group=").substringBefore('&').split(',')
            assertTrue("Missing snow depth in $group", "snow_depth" in fields)
            assertTrue("Missing gusts in $group", "wind_gusts_10m" in fields)
        }
        assertTrue(url.contains("past_days=7"))
        assertTrue(url.contains("forecast_days=14"))
        assertTrue(url.contains("timezone=auto"))
        assertFalse(url.contains("Europe%2FPrague"))
        assertFalse(url.contains("models="))
        listOf(
            "uv_index",
            "freezing_level_height",
            "boundary_layer_height",
            "total_column_integrated_water_vapour",
            "lifted_index",
            "convective_inhibition",
            "soil_temperature_0cm",
            "soil_moisture_0_to_1cm",
            "showers",
            "uv_index_max",
        ).forEach { field -> assertTrue("Missing $field", url.contains(field)) }
    }

    @Test
    fun searchesAndParsesLocationsWorldwide() {
        val url = WeatherRepository.geocodingUrl("Berlin", "en")
        val results = parseLocationSearchResults(
            """
                {
                  "results":[
                    {"name":"Berlin","country_code":"DE","country":"Germany","admin1":"Berlin","latitude":52.52,"longitude":13.405},
                    {"name":"Praha","country_code":"CZ","country":"Czechia","admin1_id":3067695,"admin1":"Capital City of Prague","latitude":50.0755,"longitude":14.4378}
                  ]
                }
            """.trimIndent(),
        )

        assertFalse(url.contains("countryCode="))
        assertEquals(CzechLocation("Berlin", "Berlin", 52.52, 13.405, "DE"), results[0])
        assertEquals(CzechLocation("Praha", REGION_PRAGUE, 50.0755, 14.4378, "CZ"), results[1])
    }

    @Test
    fun recentMeasuredConditionsStayUntilTheStationsAnswerAgain() {
        fun snapshot(temperature: Double, updatedAt: Long) = WeatherSnapshot("Europe/Prague",
            CurrentWeather("2026-12-23T12:00", temperature, temperature, 60, 0.0, 3, 100, 1010.0, 8.0, 270, 12.0, true),
            emptyList(), emptyList(), updatedAt)
        val now = 10 * 60 * 60_000L
        val models = snapshot(1.0, now)
        assertEquals(5.0, models.withRecentCurrent(snapshot(5.0, now - 20 * 60_000L)).current.temperature, 0.0)
        assertEquals(now, models.withRecentCurrent(snapshot(5.0, now - 20 * 60_000L)).updatedAtEpochMillis)
        assertEquals("An old measurement must not pass as current", 1.0,
            models.withRecentCurrent(snapshot(5.0, now - 61 * 60_000L)).current.temperature, 0.0)
        assertEquals(1.0, models.withRecentCurrent(null).current.temperature, 0.0)
    }
}

package cz.majkey.pocasicesko.data

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class CurrentConditionsTest {
    @Test
    fun partialCloudBoundsDoNotRetimestampOrReclassifyAnUnchangedModelSky() {
        val now = Instant.parse("2026-10-12T11:05:00Z")
        val location = CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0)
        for ((nominal, lower) in listOf(13 to 13, 38 to 38, 75 to 63)) {
            val report = observation(location.latitude, location.longitude, now.minusSeconds(300))
                .copy(cloudCoverPercent = nominal, cloudCoverRange = lower..100, isMetarReport = true)
            for (code in 0..3) {
                val model = current(code, 0.0, 85).copy(cloudCoverHigh = 85)
                val fused = fuseCurrentConditions(model, location, listOf(report), now)
                assertEquals(code, fused.weatherCode)
                assertEquals(model.cloudCover, fused.cloudCover)
                assertEquals(model.cloudCoverHigh, fused.cloudCoverHigh)
                assertEquals(model.skyObservationTime, fused.skyObservationTime)
            }
        }
        val model = current(0, 0.0, 0)
        for (cover in listOf(0, 100)) {
            val report = observation(location.latitude, location.longitude, now.minusSeconds(300))
                .copy(cloudCoverPercent = cover, cloudCoverRange = cover..cover)
            val fused = fuseCurrentConditions(model.copy(cloudCover = cover), location, listOf(report), now)
            assertEquals(cloudWeatherCode(cover), fused.weatherCode)
            assertEquals(report.time, fused.skyObservationTime)
        }
        val constrained = observation(location.latitude, location.longitude, now.minusSeconds(300))
            .copy(cloudCoverPercent = 75, cloudCoverRange = 63..100)
        val corrected = fuseCurrentConditions(model, location, listOf(constrained), now)
        assertEquals(63, corrected.cloudCover)
        assertEquals(2, corrected.weatherCode)
        assertEquals(constrained.time, corrected.skyObservationTime)
        val rain = fuseCurrentConditions(model.copy(cloudCover = 85), location,
            listOf(constrained.copy(weatherCode = 61)), now)
        assertEquals(61, rain.weatherCode)
        assertEquals(constrained.time, rain.skyObservationTime)
    }

    @Test
    fun independentObscuredReportsKeepTheirKnownRainAndSnow() {
        // AWC 2026-10-15 reports; only the clear model is synthetic.
        val reports = """[
            {"icaoId":"LFHP","obsTime":1792058400,"qcField":2,"lat":45.075,"lon":3.764,"cover":"OVX"},
            {"icaoId":"WIMM","obsTime":1792058400,"qcField":16,"lat":3.636,"lon":98.874,"cover":"OVX","wxString":"FU"},
            {"icaoId":"SCVD","obsTime":1792058400,"qcField":2,"lat":-39.65,"lon":-73.086,"cover":"OVX","wxString":"+RA"},
            {"icaoId":"BITN","obsTime":1792058400,"qcField":0,"lat":66.218,"lon":-15.336,"cover":"OVX","wxString":"SN RA"},
            {"icaoId":"KLAR","obsTime":1792059720,"qcField":14,"lat":41.3165,"lon":-105.6729,"cover":"OVX","wxString":"-SN BR"}
        ]"""
        val expected = mapOf("LFHP" to SKY_OBSCURED_WEATHER_CODE, "WIMM" to SKY_OBSCURED_WEATHER_CODE,
            "SCVD" to 65, "BITN" to 69, "KLAR" to 71)
        for (report in parseMetarCurrentConditions(reports)) {
            val model = current(0, 0.0, 0)
            val location = CzechLocation(report.stationId, REGION_WORLD, report.latitude, report.longitude)
            val fused = fuseCurrentConditions(model, location, listOf(report), report.time.plusSeconds(60))
            assertEquals(report.stationId, expected.getValue(report.stationId), fused.weatherCode)
            assertEquals(0, fused.cloudCover)
            assertEquals(model.precipitation, fused.precipitation, 0.0)
            assertEquals(report.time, fused.skyObservationTime)
        }
    }

    @Test
    fun obscuredSkySuppressesFalseClearWithoutErasingWetWeather() {
        val now = Instant.parse("2026-10-15T09:35:00Z")
        // AWC WIOO, 2026-10-15 09:30Z. The clear model is a regression counterexample.
        val report = parseMetarCurrentConditions("""[{"icaoId":"WIOO","obsTime":1792056600,
            "lat":-0.151,"lon":109.404,"qcField":16,"wxString":"FU","cover":"OVX",
            "rawOb":"METAR WIOO 150930Z 27008KT 1500 FU VV005 30/26 Q1007 NOSIG"}]""").single()
        val location = CzechLocation("WIOO", REGION_WORLD, report.latitude, report.longitude, "ID")
        for (code in listOf(0, 1, 2, 3, 45, 51, 61, 68, 71, 95, 96, 99)) {
            val model = current(code, 0.3, 10).copy(cloudCoverHigh = 10)
            val fused = fuseCurrentConditions(model, location, listOf(report), now)
            assertEquals(if (code in 0..3) SKY_OBSCURED_WEATHER_CODE else code, fused.weatherCode)
            assertEquals(model.cloudCover, fused.cloudCover)
            assertEquals(model.cloudCoverHigh, fused.cloudCoverHigh)
            assertEquals(model.precipitation, fused.precipitation, 0.0)
            assertEquals(model.time, fused.time)
            assertEquals(if (code in 0..3) report.time else null, fused.skyObservationTime)
        }
        val model = current(0, 0.0, 0)
        for (observation in listOf(report.copy(time = now.minusSeconds(1801)),
            report.copy(latitude = report.latitude + 1))) {
            assertEquals(model, fuseCurrentConditions(model, location, listOf(observation), now))
        }
        val obscured = fuseCurrentConditions(model, location, listOf(report), now)
        for (code in listOf(45, 61, 71)) {
            assertEquals(code, fuseCurrentConditions(model, location,
                listOf(report.copy(weatherCode = code)), now).weatherCode)
        }
        for (cover in listOf(0, 100)) {
            val clearOrCloudy = report.copy(skyObscured = false, cloudCoverPercent = cover)
            assertEquals(cloudWeatherCode(cover), fuseCurrentConditions(obscured,
                location, listOf(clearOrCloudy), now).weatherCode)
        }
        assertThrows(IllegalArgumentException::class.java) { report.copy(cloudCoverPercent = 100) }
    }

    @Test
    fun combinedObservedPrecipitationReplacesClearWithoutInventingAnAmount() {
        val now = Instant.parse("2026-10-12T10:35:00Z")
        val model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 0)
        for ((encoded, expected) in listOf("-DZRA" to 58, "RADZ" to 59, "TSRAGR" to 96)) {
            val report = JSONObject(METAR_CLOUD_REPORT).put("wxString", encoded)
                .put("cover", "BKN")
            val observation = parseMetarCurrentConditions("[$report]").single()
            val location = CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0)
            val fused = fuseCurrentConditions(model, location, listOf(observation), now)
            assertEquals(encoded, expected, fused.weatherCode)
            assertEquals(encoded, model.precipitation, fused.precipitation, 0.0)
            assertEquals(encoded, 63, fused.cloudCover)
            assertEquals(model.weatherCode, fuseCurrentConditions(
                model, location, listOf(observation.copy(time = now.minusSeconds(1_801))), now,
            ).weatherCode)
        }
    }

    @Test
    fun stationSunshineDoesNotEraseModelRainOrInventCloudLayers() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val fused = fuseCurrentConditions(
            model = current(weatherCode = 61, precipitation = 0.4, cloudCover = 100),
            location = CzechLocation("Březnice", REGION_ZLIN, 49.1877, 17.6735),
            observations = listOf(
                observation(49.20, 17.70, now.minusSeconds(600), sunshineSeconds = 600.0),
                observation(49.30, 17.60, now.minusSeconds(900), sunshineSeconds = 540.0),
            ),
            now = now,
        )

        assertEquals(61, fused.weatherCode)
        assertEquals(100, fused.cloudCover)
        assertEquals(null, fused.cloudCoverLow)
        assertEquals(null, fused.cloudCoverMid)
        assertEquals(null, fused.cloudCoverHigh)
        assertEquals(0.4, fused.precipitation, 0.0)
        assertEquals(20.0, fused.temperature, 0.0)
    }

    @Test
    fun recentGaugeTotalsDoNotReplaceCurrentSkyOrModelIntervalAmount() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val model = current(weatherCode = 2, precipitation = 0.4, cloudCover = 50)
        val observations = listOf(
            observation(50.08, 14.44, now.minusSeconds(300), precipitation = 0.3),
            observation(50.10, 14.40, now.minusSeconds(600), precipitation = 0.2),
        )
        val fused = fuseCurrentConditions(
            model = model,
            location = CzechLocation("Praha", REGION_PRAGUE, 50.0755, 14.4378),
            observations = observations,
            now = now,
        )

        assertEquals(model.weatherCode, fused.weatherCode)
        assertEquals(model.cloudCover, fused.cloudCover)
        // A ten-minute station total is not the model's fifteen-minute total.
        assertEquals(model.precipitation, fused.precipitation, 0.0)
        assertEquals(listOf(0.3, 0.2), observations.map { it.precipitation })
        assertEquals(listOf(now.minusSeconds(300), now.minusSeconds(600)), observations.map { it.time })
    }

    @Test
    fun olderGaugeTotalDoesNotOverrideNewerDryMetar() {
        val now = Instant.parse("2026-10-12T10:35:00Z")
        val model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 0)
            .copy(time = "2026-10-12T12:30")
        val gauge = observation(50.002, 14.0, now.minusSeconds(1_800), precipitation = 0.3)
        val report = JSONObject(METAR_CLOUD_REPORT).put("cover", "SKC")
            .put("wxString", JSONObject.NULL)
            .put("rawOb", "METAR LKPR 121030Z 27005KT 9999 SKC 12/08 Q1015")
        val clearMetar = parseMetarCurrentConditions("[$report]").single()

        for (reports in listOf(listOf(clearMetar, gauge), listOf(gauge, clearMetar))) {
            val fused = fuseCurrentConditions(
                model, CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0), reports, now,
            )
            assertEquals(0, fused.weatherCode)
            assertEquals(0, fused.cloudCover)
            assertEquals(model.precipitation, fused.precipitation, 0.0)
            assertEquals(0.3, requireNotNull(gauge.precipitation), 0.0)
            assertEquals(Instant.parse("2026-10-12T10:05:00Z"), gauge.time)
        }
    }

    @Test
    fun staleOrDistantObservationsDoNotChangeModel() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val model = current(weatherCode = 2, precipitation = 0.0, cloudCover = 50)

        val fused = fuseCurrentConditions(
            model = model,
            location = CzechLocation("Praha", REGION_PRAGUE, 50.0755, 14.4378),
            observations = listOf(
                observation(50.08, 14.44, now.minusSeconds(7_200), sunshineSeconds = 600.0),
                observation(48.97, 17.67, now.minusSeconds(300), sunshineSeconds = 600.0),
            ),
            now = now,
        )

        assertEquals(model, fused)
    }

    @Test
    fun delayedStationTemperatureDoesNotTurnTheCurrentSkyClear() {
        val now = Instant.parse("2026-08-29T10:00:00Z")
        val fused = fuseCurrentConditions(
            model = current(weatherCode = 3, precipitation = 0.0, cloudCover = 100),
            location = CzechLocation("Březnice", REGION_ZLIN, 49.1877, 17.6735),
            observations = listOf(
                observation(49.20, 17.70, now.minusSeconds(3_600), sunshineSeconds = 600.0),
            ),
            now = now,
        )

        assertEquals(3, fused.weatherCode)
        assertEquals(20.0, fused.temperature, 0.0)
    }

    @Test
    fun sunshineIsNotATotalCloudCoverMeasurement() {
        val now = Instant.parse("2026-08-29T10:00:00Z")
        val fused = fuseCurrentConditions(
            model = current(weatherCode = 3, precipitation = 0.0, cloudCover = 100),
            location = CzechLocation("Praha", REGION_PRAGUE, 50.0, 14.0),
            observations = listOf(
                observation(50.01, 14.0, now.minusSeconds(300)),
                observation(50.02, 14.0, now.minusSeconds(300)),
                observation(50.03, 14.0, now.minusSeconds(300)),
                observation(50.04, 14.0, now.minusSeconds(300), sunshineSeconds = 600.0),
            ),
            now = now,
        )

        assertEquals(3, fused.weatherCode)
        assertEquals(100, fused.cloudCover)
    }

    @Test
    fun partialWorldwideObservationDoesNotInventPrecipitation() {
        val now = Instant.parse("2026-08-31T20:40:00Z")
        val fused = fuseCurrentConditions(
            model = current(weatherCode = 61, precipitation = 0.4, cloudCover = 100),
            location = CzechLocation("Delhi", "Delhi", 28.6139, 77.209, "IN"),
            observations = listOf(
                CurrentStationObservation(
                    stationId = "VIDP",
                    latitude = 28.567,
                    longitude = 77.117,
                    time = now.minusSeconds(600),
                    temperature = 30.0,
                    humidity = 66,
                    precipitation = null,
                    windSpeed = 9.26,
                    windDirection = 250.0,
                    sunshineSeconds = null,
                    dewPoint = 23.0,
                    pressureHpa = 1_003.0,
                    visibilityMeters = 4_506.1632,
                    cloudCoverPercent = 75,
                ),
            ),
            now = now,
        )

        assertEquals(30.0, fused.temperature, 0.0)
        assertEquals(0.4, fused.precipitation, 0.0)
        assertEquals(1_003.0, fused.pressure, 1e-9)
        assertEquals(4_506.1632, requireNotNull(fused.visibilityMeters), 0.0001)
        // The airport is outside the local sky-condition support radius.
        assertEquals(100, fused.cloudCover)
    }

    @Test
    fun observedCloudCoverCorrectsOnlyDryModelCloudCode() {
        val now = Instant.parse("2026-08-31T20:40:00Z")
        val fused = fuseCurrentConditions(
            model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 0),
            location = CzechLocation("Delhi airport", "Delhi", 28.567, 77.117, "IN"),
            observations = listOf(
                CurrentStationObservation(
                    stationId = "VIDP",
                    latitude = 28.567,
                    longitude = 77.117,
                    time = now.minusSeconds(600),
                    temperature = null,
                    humidity = null,
                    precipitation = null,
                    windSpeed = null,
                    windDirection = null,
                    sunshineSeconds = null,
                    cloudCoverPercent = 75,
                ),
            ),
            now = now,
        )

        assertEquals(2, fused.weatherCode)
        assertEquals(75, fused.cloudCover)
        assertEquals(0.0, fused.precipitation, 0.0)
    }

    @Test
    fun observedCloudCoverUsesProviderSkyCategoryBoundaries() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 0)
        for ((cloudCover, expectedCode) in listOf(19 to 0, 20 to 1, 49 to 1, 50 to 2, 79 to 2, 80 to 3)) {
            val fused = fuseCurrentConditions(
                model,
                CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0),
                listOf(observation(50.001, 14.0, now.minusSeconds(300)).copy(cloudCoverPercent = cloudCover)),
                now,
            )
            assertEquals("cloudCover=$cloudCover", expectedCode, fused.weatherCode)
            assertEquals(cloudCover, fused.cloudCover)
            assertEquals(model.precipitation, fused.precipitation, 0.0)
        }
    }

    @Test
    fun observedTotalCloudCoverInvalidatesModeledLayersThroughJson() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val original = JSONObject(FORECAST_WITH_CLOUD_LAYERS)
        val snapshot = WeatherParser.parseForecast(original.toString(), 0L)
        val model = snapshot.current
        val fused = fuseCurrentConditions(
            model,
            CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0),
            listOf(observation(50.001, 14.0, now.minusSeconds(300)).copy(cloudCoverPercent = 0)),
            now,
        )
        assertEquals(null, fused.cloudCoverLow)
        assertEquals(null, fused.cloudCoverMid)
        assertEquals(null, fused.cloudCoverHigh)

        val corrected = JSONObject(applyCurrentConditionsToForecastJson(original.toString(), fused))
        listOf("cloud_cover_low", "cloud_cover_mid", "cloud_cover_high").forEach { field ->
            assertFalse(corrected.getJSONObject("current").has(field))
        }
        val parsed = WeatherParser.parseForecast(corrected.toString(), 0L)
        assertEquals(snapshot.copy(current = fused), parsed)
        assertEquals(0, parsed.current.weatherCode)
        assertEquals(0, parsed.current.cloudCover)
        assertEquals(null, parsed.current.cloudCoverLow)
        assertEquals(null, parsed.current.cloudCoverMid)
        assertEquals(null, parsed.current.cloudCoverHigh)
        assertEquals(original.getJSONObject("hourly").toString(), corrected.getJSONObject("hourly").toString())
        assertEquals(original.getJSONObject("daily").toString(), corrected.getJSONObject("daily").toString())
    }

    @Test
    fun nearestSkyReportDoesNotBorrowFartherPresentWeather() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val clearStation = observation(50.001, 14.0, now.minusSeconds(300)).copy(
            precipitation = null, cloudCoverPercent = 0,
        )
        val drizzleStation = observation(50.01, 14.0, now.minusSeconds(300)).copy(
            precipitation = null, cloudCoverPercent = 100, weatherCode = 51,
        )
        for (reports in listOf(listOf(clearStation, drizzleStation), listOf(drizzleStation, clearStation))) {
            val fused = fuseCurrentConditions(
                current(weatherCode = 0, precipitation = 0.0, cloudCover = 0),
                CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0),
                reports,
                now,
            )
            assertEquals(0, fused.weatherCode)
            assertEquals(0, fused.cloudCover)
            assertEquals(0.0, fused.precipitation, 0.0)
        }
    }

    @Test
    fun explicitWeatherWithoutCloudCoverDoesNotBorrowAnotherStationsSky() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 38).copy(
            cloudCoverLow = 10, cloudCoverMid = 20, cloudCoverHigh = 0,
        )
        val fused = fuseCurrentConditions(
            model,
            CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0),
            listOf(
                observation(50.001, 14.0, now.minusSeconds(300)).copy(
                    precipitation = null, weatherCode = 51,
                ),
                observation(50.01, 14.0, now.minusSeconds(300)).copy(
                    precipitation = null, cloudCoverPercent = 0,
                ),
            ),
            now,
        )
        assertEquals(51, fused.weatherCode)
        assertEquals(38, fused.cloudCover)
        assertEquals(model.cloudCoverLow, fused.cloudCoverLow)
        assertEquals(model.cloudCoverMid, fused.cloudCoverMid)
        assertEquals(model.cloudCoverHigh, fused.cloudCoverHigh)
        assertEquals(model.precipitation, fused.precipitation, 0.0)
    }

    @Test
    fun stationTemperatureHumidityAndWindDoNotRecalculateModelApparentTemperature() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 0).copy(feelsLike = 19.0)
        for (temperature in listOf(model.temperature, 12.0)) {
            val station = observation(50.001, 14.0, now.minusSeconds(300)).copy(
                temperature = temperature, humidity = 90, windSpeed = 36.0, windDirection = 180.0,
            )
            val fused = fuseCurrentConditions(
                model, CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0), listOf(station), now,
            )
            assertEquals(temperature, fused.temperature, 0.0)
            assertEquals(90, fused.humidity)
            assertEquals(36.0, fused.windSpeed, 1e-9)
            assertEquals(null, fused.displayWindGusts)
            assertEquals(model.feelsLike, fused.feelsLike, 0.0)
            val parsed = WeatherParser.parseForecast(
                applyCurrentConditionsToForecastJson(FORECAST_WITH_CLOUD_LAYERS, fused), 0L,
            )
            assertEquals(model.feelsLike, parsed.current.feelsLike, 0.0)
            assertEquals(null, parsed.current.displayWindGusts)
        }
    }

    @Test
    fun closestFreshLocalGustSurvivesCacheAndDoesNotAverageAwayThePeak() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val model = current(0, 0.0, 0).copy(windGusts = 45.0)
        val location = CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0)
        val near = observation(50.001, 14.0, now).copy(windSpeed = 30.0, windDirection = 180.0, windGusts = 70.0)
        val other = near.copy(latitude = 50.02, windGusts = 55.0)
        val fused = fuseCurrentConditions(model, location, listOf(other, near), now)
        assertEquals(70.0, fused.displayWindGusts)
        val json = applyCurrentConditionsToForecastJson(FORECAST_WITH_CLOUD_LAYERS, fused)
        assertEquals(70.0, WeatherParser.parseForecast(json, 0).current.displayWindGusts)
        val ignored = listOf(near.copy(latitude = 50.2), near.copy(time = now.minusSeconds(1900)),
            near.copy(elevationMeters = 1000.0))
        assertEquals(45.0, fuseCurrentConditions(model, location, ignored, now, 200.0).displayWindGusts)
    }

    @Test
    fun opposingStationWindsKeepScalarSpeedAndExcludeDirectionlessReports() {
        val now = Instant.parse("2026-08-29T09:10:00Z")
        val model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 0)
        val location = CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0)
        val north = observation(50.001, 14.0, now).copy(windSpeed = 10.0, windDirection = 0.0)
        val south = observation(50.002, 14.0, now).copy(windSpeed = 10.0, windDirection = 180.0)
        val directionless = observation(50.003, 14.0, now).copy(windSpeed = 100.0)

        for (reports in listOf(listOf(north, south, directionless), listOf(directionless, south, north))) {
            val fused = fuseCurrentConditions(model, location, reports, now)
            assertEquals(10.0, fused.windSpeed, 1e-9)
        }
        val single = fuseCurrentConditions(model, location, listOf(north, directionless), now)
        assertEquals(10.0, single.windSpeed, 1e-9)
        assertEquals(0, single.windDirection)
        val unsupported = fuseCurrentConditions(model, location, listOf(directionless), now)
        assertEquals(model.windSpeed, unsupported.windSpeed, 0.0)
        assertEquals(model.windDirection, unsupported.windDirection)
    }

    @Test
    fun correctedJsonPreservesTheWholeHourlyForecast() {
        val corrected = JSONObject(
            applyCurrentConditionsToForecastJson(
                """{"current":{"time":"2026-08-29T11:15"},"hourly":{"time":["2026-08-29T10:00","2026-08-29T11:00"],"temperature_2m":[18,19],"relative_humidity_2m":[70,65],"precipitation":[0.2,0.3],"rain":[0.2,0.3],"weather_code":[61,61],"wind_speed_10m":[5,6],"wind_direction_10m":[180,190]}}""",
                current(weatherCode = 0, precipitation = 0.0, cloudCover = 5),
            ),
        )

        assertEquals(0, corrected.getJSONObject("current").getInt("weather_code"))
        assertEquals(0.0, corrected.getJSONObject("current").getDouble("precipitation"), 0.0)
        val hourly = corrected.getJSONObject("hourly")
        assertEquals(61, hourly.getJSONArray("weather_code").getInt(0))
        assertEquals(61, hourly.getJSONArray("weather_code").getInt(1))
        assertEquals(19.0, hourly.getJSONArray("temperature_2m").getDouble(1), 0.0)
        assertEquals(0.3, hourly.getJSONArray("precipitation").getDouble(1), 0.0)
        assertEquals(0.3, hourly.getJSONArray("rain").getDouble(1), 0.0)
    }

    @Test
    fun newlyCompletedTraceGaugeTotalDoesNotInferCurrentRain() {
        val now = Instant.parse("2026-09-07T13:18:00Z")
        val model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 0)
        val trace = observation(50.001, 14.0, now, precipitation = 0.1)
        val fused = fuseCurrentConditions(
            model,
            CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0),
            listOf(
                trace,
                observation(50.01, 14.0, now.minusSeconds(300), precipitation = 0.0),
            ),
            now,
        )
        assertEquals(model.weatherCode, fused.weatherCode)
        assertEquals(model.cloudCover, fused.cloudCover)
        assertEquals(model.precipitation, fused.precipitation, 0.0)
        assertEquals(0.1, requireNotNull(trace.precipitation), 0.0)
        assertEquals(now, trace.time)
    }

    @Test
    fun explicitNearbyDrizzleReportOverridesClearWithoutInventingAmount() {
        val now = Instant.parse("2026-09-07T13:18:00Z")
        val model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 0)
        val report = observation(50.001, 14.0, now.minusSeconds(300)).copy(
            precipitation = null, weatherCode = 51,
        )
        val fused = fuseCurrentConditions(
            model, CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0), listOf(report), now,
        )
        assertEquals(51, fused.weatherCode)
        assertEquals(0.0, fused.precipitation, 0.0)
        val remote = fuseCurrentConditions(
            model, CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0), listOf(report.copy(latitude = 50.3)), now,
        )
        assertEquals(0, remote.weatherCode)
    }

    @Test
    fun gaugeWaterEquivalentBelowFreezingDoesNotInventLiquidRain() {
        val now = Instant.parse("2026-09-07T13:18:00Z")
        val fused = fuseCurrentConditions(
            current(weatherCode = 0, precipitation = 0.0, cloudCover = 0),
            CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0),
            listOf(observation(50.001, 14.0, now.minusSeconds(300), precipitation = 0.1).copy(temperature = -3.0)),
            now,
        )
        assertEquals(0, fused.weatherCode)
        assertEquals(-3.0, fused.temperature, 0.0)
    }

    @Test
    fun oldOrRemoteRainDoesNotOverrideCurrentCondition() {
        val now = Instant.parse("2026-09-07T13:18:00Z")
        val model = current(weatherCode = 0, precipitation = 0.0, cloudCover = 0)
        for (station in listOf(
            observation(50.001, 14.0, now.minusSeconds(3_600), precipitation = 0.3),
            observation(50.3, 14.0, now.minusSeconds(300), precipitation = 0.3),
        )) {
            val fused = fuseCurrentConditions(
                model, CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0), listOf(station), now,
            )
            assertEquals(0, fused.weatherCode)
        }
    }

    @Test
    fun explicitFreshWeatherReportOverridesModeledPhenomenaWithoutInventingAmounts() {
        val now = Instant.parse("2026-09-07T13:18:00Z")
        val location = CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0)
        val report = observation(50.001, 14.0, now.minusSeconds(300)).copy(
            precipitation = null, cloudCoverPercent = 75,
        )
        for ((modelCode, reportedCode) in listOf(61 to 95, 45 to 73, 73 to 66, 95 to 96)) {
            val model = current(weatherCode = modelCode, precipitation = 0.4, cloudCover = 100)
            val fused = fuseCurrentConditions(model, location, listOf(report.copy(weatherCode = reportedCode)), now)

            assertEquals(reportedCode, fused.weatherCode)
            assertEquals(75, fused.cloudCover)
            assertEquals(model.precipitation, fused.precipitation, 0.0)
        }
    }

    @Test
    fun lowerAirportWeatherReportDoesNotDowngradeModeledStormOrHail() {
        val now = Instant.parse("2026-10-12T10:35:00Z")
        val location = CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0)
        for ((modelCode, reportedCode) in listOf(95 to 45, 96 to 61, 99 to 95)) {
            val model = current(modelCode, 0.4, 100)
            val report = observation(50.001, 14.0, now.minusSeconds(300)).copy(
                precipitation = null, weatherCode = reportedCode,
            )
            val fused = fuseCurrentConditions(model, location, listOf(report), now)
            assertEquals(modelCode, fused.weatherCode)
            assertEquals(model.precipitation, fused.precipitation, 0.0)
        }
    }

    @Test
    fun cloudOnlyStaleOrDistantReportsDoNotReplaceModeledPhenomena() {
        val now = Instant.parse("2026-09-07T13:18:00Z")
        val location = CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0)
        val report = observation(50.001, 14.0, now.minusSeconds(300)).copy(
            precipitation = null, cloudCoverPercent = 0, weatherCode = 95,
        )
        for (modelCode in listOf(45, 61, 73, 95)) {
            val model = current(weatherCode = modelCode, precipitation = 0.4, cloudCover = 100)
            for (unsupported in listOf(
                report.copy(weatherCode = null),
                report.copy(time = now.minusSeconds(1_801)),
                report.copy(latitude = 50.1),
            )) {
                val fused = fuseCurrentConditions(model, location, listOf(unsupported), now)
                assertEquals(modelCode, fused.weatherCode)
                assertEquals(model.precipitation, fused.precipitation, 0.0)
            }
        }
    }

    @Test
    fun partialManualCloudReportsDoNotCapModeledTotalOrRemoveUnchangedLayers() {
        val now = Instant.parse("2026-10-12T10:35:00Z")
        for (cover in listOf("FEW", "SCT", "BKN")) {
            val report = JSONObject(METAR_CLOUD_REPORT).put("cover", cover)
            val observation = parseMetarCurrentConditions("[$report]").single()
            for (cloudCover in listOf(85, 100)) {
                val model = current(3, 0.0, cloudCover).copy(
                    cloudCoverLow = 40, cloudCoverMid = 60, cloudCoverHigh = 85,
                )
                val fused = fuseCurrentConditions(
                    model, CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0), listOf(observation), now,
                )
                assertEquals(cover, cloudCover, fused.cloudCover)
                assertEquals(cover, 3, fused.weatherCode)
                assertEquals(model.cloudCoverLow, fused.cloudCoverLow)
                assertEquals(model.cloudCoverMid, fused.cloudCoverMid)
                assertEquals(model.cloudCoverHigh, fused.cloudCoverHigh)
            }
        }
    }

    @Test
    fun manualBrokenCloudCategorySetsOnlyALowerBoundOnTotalCloudAmount() {
        val now = Instant.parse("2026-10-12T10:35:00Z")
        val report = JSONObject(METAR_CLOUD_REPORT).put("cover", "BKN")
        val observation = parseMetarCurrentConditions("[$report]").single()
        for ((modelCover, expected) in listOf(0 to (63 to 2), 100 to (100 to 3))) {
            val model = current(weatherCode = if (modelCover == 0) 0 else 3,
                precipitation = 0.0, cloudCover = modelCover)
            val fused = fuseCurrentConditions(
                model,
                CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0),
                listOf(observation),
                now,
            )
            assertEquals(expected.first, fused.cloudCover)
            assertEquals(expected.second, fused.weatherCode)
            assertEquals(if (modelCover == 0) observation.time else null, fused.skyObservationTime)
        }
    }

    @Test
    fun automatedPartialCloudsRaiseCloudFloorWithoutErasingModeledOvercast() {
        val now = Instant.parse("2026-10-12T10:35:00Z")
        for ((cover, lowerBound) in listOf("FEW" to 13, "SCT" to 38, "BKN" to 63)) {
            val report = JSONObject(METAR_CLOUD_REPORT).put("cover", cover)
                .put("rawOb", "METAR LKPR 121030Z AUTO 29008KT 9999 $cover 12/05 Q1021")
            val observation = parseMetarCurrentConditions("[$report]").single()
            for (modelCover in listOf(0, 85)) {
                val model = current(if (modelCover == 0) 0 else 3, 0.0, modelCover).copy(cloudCoverHigh = modelCover)
                val fused = fuseCurrentConditions(
                    model, CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0), listOf(observation), now,
                )
                assertEquals(maxOf(modelCover, lowerBound), fused.cloudCover)
                if (modelCover == 85) {
                    assertEquals(3, fused.weatherCode)
                    assertEquals(85, fused.cloudCoverHigh)
                } else {
                    assertEquals(null, fused.cloudCoverHigh)
                }
            }
        }
    }

    @Test
    fun ambiguousNearestMetarDoesNotBorrowFartherPresentWeatherOrClouds() {
        val now = Instant.parse("2026-10-12T10:35:00Z")
        val model = current(2, 0.0, 50).copy(cloudCoverHigh = 20)
        val farther = observation(50.01, 14.0, now.minusSeconds(300)).copy(
            precipitation = null, weatherCode = 95, cloudCoverPercent = 100,
        )
        for (encoded in listOf("", "VCTS", "-FZRASN", "UP")) {
            val report = JSONObject(METAR_CLOUD_REPORT).put("lat", 50.001)
                .put("cover", "CAVOK").put("wxString", encoded)
            val nearest = parseMetarCurrentConditions("[$report]").single()
            for (reports in listOf(listOf(nearest, farther), listOf(farther, nearest))) {
                val fused = fuseCurrentConditions(
                    model, CzechLocation("Point", REGION_PRAGUE, 50.0, 14.0), reports, now,
                )
                assertEquals(encoded, model.weatherCode, fused.weatherCode)
                assertEquals(encoded, model.cloudCover, fused.cloudCover)
                assertEquals(model.cloudCoverHigh, fused.cloudCoverHigh)
            }
        }
    }

    @Test
    fun cloudCoverRangesAreBoundedAndContainTheNominalMeasurement() {
        val report = observation(50.0, 14.0, Instant.EPOCH)
        for ((nominal, range) in listOf(
            75 to (88..63), 75 to (-1..75), 75 to (75..101), 75 to (63..74), null to (63..88),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                report.copy(cloudCoverPercent = nominal, cloudCoverRange = range)
            }
        }
    }

    private fun current(
        weatherCode: Int,
        precipitation: Double,
        cloudCover: Int,
    ) = CurrentWeather(
        time = "2026-08-29T11:10",
        temperature = 22.0,
        feelsLike = 22.0,
        humidity = 50,
        precipitation = precipitation,
        weatherCode = weatherCode,
        cloudCover = cloudCover,
        pressure = 1_015.0,
        windSpeed = 5.0,
        windDirection = 270,
        windGusts = 8.0,
        isDay = true,
    )

    private fun observation(
        latitude: Double,
        longitude: Double,
        time: Instant,
        precipitation: Double = 0.0,
        sunshineSeconds: Double? = null,
    ) = CurrentStationObservation(
        stationId = "$latitude,$longitude",
        latitude = latitude,
        longitude = longitude,
        time = time,
        temperature = 20.0,
        humidity = 60,
        precipitation = precipitation,
        windSpeed = null,
        windDirection = null,
        sunshineSeconds = sunshineSeconds,
    )

    companion object {
        private const val METAR_CLOUD_REPORT =
            """{"icaoId":"LKPR","obsTime":1791801000,"temp":12,"qcField":16,"lat":50.0,"lon":14.0}"""
        private val FORECAST_WITH_CLOUD_LAYERS = """
            {
              "timezone":"Europe/Prague","utc_offset_seconds":7200,
              "current":{
                "time":"2026-08-29T11:10","temperature_2m":22,"apparent_temperature":22,
                "relative_humidity_2m":50,"precipitation":0,"weather_code":3,"cloud_cover":100,
                "cloud_cover_low":80,"cloud_cover_mid":65,"cloud_cover_high":40,
                "pressure_msl":1015,"wind_speed_10m":5,"wind_direction_10m":270,"wind_gusts_10m":8,"is_day":1
              },
              "hourly":{
                "time":["2026-08-29T11:00"],"temperature_2m":[19],"relative_humidity_2m":[60],
                "precipitation_probability":[3],"precipitation":[0.3],"weather_code":[61],
                "cloud_cover_low":[80],"cloud_cover_mid":[65],"cloud_cover_high":[40],
                "pressure_msl":[1015],"wind_speed_10m":[5],"wind_direction_10m":[270],"is_day":[1]
              },
              "daily":{
                "time":["2026-08-29"],"weather_code":[61],"temperature_2m_max":[22],"temperature_2m_min":[10],
                "sunrise":["2026-08-29T06:00"],"sunset":["2026-08-29T20:00"],
                "precipitation_sum":[0.3],"precipitation_probability_max":[3],"wind_speed_10m_max":[8]
              }
            }
        """.trimIndent()
    }

    @Test
    fun stationAtAnotherAltitudeCannotReplaceMountainTemperature() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        val location = CzechLocation("Obergurgl", "", 46.8703, 11.0275, "AT")
        val model = CurrentWeather("2026-12-22T13:00", -6.0, -10.0, 80, 0.0, 0, 0, 1013.0, 10.0, 180, 10.0, true, dewPoint = -9.0)
        fun valley(elevation: Double?) = CurrentStationObservation("LOWI", 47.26, 11.344, now, 4.0, 50, null, 20.0, 90.0, null,
            dewPoint = 1.0, elevationMeters = elevation)
        val mountain = fuseCurrentConditions(model, location, listOf(valley(578.0)), now, elevationMeters = 1907.0)
        assertEquals(-6.0, mountain.temperature, 0.0)
        assertEquals(80, mountain.humidity)
        assertEquals(-9.0, mountain.dewPoint!!, 0.0)
        assertEquals("Wind and other values keep their existing rules", 20.0, mountain.windSpeed, 0.0)
        for ((station, place) in listOf(578.0 to 700.0, null to 1907.0, 578.0 to null)) {
            assertEquals(4.0, fuseCurrentConditions(model, location, listOf(valley(station)), now, place).temperature, 0.0)
        }
        val near = valley(1800.0).copy(stationId = "NEAR", longitude = 11.1, latitude = 46.9, temperature = -5.0)
        assertEquals(-5.0, fuseCurrentConditions(model, location, listOf(valley(578.0), near), now, 1907.0).temperature, 0.0)
    }
}

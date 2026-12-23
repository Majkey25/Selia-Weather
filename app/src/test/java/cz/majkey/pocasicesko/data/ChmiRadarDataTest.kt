package cz.majkey.pocasicesko.data

import java.nio.ByteBuffer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChmiRadarDataTest {
    private val now = Instant.parse("2026-12-10T16:13:00Z")
    private val run = Instant.parse("2026-12-10T16:10:00Z")
    private val format = DateTimeFormatter.ofPattern("uuuuMMdd.HHmm", Locale.ROOT).withZone(ZoneOffset.UTC)
    private val observedPrefix = "pacz2gmaps3.z_cappi020."
    private val forecastPrefix = "pacz2gmaps3.fct_z_cappi020."

    @Test fun observationsUseRecentFiveMinuteUtcLinksAndKeepGaps() {
        val index = listOf("1610", "1605", "1610", "1607", "1615", "1550", "1400").joinToString {
            link("${observedPrefix}20261210.$it.0.png")
        } + link("../${observedPrefix}20261210.1600.0.png") + link("${observedPrefix}20261232.1600.0.png")
        assertEquals(listOf("15:50", "16:05", "16:10").map { Instant.parse("2026-12-10T$it:00Z") },
            chmiObservationTimes(index, now))
    }

    @Test fun aWeekLongListingReadsOnlyItsEndUnlessTheOrderChanges() {
        val week = generateSequence(now.minusSeconds(7 * 86_400L)) { it.plusSeconds(300) }.takeWhile { it <= now }
            .map { link("$observedPrefix${format.format(Instant.ofEpochSecond(it.epochSecond / 300 * 300))}.0.png") }.toList()
        val expected = chmiObservationTimes(week.takeLast(40).joinToString(""), now)
        assertTrue(expected.size >= 24)
        assertEquals(expected, chmiObservationTimes(week.joinToString(""), now))
        assertEquals(expected, chmiObservationTimes(week.asReversed().joinToString(""), now))
    }

    @Test fun observedIndexUsesItsOwnLimitAndKeepsLatestRasterForRendering() = runBlocking {
        val requests = mutableListOf<String>()
        val source = ChmiRadarData { url, limit ->
            requests += url
            if (url.endsWith("/")) {
                assertTrue(limit > 325_000)
                (" ".repeat(325_000) + link("${observedPrefix}20261210.1605.0.png") +
                    link("${observedPrefix}20261210.1610.0.png")).encodeToByteArray()
            } else png()
        }
        val observed = source.observations(now)
        assertEquals(NativeRadarSource.CHMI_OBSERVED, observed.source)
        assertEquals(run, observed.horizon)
        assertTrue(source.frameBytes(observed.frames.last()).contentEquals(png()))
        assertEquals(2, requests.size)
    }

    @Test fun invalidLatestArchiveFallsBackToOneCompleteRunWithRealTimes() = runBlocking {
        val preceding = run.minusSeconds(300)
        val source = ChmiRadarData { url, _ ->
            when {
                url.endsWith("/") -> (link("$forecastPrefix${format.format(preceding)}.ft60s10.tar") +
                    link("$forecastPrefix${format.format(run)}.ft60s10.tar")).encodeToByteArray()
                url.contains(format.format(run)) -> ByteArray(1024)
                else -> archive(preceding)
            }
        }
        val forecast = source.nowcast(now)
        assertEquals(NativeRadarSource.CHMI_NOWCAST, forecast.source)
        assertEquals((10..60 step 10).map { preceding.plusSeconds(it * 60L) }, forecast.frames.map { it.validTime })
        assertTrue(forecast.frames.all { it.run == preceding && it.accumulationHours == 0 })
        assertTrue(source.frameBytes(forecast.frames.last()).contentEquals(png()))
    }

    @Test fun archiveRejectsMissingWrongOrCorruptMembers() {
        val valid = archive(run)
        assertEquals((10..60 step 10).map { run.plusSeconds(it * 60L) }, parseChmiForecastTar(valid, run).keys.sorted())
        for (invalid in listOf(
            valid.copyOf(valid.size - 512),
            valid.copyOf().apply { this[0] = 0 },
            archive(run, leads = listOf(10, 20, 30, 40, 50, 50)),
            archive(run, validOffset = 5),
            archive(run, directory = "../"),
            archive(run, pngWidth = 598),
        )) assertThrows(Exception::class.java) { parseChmiForecastTar(invalid, run) }
    }

    @Test fun imageBoundsMatchWebMercatorAndCoverTheDataRectangle() {
        val bounds = chmiRadarImageBounds
        val aspect = radarMercatorX(bounds.east - bounds.west) / (radarMercatorY(bounds.north) - radarMercatorY(bounds.south))
        assertEquals(CHMI_RADAR_WIDTH.toDouble() / CHMI_RADAR_HEIGHT, aspect, 0.001)
        assertTrue(bounds.contains(chmiRadarCoverage))
    }

    @Test fun radarMaskPreservesTheStrongestEchoAndClearsDecorationsAndNoData() {
        val strongest = 0xfffcfcfc.toInt()
        assertEquals(strongest, chmiRadarDataPixel(200, 200, strongest))
        assertEquals(0, chmiRadarDataPixel(200, 81, strongest))
        assertEquals(0, chmiRadarDataPixel(598, 200, strongest))
        assertEquals(0, chmiRadarDataPixel(200, 200, 0xffc4c4c4.toInt()))
        assertEquals(0, chmiRadarDataPixel(200, 200, 0xff000000.toInt()))
    }

    @Test fun stillValidNowcastSurvivesATemporaryRefreshFailure() {
        val frames = (10..60 step 10).map {
            NativeRadarFrame(run.plusSeconds(it * 60L), run, NativeRadarSource.CHMI_NOWCAST)
        }
        val snapshot = NativeRadarSnapshot(NativeRadarMode.FORECAST, NativeRadarSource.CHMI_NOWCAST,
            frames, chmiRadarCoverage, now)
        assertTrue(snapshot.canKeepForecastAt(run.plusSeconds(5 * 60), chmiRadarCoverage))
        assertFalse(snapshot.canKeepForecastAt(run.plusSeconds(60 * 60), chmiRadarCoverage))
    }

    @Test fun czechRadarSupportsOlderLocationsWithoutACountryCode() {
        assertTrue(CzechLocation("Prague", "", 50.0755, 14.4378).chmiRadarCandidate())
        assertFalse(CzechLocation("Berlin", "", 52.52, 13.405).chmiRadarCandidate())
        assertFalse(CzechLocation("Dresden", "", 51.05, 13.74, "DE").chmiRadarCandidate())
    }

    private fun aladinConfig(): String {
        val start = Instant.parse("2026-12-10T12:00:00Z")
        val dataRefs = (0..72).map { format.format(start.plusSeconds(it * 3600L)).replace(".", "") }
        return """
            {"id":"pocasi.srazky",
             "timelines":[{"id":"hourly","startTime":"2026-12-10T12:00:00Z"}],
             "boundingBoxes":[{"id":"main","xmin":11.267,"xmax":19.624,"ymin":48.047,"ymax":51.458}],
             "layers":[{"id":"srazky","type":"image","projection":"EPSG:3857","timeline":"hourly",
                 "boundingBox":"main","dataRefBase":"https://data-provider.chmi.cz/api/data/forecast/aladin/srazky/",
                 "dataParts":[${dataRefs.joinToString(",") { """{"dataRef":"$it"}""" }}]}]}
        """.trimIndent()
    }

    @Test fun aladinRequiresARenderableImageBeforeItWinsTheForecast() = runBlocking {
        val brokenImage = Base64.getEncoder().encodeToString(png(598, 378))
        var checked = false
        var triedBackup = false
        val provider = NativeRadarData { url, _ ->
            when {
                "/map/init/" in url -> aladinConfig().encodeToByteArray()
                "/forecast/aladin/" in url -> """{"img":"data:image/png;base64,$brokenImage"}""".encodeToByteArray()
                else -> { triedBackup = true; throw java.io.IOException("No other source") }
            }
        }
        val result = provider.fetch(NativeRadarMode.FORECAST, chmiRadarCoverage, now, NativeRadarSource.CHMI_ALADIN,
            checkForecastImage = {
                checked = true
                throw java.io.IOException("Image header without pixels")
            })
        assertTrue(checked)
        assertTrue(triedBackup)
        assertTrue(result is NativeRadarResult.Failure)
    }

    @Test fun aladinUsesExactHourlyMapsAndRejectsAnAdvertisedGapOrChangedExtent() {
        val config = aladinConfig()
        val forecast = parseChmiAladinForecast(config, now, NativeRadarSource.CHMI_ALADIN)
        assertEquals(NativeRadarSource.CHMI_ALADIN, forecast.source)
        assertEquals(68, forecast.frames.size)
        assertEquals(Instant.parse("2026-12-10T17:00:00Z"), forecast.frames.first().validTime)
        assertEquals(Instant.parse("2026-12-13T12:00:00Z"), forecast.horizon)
        val clouds = parseChmiAladinForecast(
            config.replace("srazky", "oblacnost"), now, NativeRadarSource.CHMI_ALADIN_CLOUDS,
        )
        assertEquals(0, clouds.source.accumulationHours)
        assertEquals(forecast.frames.map { it.validTime }, clouds.frames.map { it.validTime })
        assertThrows(IllegalArgumentException::class.java) {
            parseChmiAladinForecast(config.replace("""{"dataRef":"202612101800"},""", ""), now, forecast.source)
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseChmiAladinForecast(config.replace("48.047", "47.047"), now, forecast.source)
        }
    }

    private fun link(filename: String) = """<a href="$filename">truncated filename</a>"""

    private fun png(width: Int = CHMI_RADAR_WIDTH, height: Int = CHMI_RADAR_HEIGHT) = ByteBuffer.allocate(57).apply {
        putLong(0x89504e470d0a1a0aUL.toLong())
        putInt(13); putInt(0x49484452); putInt(width); putInt(height)
    }.array()

    private fun archive(
        run: Instant,
        leads: List<Int> = listOf(50, 20, 10, 60, 30, 40),
        validOffset: Int = 0,
        directory: String = "${format.format(run)}/",
        pngWidth: Int = CHMI_RADAR_WIDTH,
    ): ByteArray {
        fun header(name: String, type: Char, size: Int) = ByteArray(512).also {
            name.encodeToByteArray().copyInto(it)
            size.toString(8).padStart(11, '0').encodeToByteArray().copyInto(it, 124)
            it[156] = type.code.toByte()
            val checksum = it.sumOf { byte -> byte.toInt() and 0xff } + 8 * 32
            checksum.toString(8).padStart(6, '0').encodeToByteArray().copyInto(it, 148)
        }
        return header(directory, '5', 0) + leads.flatMap { lead ->
            val valid = format.format(run.plusSeconds((lead + validOffset) * 60L))
            val image = png(pngWidth)
            (header("$directory$forecastPrefix$valid.$lead.png", '0', image.size) + image.copyOf(512)).asList()
        }.toByteArray() + ByteArray(1024)
    }
}

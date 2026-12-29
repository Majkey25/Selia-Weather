package cz.majkey.pocasicesko.data

import java.nio.ByteBuffer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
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

    private fun observationIndex(latest: Instant, count: Int = 24) = (count - 1 downTo 0).joinToString("") {
        link("$observedPrefix${format.format(latest.minusSeconds(300L * it))}.0.png")
    }.encodeToByteArray()

    private fun nowcastIndex(issue: Instant) =
        link("$forecastPrefix${format.format(issue)}.ft60s10.tar").encodeToByteArray()

    @Test fun automaticReturnsReuseOnlyTheCurrentIssueAndKeepItsLoadTime() = runBlocking {
        for (mode in NativeRadarMode.entries) {
            var listings = 0
            var images = 0
            var latest = run
            val provider = NativeRadarData { url, _ ->
                if (url.endsWith("/")) {
                    listings++
                    if (mode == NativeRadarMode.OBSERVED) observationIndex(latest)
                    else nowcastIndex(latest)
                } else {
                    images++
                    if (mode == NativeRadarMode.OBSERVED) png() else archive(latest)
                }
            }
            suspend fun load(at: Instant, reuse: Boolean = true) = (provider.fetch(
                mode, chmiRadarCoverage, at, NativeRadarSource.CHMI_NOWCAST, czechObservations = true,
                allowChmiReuse = reuse,
            ) as NativeRadarResult.Success).snapshot
            val first = load(now, reuse = false)
            repeat(10) { assertEquals(first, load(now.plusSeconds((it + 1) * 4L))) }
            val next = run.plusSeconds(300)
            assertEquals(first, load(next.minusNanos(1)))
            assertTrue(provider.chmiFrameBytes(first.frames.last()).contentEquals(png()))
            assertEquals(1, listings)
            assertEquals(1, images)
            load(now.plusSeconds(1)) // Clock moved back since the return.
            load(now.plusSeconds(2), reuse = false)
            assertEquals(3, listings)
            assertEquals(first.frames, load(next).frames)
            assertEquals(4, listings)
            latest = next
            val fresh = load(next.plusSeconds(1))
            assertEquals(next, fresh.frames.first().run ?: fresh.horizon)
            assertEquals(5, listings)
            assertEquals(2, images)
        }
    }

    @Test fun observationHistoryCanExpireOrFillInWithinTheSameIssue() = runBlocking {
        var count = 25
        val source = ChmiRadarData { url, _ -> if (url.endsWith("/")) observationIndex(run, count) else png() }
        assertEquals(25, source.observations(run).frames.size)
        count = 23
        assertEquals(23, source.observations(now, allowReuse = true).frames.size)
        count = 24
        assertEquals(24, source.observations(now.plusSeconds(1), allowReuse = true).frames.size)
    }

    @Test fun failedOrCancelledRefreshCannotTurnIntoACachedSuccess() = runBlocking {
        var listings = 0
        val source = ChmiRadarData { url, _ ->
            if (!url.endsWith("/")) archive(run) else when (++listings) {
                2 -> throw java.io.IOException()
                4 -> throw CancellationException()
                else -> nowcastIndex(run)
            }
        }
        val first = source.nowcast(now)
        assertThrows(java.io.IOException::class.java) { runBlocking { source.nowcast(now) } }
        assertEquals(first, source.nowcast(now, allowReuse = true))
        assertThrows(CancellationException::class.java) { runBlocking { source.nowcast(now) } }
        assertEquals(first, source.nowcast(now, allowReuse = true))
        assertEquals(5, listings)
    }

    @Test fun aDelayedSuccessCannotUndoAFailedRefreshInTheSameIssue() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var listings = 0
        val source = ChmiRadarData { url, _ ->
            if (!url.endsWith("/")) png() else {
                when (++listings) {
                    1 -> { started.complete(Unit); finish.await() }
                    2 -> throw java.io.IOException()
                }
                observationIndex(run)
            }
        }
        val pending = async { source.observations(now) }
        started.await()
        assertThrows(java.io.IOException::class.java) { runBlocking { source.observations(now) } }
        finish.complete(Unit)
        pending.await()
        source.observations(now.plusSeconds(1), allowReuse = true)
        assertEquals(3, listings)
    }

    @Test fun delayedObservationCannotDisplaceTheCurrentRaster() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var listings = 0
        val source = ChmiRadarData { url, _ ->
            when {
                url.endsWith("/") -> observationIndex(if (++listings == 1) run.minusSeconds(300) else run)
                url.contains("1605.0.png") -> { started.complete(Unit); finish.await(); png() }
                else -> png()
            }
        }
        val pending = async { source.observations(now.minusSeconds(300)) }
        started.await()
        val latest = source.observations(now)
        finish.complete(Unit)
        pending.await()
        assertEquals(latest, source.observations(now.plusSeconds(1), allowReuse = true))
        assertEquals(2, listings)
    }

    @Test fun lateResponseCannotReplaceNewerBytesForTheSameObservation() = checkLateImage(observed = true)

    @Test fun lateResponseCannotReplaceNewerBytesForTheSameForecast() = checkLateImage(observed = false)

    private fun checkLateImage(observed: Boolean) = runBlocking {
        val finish = CompletableDeferred<Unit>()
        var listings = 0
        var downloads = 0
        val source = ChmiRadarData { url, _ ->
            if (url.endsWith("/")) {
                listings++
                if (observed) observationIndex(run)
                else nowcastIndex(run)
            } else {
                val number = ++downloads
                if (number == 1) finish.await()
                val image = png().apply { this[lastIndex] = number.toByte() }
                if (observed) image else archive(run, image = image)
            }
        }
        suspend fun load(at: Instant, reuse: Boolean = false) =
            if (observed) source.observations(at, reuse) else source.nowcast(at, reuse)
        val delayed = async(start = CoroutineStart.UNDISPATCHED) { load(now) }
        val latest = load(now.plusSeconds(1))
        finish.complete(Unit)
        delayed.await()
        val reused = load(now.plusSeconds(2), reuse = true)
        assertEquals(latest, reused)
        assertEquals(2, source.frameBytes(reused.frames.last()).last().toInt())
        assertEquals(2, listings)
        assertEquals(2, downloads)
    }

    @Test fun cancelledDownloadsCannotSupplyTheBytesForARetry() = runBlocking {
        for (observed in listOf(true, false)) {
            var downloads = 0
            val source = ChmiRadarData { url, _ ->
                if (url.endsWith("/")) {
                    if (observed) observationIndex(run)
                    else nowcastIndex(run)
                } else {
                    if (++downloads == 1) currentCoroutineContext().cancel()
                    if (observed) png() else archive(run)
                }
            }
            suspend fun load() = if (observed) source.observations(now) else source.nowcast(now)
            val cancelled = async { load() }
            cancelled.join()
            assertTrue(cancelled.isCancelled)
            load()
            assertEquals(2, downloads)
        }
    }

    @Test fun delayedArchiveCannotEvictEitherRunAcrossRollover() = runBlocking {
        val finish = CompletableDeferred<Unit>()
        var issue = run.minusSeconds(300)
        val source = ChmiRadarData { url, _ ->
            val requested = issue
            if (url.endsWith("/")) nowcastIndex(requested)
            else {
                if (requested < run) finish.await()
                archive(requested)
            }
        }
        val delayed = async(start = CoroutineStart.UNDISPATCHED) { source.nowcast(now.minusSeconds(300)) }
        issue = run
        val previous = source.nowcast(now)
        issue = run.plusSeconds(300)
        val latest = source.nowcast(issue)
        finish.complete(Unit)
        delayed.join()
        assertTrue(delayed.isCancelled)
        assertTrue(source.frameBytes(previous.frames.last()).contentEquals(png()))
        assertTrue(source.frameBytes(latest.frames.last()).contentEquals(png()))
        assertEquals(latest, source.nowcast(issue.plusSeconds(1), allowReuse = true))
    }

    @Test fun observationsDoNotSupersedeAnInFlightArchive() = runBlocking {
        val finish = CompletableDeferred<Unit>()
        val source = ChmiRadarData { url, _ ->
            when {
                url.endsWith(".tar") -> { finish.await(); archive(run) }
                "/fct_" in url -> nowcastIndex(run)
                url.endsWith("/") -> observationIndex(run)
                else -> png()
            }
        }
        val forecast = async(start = CoroutineStart.UNDISPATCHED) { source.nowcast(now) }
        val observed = source.observations(now)
        finish.complete(Unit)
        assertTrue(source.frameBytes(forecast.await().frames.first()).contentEquals(png()))
        assertEquals(observed, source.observations(now.plusSeconds(1), allowReuse = true))
    }

    @Test fun invalidLatestArchiveFallsBackToOneCompleteRunWithRealTimes() = runBlocking {
        val preceding = run.minusSeconds(300)
        var published = false
        val source = ChmiRadarData { url, _ ->
            when {
                url.endsWith("/") -> (link("$forecastPrefix${format.format(preceding)}.ft60s10.tar") +
                    link("$forecastPrefix${format.format(run)}.ft60s10.tar")).encodeToByteArray()
                url.contains(format.format(run)) -> if (published) archive(run) else ByteArray(1024)
                else -> archive(preceding)
            }
        }
        val forecast = source.nowcast(now)
        assertEquals(NativeRadarSource.CHMI_NOWCAST, forecast.source)
        assertEquals((10..60 step 10).map { preceding.plusSeconds(it * 60L) }, forecast.frames.map { it.validTime })
        assertTrue(forecast.frames.all { it.run == preceding && it.accumulationHours == 0 })
        assertTrue(source.frameBytes(forecast.frames.last()).contentEquals(png()))
        published = true
        assertEquals(run, source.nowcast(now.plusSeconds(1), allowReuse = true).frames.first().run)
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
            archive(run, image = png(width = 598)),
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
        image: ByteArray = png(),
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
            (header("$directory$forecastPrefix$valid.$lead.png", '0', image.size) + image.copyOf(512)).asList()
        }.toByteArray() + ByteArray(1024)
    }
}

package cz.majkey.pocasicesko.data

import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryRepositoryTest {
    private val location = CzechLocation("Praha", REGION_PRAGUE, 50.0755, 14.4378, "CZ")
    private val now = Instant.parse("2026-08-30T12:00:00Z")

    @Test
    fun reusesImmutableDaysWithTheCurrentLocationAndFileTime() = runBlocking {
        val directory = Files.createTempDirectory("history-repeat").toFile()
        try {
            val repository = HistoryRepository(directory, fetchText = { SAMPLE_JSON }, now = { now })
            val first = repository.fetch(location)
            assertSame(first.days, repository.fetch(location).days)
            assertThrows(UnsupportedOperationException::class.java) {
                (first.days as MutableList)[0] = first.days.last()
            }

            val file = directory.listFiles()!!.single()
            val modified = now.minusSeconds(60).toEpochMilli()
            assertTrue(file.setLastModified(modified))
            val nearby = location.copy(name = "Nearby", latitude = 50.07551)
            val reread = repository.fetch(nearby)
            assertEquals(first.copy(location = nearby, accessedAtEpochMillis = modified), reread)

            val another = HistoryRepository(directory, fetchText = { error("Unexpected download") }, now = { now })
            val fromDisk = another.fetch(nearby)
            assertNotSame(reread.days, fromDisk.days)
            assertSame(fromDisk.days, another.fetch(nearby).days)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun replacingSameSizeFileWithSameTimeEvictsPreviousContent() = runBlocking {
        val directory = Files.createTempDirectory("history-replace").toFile()
        try {
            val repository = HistoryRepository(directory, fetchText = { SAMPLE_JSON }, now = { now })
            val first = repository.fetch(location)
            val file = directory.listFiles()!!.single()
            val modified = file.lastModified()
            file.writeText(SAMPLE_JSON.replace("-0.77", "-1.77"))
            assertTrue(file.setLastModified(modified))
            assertEquals(-1.77, repository.fetch(location).days.first().temperatureMeanC!!, 0.0)
            file.writeText(SAMPLE_JSON)
            assertTrue(file.setLastModified(modified))
            assertNotSame(first.days, repository.fetch(location).days)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun staleHistoryStillRefreshesAndCannotMaskCorruptOrDeletedFiles() = runBlocking {
        val directory = Files.createTempDirectory("history-disconnect").toFile()
        try {
            var clock = now
            var requests = 0
            val repository = HistoryRepository(directory, fetchText = {
                requests++
                if (requests > 1) throw IOException("offline")
                SAMPLE_JSON
            }, now = { clock })
            val first = repository.fetch(location)
            clock = now.plusSeconds(86_400)
            assertEquals(first, repository.fetch(location))
            assertEquals(1, requests)
            clock = clock.plusSeconds(1)
            assertEquals(first, repository.fetch(location))
            assertEquals(2, requests)

            val file = directory.listFiles()!!.single()
            file.writeText("{}".padEnd(SAMPLE_JSON.length))
            assertTrue(file.setLastModified(now.toEpochMilli()))
            assertThrows(IOException::class.java) { runBlocking { repository.fetch(location) } }
            assertTrue(file.delete())
            assertThrows(IOException::class.java) { runBlocking { repository.fetch(location) } }
            assertEquals(4, requests)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun successfulFetchSurvivesCacheDirectoryFailure() = runBlocking {
        val directory = Files.createTempDirectory("history-cache-failure").toFile()
        try {
            val cache = directory.resolve("history").apply { writeText("keep") }
            val archive = HistoryRepository(cache, fetchText = { SAMPLE_JSON }, now = { now }).fetch(location)

            assertEquals(2, archive.days.size)
            assertEquals(-0.77, archive.days.first().temperatureMeanC!!, 0.0)
            assertEquals(now.toEpochMilli(), archive.accessedAtEpochMillis)
            assertEquals("keep", cache.readText())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun cancelledRefreshPreservesTheLastUsableArchive() = runBlocking {
        val directory = Files.createTempDirectory("history-cancel").toFile()
        try {
            HistoryRepository(directory, fetchText = { SAMPLE_JSON }, now = { now }).fetch(location)
            val cache = directory.listFiles().orEmpty().single()
            cache.setLastModified(now.minusSeconds(172_800).toEpochMilli())
            val refreshJob = Job()
            val repository = HistoryRepository(directory, fetchText = {
                refreshJob.cancel()
                SAMPLE_JSON.replace("-0.77", "19.0")
            }, now = { now })

            assertThrows(CancellationException::class.java) {
                runBlocking { withContext(refreshJob) { repository.fetch(location) } }
            }

            assertEquals(SAMPLE_JSON, cache.readText())
            assertEquals(listOf(cache), directory.listFiles().orEmpty().toList())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun oversizedRefreshKeepsOfflineCacheAndRemovesTemporaryFiles() = runBlocking {
        val directory = Files.createTempDirectory("history-atomic").toFile()
        try {
            HistoryRepository(directory, fetchText = { SAMPLE_JSON }, now = { now }).fetch(location)
            val cache = directory.listFiles().orEmpty().single()
            cache.setLastModified(now.minusSeconds(172_800).toEpochMilli())
            val repository = HistoryRepository(directory, fetchText = {
                SAMPLE_JSON.replace("-0.77", "19.0").padEnd(2_000_001, ' ')
            }, now = { now })

            assertEquals(-0.77, repository.fetch(location).days.first().temperatureMeanC!!, 0.0)
            assertEquals(SAMPLE_JSON, cache.readText())
            assertEquals(listOf(cache), directory.listFiles().orEmpty().toList())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun requestsFiveYearsOnceThenUsesBoundedCache() = runBlocking {
        val cache = Files.createTempDirectory("history-cache").toFile()
        var calls = 0
        var requestedUrl = ""
        val repository = HistoryRepository(cache, fetchText = { url ->
            calls++
            requestedUrl = url
            SAMPLE_JSON
        }, now = { now })

        assertEquals(2, repository.fetch(location).days.size)
        assertEquals(2, repository.fetch(location).days.size)
        assertEquals(1, calls)
        val query = URI(requestedUrl).rawQuery.split('&').associate { parameter ->
            val parts = parameter.split('=', limit = 2)
            parts[0] to URLDecoder.decode(parts[1], StandardCharsets.UTF_8)
        }
        assertEquals("20210829", query["start"])
        assertEquals("20260828", query["end"])
        assertEquals("UTC", query["time-standard"])
        assertEquals("JSON", query["format"])
        assertTrue(query.getValue("parameters").contains("PRECTOTCORR"))
        assertEquals(15, query.getValue("parameters").split(',').size)
        assertTrue(query.getValue("parameters").contains("WS10M_MAX"))
        assertTrue(query.getValue("parameters").contains("T2MDEW"))
        assertEquals(1, cache.listFiles()?.size)
    }

    @Test
    fun fallsBackToStaleValidCacheWhenRefreshFails() = runBlocking {
        val cache = Files.createTempDirectory("history-cache").toFile()
        HistoryRepository(cache, fetchText = { SAMPLE_JSON }, now = { now }).fetch(location)
        cache.listFiles().orEmpty().single().setLastModified(now.minusSeconds(172_800).toEpochMilli())
        val offline = HistoryRepository(
            cache,
            fetchText = { throw IOException("offline") },
            now = { now },
        )

        assertEquals(2, offline.fetch(location).days.size)
    }

    @Test
    fun ignoresLegacyOneYearCacheAfterRangeUpgrade() = runBlocking {
        val cache = Files.createTempDirectory("history-cache-upgrade").toFile()
        val legacy = cache.resolve("power_50.0755_14.4378.json")
        legacy.writeText(SAMPLE_JSON)
        legacy.setLastModified(now.toEpochMilli())
        var calls = 0
        val repository = HistoryRepository(
            cache,
            fetchText = {
                calls++
                SAMPLE_JSON
            },
            now = { now },
        )

        repository.fetch(location)

        assertEquals(1, calls)
    }

    @Test
    fun refreshesSevenParameterCacheButKeepsItAsOfflineFallback() = runBlocking {
        val directory = Files.createTempDirectory("history-parameters-upgrade").toFile()
        try {
            val legacy = directory.resolve("power_5y_50.0755_14.4378.json")
            legacy.writeText(SAMPLE_JSON)
            legacy.setLastModified(now.toEpochMilli())
            var calls = 0
            val offline = HistoryRepository(directory, fetchText = {
                calls++
                throw IOException("offline")
            }, now = { now })
            assertEquals(2, offline.fetch(location).days.size)
            assertEquals(1, calls)
            assertEquals(SAMPLE_JSON, legacy.readText())

            HistoryRepository(directory, fetchText = { SAMPLE_JSON }, now = { now }).fetch(location)
            assertTrue(directory.resolve("power_5y_v2_50.0755_14.4378.json").isFile)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun propagatesNetworkAndMalformedPayloadWithoutCache() {
        val networkCache = Files.createTempDirectory("history-network").toFile()
        val malformedCache = Files.createTempDirectory("history-malformed").toFile()

        assertThrows(IOException::class.java) {
            runBlocking {
                HistoryRepository(networkCache, fetchText = { throw IOException("offline") }, now = { now })
                    .fetch(location)
            }
        }
        assertThrows(JSONException::class.java) {
            runBlocking {
                HistoryRepository(malformedCache, fetchText = { "{}" }, now = { now }).fetch(location)
            }
        }
    }

    private companion object {
        val SAMPLE_JSON = """
            {
              "properties": {"parameter": {
                "T2M": {"20260101": -0.77, "20260102": -0.96},
                "T2M_MAX": {"20260101": 0.57, "20260102": 1.34},
                "T2M_MIN": {"20260101": -2.76, "20260102": -3.66},
                "PRECTOTCORR": {"20260101": 0.0, "20260102": 0.66},
                "RH2M": {"20260101": 85.81, "20260102": 85.93},
                "WS10M": {"20260101": 9.29, "20260102": 9.78},
                "ALLSKY_SFC_SW_DWN": {"20260101": 1.0, "20260102": 2.03}
              }},
              "header": {"api": {"version": "v2.9.7"}, "fill_value": -999.0}
            }
        """.trimIndent()
    }
}

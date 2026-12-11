package cz.majkey.pocasicesko.data

import java.time.LocalDate
import java.time.LocalDateTime

internal const val DAILY_PROVIDER_THUNDER_CODE_KEY = "_selia_provider_thunder_code"

internal data class DailyWeatherHighlight(
    val weatherCode: Int,
    val precipitation: DailyPrecipitation? = null,
    val mostlyOvercast: Boolean = false,
    val hazardCodes: List<Int> = emptyList(),
)

internal fun dailyWeatherHighlight(
    date: LocalDate,
    hoursByTime: Map<LocalDateTime, List<HourlyWeather>>,
    fallback: Int,
    providerThunder: Int? = null,
): DailyWeatherHighlight {
    val midnight = date.atStartOfDay()
    // Clouds and fog are instantaneous. Precipitation codes and totals describe the preceding hour.
    val slots = (0L..24L).map { hoursByTime[midnight.plusHours(it)]?.singleOrNull() }
    val sky = slots.dropLast(1).filterNotNull()
    val intervals = slots.drop(1).filterNotNull()
    val intervalCodes = intervals.map { it.weatherCode }
    // Older caches have only the provider daily code. Exclude its storm if midnight can explain it.
    val dailyThunder = when (providerThunder) {
        null -> fallback.takeIf { it in 95..99 && slots.first()?.weatherCode !in 95..99 }
        0 -> null
        else -> providerThunder
    }
    val hazards = listOfNotNull(
        intervalCodes.filter { it in 56..57 || it in 66..67 }.maxOrNull(),
        listOfNotNull(intervalCodes.filter { it in 95..99 }.maxOrNull(), dailyThunder).maxOrNull(),
    )
    val clouds = sky.mapNotNull { hour ->
        hour.cloudCover?.let(::cloudWeatherCode) ?: hour.weatherCode.takeIf { it in 0..3 }
    }.sorted()
    val fog = sky.map { it.weatherCode }.filter { it == 45 || it == 48 }
    val skyCode = when {
        fog.isNotEmpty() && fog.size * 2 >= sky.size -> prevailingCode(fog)
        clouds.size >= 12 -> clouds[clouds.size / 2]
        else -> null
    }
    val displayFallback = if (fallback in 95..99 && dailyThunder == null) skyCode ?: -1 else fallback
    if (sky.size < 18 || intervals.size < 18) return DailyWeatherHighlight(displayFallback, hazardCodes = hazards)

    // Amounts and condition codes can come from different model inputs. A wet amount alone cannot name the weather.
    val wet = intervals.filter {
        it.precipitation.isFinite() && it.precipitation > 0.0 && isPrecipitationCode(it.weatherCode)
    }
    val total = wet.sumOf { it.precipitation }
    val sustained = wet.size >= 3 && total >= 0.5
    val substantial = wet.count { it.precipitation >= 0.1 } >= 2 && total >= 5
    if (!sustained && !substantial) {
        // Keep a brief intense shower visible beside the prevailing sky.
        val intense = wet.firstOrNull {
            it.precipitation >= 5 && it.weatherCode in setOf(65, 75, 82, 86)
        }
        return DailyWeatherHighlight(skyCode ?: displayFallback,
            hazardCodes = if (intense == null) hazards else hazards + intense.weatherCode)
    }

    val mostlyOvercast = clouds.count { it == 3 } >= 13
    val drizzle = supportedCodes(wet.filter { it.weatherCode in 51..57 })
    val rain = supportedCodes(wet.filter { it.weatherCode in 58..69 || it.weatherCode in 80..84 })
    val snow = supportedCodes(wet.filter { it.weatherCode in 68..77 || it.weatherCode in 83..86 })
    // The model blend can average a rain forecast and a snow forecast into positive amounts for both.
    // Require recurring coded evidence before presenting different types together.
    val combined = when {
        drizzle.isNotEmpty() && rain.isNotEmpty() && snow.isNotEmpty() -> DailyPrecipitation.DRIZZLE_RAIN_AND_SNOW
        drizzle.isNotEmpty() && rain.isNotEmpty() -> DailyPrecipitation.DRIZZLE_AND_RAIN
        drizzle.isNotEmpty() && snow.isNotEmpty() -> DailyPrecipitation.DRIZZLE_AND_SNOW
        rain.isNotEmpty() && snow.isNotEmpty() -> DailyPrecipitation.RAIN_AND_SNOW
        else -> null
    }
    val primary = listOf(drizzle, rain, snow).maxBy { it.size }
    val primaryCode = prevailingCode(primary.filterNot { it in 68..69 || it in 83..84 })
    val headlineHazard = hazards.lastOrNull()?.takeIf { primary.isEmpty() }
    return DailyWeatherHighlight(
        weatherCode = primaryCode ?: headlineHazard ?: skyCode ?: displayFallback,
        precipitation = combined,
        mostlyOvercast = mostlyOvercast && (primary.isNotEmpty() || headlineHazard != null),
        hazardCodes = hazards,
    )
}

private fun supportedCodes(hours: List<HourlyWeather>): List<Int> {
    val measurable = hours.count { it.precipitation >= 0.1 } >= 2
    val persistentLight = hours.size >= 3 && hours.sumOf { it.precipitation } >= 0.3
    return if (measurable || persistentLight) hours.map { it.weatherCode } else emptyList()
}

private fun prevailingCode(codes: List<Int>): Int? = codes.groupingBy { it }.eachCount().entries
    .maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })?.key

package cz.majkey.pocasicesko.data

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.util.Locale
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.floor

private const val DAILY_MEAN = "temperature_2m_mean"

internal enum class TemperatureOutlookRange(val count: Int, val monthly: Boolean = false) {
    WEEK(7), FORTNIGHT(14), FOUR_WEEKS(28), SEASON(6, monthly = true), CLIMATE(12, monthly = true);

    val downloadRange: TemperatureOutlookRange get() = if (this == WEEK) FORTNIGHT else this
}

internal data class TemperatureOutlookPoint(val date: LocalDate, val spread: TemperatureSpread?)

internal data class TemperatureSpread(
    val minimum: Double,
    val lowerQuartile: Double,
    val median: Double,
    val upperQuartile: Double,
    val maximum: Double,
    val memberCount: Int,
)

internal fun temperatureOutlookUrl(
    location: CzechLocation,
    range: TemperatureOutlookRange,
    month: YearMonth,
): String {
    val point = "latitude=${location.latitude}&longitude=${location.longitude}"
    val ensemble = "https://ensemble-api.open-meteo.com/v1/ensemble"
    val seasonal = "https://seasonal-api.open-meteo.com/v1/seasonal"
    return when (range) {
        TemperatureOutlookRange.WEEK, TemperatureOutlookRange.FORTNIGHT ->
            "$ensemble?$point&models=ecmwf_ifs025&daily=$DAILY_MEAN&forecast_days=${range.count}&timezone=auto"
        TemperatureOutlookRange.FOUR_WEEKS ->
            "$seasonal?$point&models=ecmwf_ec46&daily=$DAILY_MEAN&forecast_days=${range.count}&timezone=auto"
        TemperatureOutlookRange.SEASON ->
            "$seasonal?$point&models=ecmwf_seas5&daily=$DAILY_MEAN&timezone=auto" +
                "&start_date=${month.atDay(1)}&end_date=${month.plusMonths(range.count - 1L).atEndOfMonth()}"
        TemperatureOutlookRange.CLIMATE ->
            "https://power.larc.nasa.gov/api/temporal/monthly/point?$point&parameters=T2M" +
                "&community=SB&format=JSON&start=1991&end=2020"
    }
}

internal fun parseTemperatureOutlook(
    json: String,
    range: TemperatureOutlookRange,
    firstMonth: YearMonth,
): List<TemperatureOutlookPoint> {
    val response = JSONObject(json)
    if (range == TemperatureOutlookRange.CLIMATE) {
        val unit = response.getJSONObject("parameters").getJSONObject("T2M").getString("units")
        if (unit != "C") throw JSONException("Invalid climate temperatures unit")
        val series = response.getJSONObject("properties").getJSONObject("parameter").getJSONObject("T2M")
        return List(range.count) { i ->
            val month = firstMonth.plusMonths(i.toLong())
            val suffix = String.format(Locale.ROOT, "%02d", month.monthValue)
            val values = (1991..2020).mapNotNull { temperature(series.opt("$it$suffix")) }
            TemperatureOutlookPoint(month.atDay(1), temperatureSpread(values))
        }
    }
    val daily = response.getJSONObject("daily")
    val units = response.getJSONObject("daily_units")
    val times = daily.getJSONArray("time")
    val limit = if (range == TemperatureOutlookRange.SEASON) range.count * 31 else range.count
    if (times.length() !in 1..limit) throw JSONException("Invalid outlook length")
    val dates = List(times.length()) { index ->
        try {
            val isoDate = times.getString(index)
            if (isoDate.length != 10) throw JSONException("Invalid outlook date")
            LocalDate.parse(isoDate)
        } catch (_: DateTimeParseException) {
            throw JSONException("Invalid outlook date")
        }
    }
    if (dates.zipWithNext().any { (a, b) -> a.plusDays(1) != b }) {
        throw JSONException("Outlook dates are not consecutive")
    }
    // The unnumbered control and 50 perturbations are the published Open-Meteo member series.
    val members = (listOf(DAILY_MEAN) + (1..50).map { "${DAILY_MEAN}_member${it.toString().padStart(2, '0')}" })
        .mapNotNull { name ->
            val series = daily.optJSONArray(name)
            series?.takeIf { it.length() == dates.size && units.optString(name) == "°C" }
        }
    if (range != TemperatureOutlookRange.SEASON) {
        return dates.mapIndexed { index, date ->
            TemperatureOutlookPoint(date, temperatureSpread(members.mapNotNull { temperature(it.opt(index)) }))
        }
    }
    val indicesByMonth = dates.indices.groupBy { YearMonth.from(dates[it]) }
    return List(range.count) { i ->
        val month = firstMonth.plusMonths(i.toLong())
        val indices = indicesByMonth[month].orEmpty()
        val values = if (indices.size == month.lengthOfMonth()) {
            // Monthly percentiles compare full-month averages for individual members.
            members.mapNotNull { member ->
                val days = indices.mapNotNull { temperature(member.opt(it)) }
                days.takeIf { it.size == indices.size }?.average()
            }
        } else emptyList()
        TemperatureOutlookPoint(month.atDay(1), temperatureSpread(values))
    }
}

private fun temperature(value: Any?): Double? =
    (value as? Number)?.toDouble()?.takeIf { it.isFinite() && it in -100.0..70.0 }

private fun temperatureSpread(values: List<Double>): TemperatureSpread? {
    if (values.size < 4) return null
    val sorted = values.sorted()
    return TemperatureSpread(sorted.first(), sorted.percentile(0.25), sorted.percentile(0.5),
        sorted.percentile(0.75), sorted.last(), sorted.size)
}

private fun List<Double>.percentile(fraction: Double): Double {
    val index = fraction * lastIndex
    val lower = floor(index).toInt()
    return this[lower] + (this[lower + 1] - this[lower]) * (index - lower)
}

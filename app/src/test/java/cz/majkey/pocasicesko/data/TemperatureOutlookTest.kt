package cz.majkey.pocasicesko.data

import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TemperatureOutlookTest {
    private val december = YearMonth.of(2026, 12)

    @Test
    fun usesIndependentDailyPercentilesAndKeepsMissingDay() {
        val result = parseTemperatureOutlook(response("2026-12-24", "2026-12-25", "2026-12-26"),
            TemperatureOutlookRange.FORTNIGHT, december)

        assertEquals(LocalDate.of(2026, 12, 24), result[0].date)
        assertEquals(TemperatureSpread(-20.0, -8.0, -3.0, 2.0, 10.0, 5), result[0].spread)
        assertNull(result[1].spread)
        assertEquals(TemperatureSpread(-2.0, -0.5, 1.0, 2.5, 4.0, 4), result[2].spread)
    }

    @Test(expected = JSONException::class)
    fun rejectsADuplicateDateInsteadOfJoiningBandsAcrossAnAmbiguousAxis() {
        parseTemperatureOutlook(response("2026-12-24", "2026-12-24", "2026-12-25"),
            TemperatureOutlookRange.FORTNIGHT, december)
    }

    @Test
    fun seasonalSpreadUsesFullMonthPerMemberAndRejectsPartialMonths() {
        val february = YearMonth.of(2028, 2)
        val dates = List(30) { february.atDay(1).plusDays(it.toLong()).toString() }
        val daily = JSONObject().put("time", JSONArray(dates))
        val units = JSONObject()
        val fields = listOf("temperature_2m_mean") + (1..4).map { "temperature_2m_mean_member0$it" }
        fields.forEachIndexed { index, name ->
            val values = List<Any>(dates.size) { day ->
                when {
                    index == 4 && day == 28 -> JSONObject.NULL
                    index == 0 -> if (day < 15) -10 else 19
                    else -> 5
                }
            }
            daily.put(name, JSONArray(values))
            units.put(name, "°C")
        }
        val data = JSONObject().put("daily", daily).put("daily_units", units).toString()
        val points = parseTemperatureOutlook(data, TemperatureOutlookRange.SEASON, february)
        assertEquals(6, points.size)
        assertEquals(TemperatureSpread(4.0, 4.75, 5.0, 5.0, 5.0, 4), points[0].spread)
        assertNull(points[1].spread)
    }

    @Test
    fun climateDistributionsCompareTheSameMonthAcrossHistoricalYears() {
        val series = JSONObject().put("199113", 55).put("202101", 60)
        (1991..1994).forEach { year ->
            series.put("${year}12", year - 1995)
            series.put("${year}01", year - 1985)
        }
        val data = JSONObject()
            .put("parameters", JSONObject().put("T2M", JSONObject().put("units", "C")))
            .put("properties", JSONObject().put("parameter", JSONObject().put("T2M", series)))
            .toString()
        val points = parseTemperatureOutlook(data, TemperatureOutlookRange.CLIMATE, december)
        assertEquals(12, points.size)
        assertEquals(TemperatureSpread(-4.0, -3.25, -2.5, -1.75, -1.0, 4), points[0].spread)
        assertEquals(LocalDate.of(2027, 1, 1), points[1].date)
        assertEquals(TemperatureSpread(6.0, 6.75, 7.5, 8.25, 9.0, 4), points[1].spread)
        assertNull(points[2].spread)
    }

    private fun response(vararg days: String): String {
        val daily = JSONObject().put("time", JSONArray(days.toList()))
        val units = JSONObject()
        fun series(key: String, unit: String, vararg values: Number?) {
            daily.put(key, JSONArray(values.map { it ?: JSONObject.NULL }))
            units.put(key, unit)
        }
        series("temperature_2m_mean", "°C", -3, null, 2)
        series("temperature_2m_mean_member01", "°C", 2, null, 0)
        series("temperature_2m_mean_member02", "°C", -20, null, -2)
        series("temperature_2m_mean_member03", "°C", 10, null, 4)
        series("temperature_2m_mean_member04", "°C", -8, 3, null)
        series("temperature_2m_mean_member05", "°F", -30, -30, -30)
        series("temperature_2m_mean_member06", "°C", 45)
        series("temperature_2m_mean_member00", "°C", -42, -42, -42)
        return JSONObject().put("daily", daily).put("daily_units", units).toString()
    }
}

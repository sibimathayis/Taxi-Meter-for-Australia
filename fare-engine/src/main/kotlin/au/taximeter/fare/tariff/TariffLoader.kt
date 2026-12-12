package au.taximeter.fare.tariff

import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId

/**
 * Loads state tariffs from JSON. Bundled tariffs live in `src/main/resources/tariffs/<state>.json`;
 * to add a state, add a file there.
 */
object TariffLoader {
    private val json = Json { ignoreUnknownKeys = false }

    /** Loads a bundled tariff, for example `forState("NSW")`. */
    fun forState(state: String): StateTariff = parse(bundledText(state))

    /** The JSON text of a bundled tariff, for example to start editing from or to reset to. */
    fun bundledText(state: String): String {
        val path = "/tariffs/${state.lowercase()}.json"
        return TariffLoader::class.java.getResourceAsStream(path)?.bufferedReader()?.use { it.readText() }
            ?: throw IllegalArgumentException("No bundled tariff for state '$state' (looked for $path)")
    }

    /** Parses tariff JSON. Throws [IllegalArgumentException] if the file is invalid. */
    fun parse(text: String): StateTariff {
        val file = json.decodeFromString(TariffFile.serializer(), text)
        return StateTariff(
            state = file.state,
            timeZone = ZoneId.of(file.timeZone),
            source = file.source,
            speedThresholdKmh = file.speedThresholdKmh.also { require(it > 0) { "speedThresholdKmh must be positive" } },
            levies = file.levies.map { Levy(it.name, money(it.amount)) },
            areas = file.areas.mapValues { (id, area) -> area.toDomain(id) },
        )
    }

    private fun AreaFile.toDomain(id: String): AreaTariff {
        val rates = distanceRates.mapValues { (rateId, bands) ->
            DistanceRate(rateId, bands.map { RateBand(it.fromKm, money(it.perKm)) })
        }
        fun rate(rateId: String) = rates[rateId]
            ?: throw IllegalArgumentException("Area '$id' refers to unknown distance rate '$rateId'")
        (hiringChargeByRate.keys + waitingPerMinuteByRate.keys).forEach { rate(it) }
        return AreaTariff(
            id = id,
            name = name,
            hiringCharge = money(hiringCharge),
            waitingPerMinute = money(waitingPerMinute),
            hiringChargeByRate = hiringChargeByRate.mapValues { money(it.value) },
            waitingPerMinuteByRate = waitingPerMinuteByRate.mapValues { money(it.value) },
            distanceRates = rates,
            defaultDistanceRate = rate(defaultDistanceRate),
            distanceRateRules = distanceRateRules.map { DistanceRateRule(rate(it.rate), it.`when`.toDomain()) },
            extraHiringCharges = extraHiringCharges.map { ExtraHiringCharge(it.name, money(it.amount), it.`when`.toDomain()) },
        )
    }

    private fun WindowFile.toDomain(): TimeWindow {
        val days = mutableSetOf<DayOfWeek>()
        var holidays = false
        var dayBefore = false
        val dates = mutableSetOf<MonthDay>()
        for (entry in on) {
            when {
                // A date every year, written DATE:MM-DD, for example DATE:12-25 for Christmas Day.
                entry.startsWith("DATE:") -> dates += runCatching { MonthDay.parse("--" + entry.removePrefix("DATE:")) }
                    .getOrElse { throw IllegalArgumentException("Bad date '$entry' in time window; use DATE:MM-DD") }
                else -> when (entry) {
                "EVERY_DAY" -> days += DayOfWeek.entries
                "PUBLIC_HOLIDAY" -> holidays = true
                "DAY_BEFORE_PUBLIC_HOLIDAY" -> dayBefore = true
                    else -> days += runCatching { DayOfWeek.valueOf(entry) }
                        .getOrElse { throw IllegalArgumentException("Unknown day '$entry' in time window") }
                }
            }
        }
        return TimeWindow(days, holidays, dayBefore, LocalTime.parse(from), LocalTime.parse(to), dates)
    }

    private fun money(text: String): BigDecimal =
        BigDecimal(text).also { require(it.signum() >= 0) { "Amounts must not be negative: $text" } }
}

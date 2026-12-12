package au.taximeter.fare.tariff

import kotlinx.serialization.Serializable

// Shape of a tariff JSON file (see src/main/resources/tariffs/). These classes mirror the file
// one to one; [TariffLoader] validates them and turns them into the domain model in Tariff.kt.
// Money amounts are strings such as "2.61" so they never pass through floating point.

@Serializable
internal data class TariffFile(
    val state: String,
    val timeZone: String,
    val source: String,
    val speedThresholdKmh: Int,
    val levies: List<LevyFile> = emptyList(),
    val areas: Map<String, AreaFile>,
)

@Serializable
internal data class LevyFile(val name: String, val amount: String, val note: String = "")

@Serializable
internal data class AreaFile(
    val name: String,
    val hiringCharge: String,
    val waitingPerMinute: String,
    val distanceRates: Map<String, List<BandFile>>,
    /** Flagfall for trips on a given distance rate, where it differs from [hiringCharge] (for example a night flagfall). */
    val hiringChargeByRate: Map<String, String> = emptyMap(),
    /** Waiting rate for trips on a given distance rate, where it differs from [waitingPerMinute]. */
    val waitingPerMinuteByRate: Map<String, String> = emptyMap(),
    val defaultDistanceRate: String,
    val distanceRateRules: List<RateRuleFile> = emptyList(),
    val extraHiringCharges: List<ExtraChargeFile> = emptyList(),
)

@Serializable
internal data class BandFile(val fromKm: Int, val perKm: String)

@Serializable
internal data class RateRuleFile(val rate: String, val `when`: WindowFile)

@Serializable
internal data class ExtraChargeFile(val name: String, val amount: String, val `when`: WindowFile)

@Serializable
internal data class WindowFile(val on: List<String>, val from: String, val to: String)

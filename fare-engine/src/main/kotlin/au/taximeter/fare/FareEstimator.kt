package au.taximeter.fare

import au.taximeter.fare.tariff.PublicHolidayCalendar
import au.taximeter.fare.tariff.StateTariff
import java.time.LocalDateTime

/**
 * Works out a fare from trip totals rather than live movement: [distanceKm] charged by distance
 * and [waitingMinutes] charged by time, for a trip starting at [startedAt] (tariff local time).
 * Useful for quotes, manual entry and tests.
 */
fun StateTariff.estimate(
    areaId: String,
    startedAt: LocalDateTime,
    distanceKm: Double,
    waitingMinutes: Double = 0.0,
    holidays: PublicHolidayCalendar = PublicHolidayCalendar.NONE,
): Fare {
    val meter = FareMeter(area(areaId), speedThresholdKmh, startedAt, holidays)
    meter.recordDistance(distanceKm)
    meter.recordWaiting(waitingMinutes * 60)
    return meter.fare()
}

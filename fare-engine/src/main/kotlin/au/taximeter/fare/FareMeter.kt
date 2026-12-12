package au.taximeter.fare

import au.taximeter.fare.tariff.AreaTariff
import au.taximeter.fare.tariff.DistanceRate
import au.taximeter.fare.tariff.PublicHolidayCalendar
import au.taximeter.fare.tariff.StateTariff
import java.math.BigDecimal
import java.math.MathContext
import java.time.Instant
import java.time.LocalDateTime

/**
 * Runs the meter for one trip.
 *
 * Feed it movement as it happens (for example from GPS fixes) with [record]. Each piece of
 * movement is charged either by distance, when its average speed is at or above the tariff's
 * speed threshold (26 km/h in NSW), or by waiting time, when it is below. [fare] can be read at
 * any time for the running total.
 *
 * The distance rate (day, night, holiday) and any extra hiring charges are fixed by the time the
 * trip starts, as the NSW fares order sets them by "journey commencing" time.
 *
 * Not thread safe: call it from one thread, or synchronise outside it.
 */
class FareMeter(
    val area: AreaTariff,
    val speedThresholdKmh: Int,
    /** Trip start, in the tariff's local time. */
    val startedAt: LocalDateTime,
    holidays: PublicHolidayCalendar = PublicHolidayCalendar.NONE,
) {
    /** Starts a trip using a state tariff, converting [startedAt] into the tariff's time zone. */
    constructor(
        tariff: StateTariff,
        areaId: String,
        startedAt: Instant,
        holidays: PublicHolidayCalendar = PublicHolidayCalendar.NONE,
    ) : this(tariff.area(areaId), tariff.speedThresholdKmh, LocalDateTime.ofInstant(startedAt, tariff.timeZone), holidays)

    val distanceRate: DistanceRate = area.distanceRateAt(startedAt, holidays)
    private val extraCharges = area.extraHiringChargesAt(startedAt, holidays)
        .map { Charge(it.name, it.amount.toMoney()) }

    /** The waiting time rate for this trip, in dollars per minute. */
    val waitingPerMinute: BigDecimal = area.waitingPerMinuteFor(distanceRate)

    private var travelledKm = BigDecimal.ZERO
    private var distanceCharge = BigDecimal.ZERO
    private var chargedKm = BigDecimal.ZERO
    private var waitingSeconds = BigDecimal.ZERO

    /** Total distance travelled, in kilometres, whether charged by distance or by time. */
    val distanceKm: Double get() = travelledKm.toDouble()

    /** Distance charged at the distance rate, in kilometres. */
    val chargedDistanceKm: Double get() = chargedKm.toDouble()

    /** Time charged at the waiting rate, in seconds. */
    val waitingTimeSeconds: Double get() = waitingSeconds.toDouble()

    /**
     * Records movement since the last call: [distanceMetres] covered in [durationSeconds].
     * A zero duration with some distance is treated as moving above the threshold.
     */
    fun record(distanceMetres: Double, durationSeconds: Double) {
        require(distanceMetres >= 0 && durationSeconds >= 0) { "Distance and duration must not be negative" }
        require(distanceMetres.isFinite() && durationSeconds.isFinite()) { "Distance and duration must be finite" }
        val km = BigDecimal.valueOf(distanceMetres).divide(THOUSAND, MC)
        val speedKmh = if (durationSeconds == 0.0) Double.POSITIVE_INFINITY else distanceMetres / durationSeconds * 3.6
        if (speedKmh >= speedThresholdKmh) {
            chargeDistance(km)
        } else {
            waitingSeconds += BigDecimal.valueOf(durationSeconds)
        }
        travelledKm += km
    }

    /**
     * Records movement across a GPS gap, such as a tunnel: [distanceMetres] (the straight line from
     * the last position before the gap to the first one after it) covered in [durationSeconds].
     *
     * The whole distance is charged at the distance rate. Only the time the car can't have spent
     * covering that distance at the speed threshold is charged as waiting time. That is the least a
     * meter with perfect GPS could have charged at day rates (where the per km rate at the threshold
     * speed equals the waiting rate), so a gap never inflates the fare, and the tunnel's distance
     * shows as distance instead of disappearing into waiting time when traffic in it was slow.
     */
    fun recordGap(distanceMetres: Double, durationSeconds: Double) {
        require(distanceMetres >= 0 && durationSeconds >= 0) { "Distance and duration must not be negative" }
        require(distanceMetres.isFinite() && durationSeconds.isFinite()) { "Distance and duration must be finite" }
        val km = BigDecimal.valueOf(distanceMetres).divide(THOUSAND, MC)
        chargeDistance(km)
        travelledKm += km
        val drivingSeconds = distanceMetres / (speedThresholdKmh / 3.6)
        val leftover = durationSeconds - drivingSeconds
        if (leftover > 0) waitingSeconds += BigDecimal.valueOf(leftover)
    }

    /** Records [seconds] stopped or in slow traffic. */
    fun recordWaiting(seconds: Double) = record(0.0, seconds)

    /** Records [km] driven at or above the speed threshold. */
    fun recordDistance(km: Double) = record(km * 1000, 0.0)

    /** The fare so far. */
    fun fare(): Fare = Fare(
        hiringCharge = area.hiringChargeFor(distanceRate).toMoney(),
        extraCharges = extraCharges,
        distanceCharge = distanceCharge.toMoney(),
        waitingCharge = waitingSeconds.divide(SIXTY, MC).multiply(waitingPerMinute, MC).toMoney(),
        distanceRateId = distanceRate.id,
    )

    // Charges [km] starting at the current travelled distance, splitting it where it crosses a
    // band boundary (for example 12 km) so each part gets its own rate.
    private fun chargeDistance(km: BigDecimal) {
        var position = travelledKm
        var remaining = km
        while (remaining.signum() > 0) {
            val nextBoundary = distanceRate.bands
                .map { BigDecimal(it.fromKm) }
                .firstOrNull { it > position }
            val step = if (nextBoundary == null) remaining else remaining.min(nextBoundary - position)
            distanceCharge += step.multiply(distanceRate.perKmAt(position), MC)
            position += step
            remaining -= step
        }
        chargedKm += km
    }

    private companion object {
        val MC: MathContext = MathContext.DECIMAL64
        val THOUSAND = BigDecimal(1000)
        val SIXTY = BigDecimal(60)
    }
}

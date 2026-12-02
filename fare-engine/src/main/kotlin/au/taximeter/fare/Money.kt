package au.taximeter.fare

import kotlin.math.abs

/**
 * An amount of Australian dollars, held as whole cents to avoid floating point rounding errors.
 */
@JvmInline
value class Money(val cents: Long) : Comparable<Money> {
    operator fun plus(other: Money): Money = Money(cents + other.cents)

    override fun compareTo(other: Money): Int = cents.compareTo(other.cents)

    /** Formats as dollars, for example `$12.30`. */
    override fun toString(): String {
        val sign = if (cents < 0) "-" else ""
        val whole = abs(cents)
        return sign + "$" + (whole / 100) + "." + (whole % 100).toString().padStart(2, '0')
    }

    companion object {
        val ZERO = Money(0)
    }
}

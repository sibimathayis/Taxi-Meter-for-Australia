package au.taximeter.app.rates

import android.content.Context
import au.taximeter.fare.tariff.TariffLoader

/** Where the taxi works: a state or territory and one of its fare areas, for example NSW Urban (KAN-27). */
data class FareRegion(val state: String, val area: String, val label: String = "$state $area") {
    companion object {
        val DEFAULT = FareRegion("NSW", "urban", "NSW · Urban")

        /** States and territories in the order the picker shows them. */
        val STATES = listOf("NSW", "VIC", "QLD", "SA", "WA", "TAS", "ACT", "NT")

        /** Every fare area in the rates built into the app. */
        val all: List<FareRegion> by lazy {
            STATES.flatMap { state ->
                TariffLoader.forState(state).areas.values.map { FareRegion(state, it.id, "$state · ${it.name}") }
            }
        }
    }
}

/** Remembers the driver's fare region on the phone. NSW Urban until they choose another. */
class FareRegionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("fare_region", Context.MODE_PRIVATE)

    var region: FareRegion
        get() {
            val state = prefs.getString(KEY_STATE, null) ?: return FareRegion.DEFAULT
            val area = prefs.getString(KEY_AREA, null) ?: return FareRegion.DEFAULT
            return FareRegion.all.firstOrNull { it.state == state && it.area == area } ?: FareRegion.DEFAULT
        }
        set(value) {
            prefs.edit().putString(KEY_STATE, value.state).putString(KEY_AREA, value.area).apply()
        }

    private companion object {
        const val KEY_STATE = "state"
        const val KEY_AREA = "area"
    }
}

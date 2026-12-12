package au.taximeter.fare.tariff

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal

/**
 * One money amount in a tariff file that the driver can change, such as the Urban flagfall.
 *
 * @property key where the amount sits in the file, for example `areas.urban.hiringCharge`.
 *   Stable across edits, so it can be used to save changes.
 * @property group the heading it is shown under, for example `Urban` or `Fees`.
 * @property label what the amount is, for example `Flagfall` or `Day rate per km from 12 km`.
 * @property value the amount as written in the file, for example `5.17`.
 */
data class EditableAmount(val key: String, val group: String, val label: String, val value: String)

/**
 * Lists and changes the money amounts in a tariff file, so fares can be updated in the app
 * without a new build. Amounts are found by key name anywhere in the file, so a new fee such as
 * a levy (`{"name": "...", "amount": "1.32"}`) becomes editable without changes here.
 */
object TariffEditor {
    /** Keys whose string values are dollar amounts. */
    private val AMOUNT_KEYS = setOf("hiringCharge", "waitingPerMinute", "perKm", "amount")

    /** Maps from distance rate id to an amount, such as a night flagfall. */
    private val BY_RATE_KEYS = setOf("hiringChargeByRate", "waitingPerMinuteByRate")

    /** Most decimal places an amount may have. Waiting rates such as 1.081 per minute need three. */
    private const val MAX_DECIMALS = 3

    /** Upper limit on one amount, to catch typing mistakes like 517 for 5.17. */
    private val MAX_AMOUNT = BigDecimal("100")

    private val pretty = Json { prettyPrint = true }

    /** Every editable amount in [text], in file order. Throws [IllegalArgumentException] if the file is invalid. */
    fun amounts(text: String): List<EditableAmount> {
        TariffLoader.parse(text)
        val out = mutableListOf<EditableAmount>()
        collect(Json.parseToJsonElement(text), emptyList(), Context(), out)
        return out
    }

    /**
     * Returns [text] with the amounts in [changes] (keyed by [EditableAmount.key]) replaced.
     * Throws [IllegalArgumentException] naming the problem if a key is unknown, an amount is not
     * a valid dollar figure, or the result is not a valid tariff.
     */
    fun withAmounts(text: String, changes: Map<String, String>): String {
        val known = amounts(text).associateBy { it.key }
        val cleaned = changes.mapValues { (key, raw) ->
            val amount = known[key] ?: throw IllegalArgumentException("Unknown amount '$key'")
            checkAmount(raw) ?: throw IllegalArgumentException(
                "${amount.group} ${amount.label}: '$raw' is not a dollar amount between 0 and $MAX_AMOUNT " +
                    "with at most $MAX_DECIMALS decimal places",
            )
        }
        val updated = replace(Json.parseToJsonElement(text), emptyList(), cleaned)
        val result = pretty.encodeToString(JsonElement.serializer(), updated) + "\n"
        TariffLoader.parse(result)
        return result
    }

    /**
     * Checks a tariff file before it replaces the current one. Returns null if it is fine, or a
     * message saying what is wrong.
     */
    fun problemWith(text: String, expectedState: String? = null): String? {
        val tariff = try {
            TariffLoader.parse(text)
        } catch (e: Exception) {
            return "This is not a valid rates file: ${e.message ?: e::class.simpleName}"
        }
        if (expectedState != null && !tariff.state.equals(expectedState, ignoreCase = true)) {
            return "This rates file is for ${tariff.state}, not $expectedState"
        }
        val bad = try {
            amounts(text).firstOrNull { checkAmount(it.value) == null }
        } catch (e: Exception) {
            return "This is not a valid rates file: ${e.message ?: e::class.simpleName}"
        }
        return bad?.let { "${it.group} ${it.label} has an amount of ${it.value}, which looks wrong" }
    }

    /** Returns the amount normalised (for example `$5.2` becomes `5.20`), or null if it is not valid. */
    fun checkAmount(raw: String): String? {
        val cleaned = raw.trim().removePrefix("$").trim()
        if (!Regex("""\d+(\.\d+)?|\.\d+""").matches(cleaned)) return null
        val value = BigDecimal(cleaned)
        if (value.scale() > MAX_DECIMALS || value > MAX_AMOUNT) return null
        return if (value.scale() < 2) value.setScale(2).toPlainString() else value.toPlainString()
    }

    private data class Context(val group: String = "Fees", val rate: String? = null)

    private fun collect(element: JsonElement, path: List<String>, ctx: Context, out: MutableList<EditableAmount>) {
        when (element) {
            is JsonObject -> {
                var here = ctx
                // An area, such as areas.urban, gives its name to everything inside it.
                if (path.size == 2 && path[0] == "areas") here = Context(group = element.str("name") ?: path[1])
                for ((key, child) in element) {
                    val childPath = path + key
                    val byRate = path.lastOrNull() in BY_RATE_KEYS
                    if ((key in AMOUNT_KEYS || byRate) && child is JsonPrimitive && child.isString) {
                        val label = if (byRate) byRateLabel(path.last(), key) else label(key, element, here)
                        out += EditableAmount(childPath.joinToString("."), here.group, label, child.content)
                    } else {
                        val childCtx = if (path.lastOrNull() == "distanceRates") here.copy(rate = key) else here
                        collect(child, childPath, childCtx, out)
                    }
                }
            }
            is JsonArray -> element.forEachIndexed { i, child -> collect(child, path + i.toString(), ctx, out) }
            is JsonPrimitive -> Unit
        }
    }

    private fun label(key: String, owner: JsonObject, ctx: Context): String = when (key) {
        "hiringCharge" -> "Flagfall"
        "waitingPerMinute" -> "Waiting time per minute"
        "perKm" -> {
            val rate = (ctx.rate ?: "Distance").replaceFirstChar { it.uppercase() }
            val from = owner["fromKm"]?.let { (it as? JsonPrimitive)?.contentOrNull } ?: "0"
            if (from == "0") "$rate rate per km" else "$rate rate per km from $from km"
        }
        else -> owner.str("name") ?: key
    }

    private fun byRateLabel(mapKey: String, rate: String): String {
        val name = rate.replaceFirstChar { it.uppercase() }
        return if (mapKey == "hiringChargeByRate") "$name flagfall" else "$name waiting time per minute"
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun replace(element: JsonElement, path: List<String>, changes: Map<String, String>): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.mapValues { (key, child) ->
                val childPath = path + key
                changes[childPath.joinToString(".")]?.let { JsonPrimitive(it) } ?: replace(child, childPath, changes)
            },
        )
        is JsonArray -> JsonArray(element.mapIndexed { i, child -> replace(child, path + i.toString(), changes) })
        is JsonPrimitive -> element
    }
}

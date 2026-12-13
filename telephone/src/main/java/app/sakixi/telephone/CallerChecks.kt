package app.sakixi.telephone

import android.content.Context
import android.telecom.Call
import android.telecom.Connection

/*
 * Two offline checks on an incoming caller, both computed on the phone (no network, no list download):
 *
 *  - Spoofed number: the carrier verified the caller ID (STIR/SHAKEN) and it failed. Android passes the
 *    result in Call.Details. Most networks never send it (common in France and the US, rare in Belgium),
 *    so "not verified" means nothing; only a FAILED result is shown.
 *
 *  - French telemarketing ranges: since 1 January 2023, automated calling platforms in France may only
 *    show "verified multi-purpose numbers" (numéros polyvalents vérifiés). Source: ARCEP decision
 *    no. 2022-1583 of 1 September 2022, national numbering plan section 2.3.7a. These ranges are not
 *    exclusively telemarketing (appointment or delivery robots use them too), hence "likely" in the UI.
 */
object CallerChecks {
    private const val OPTION = "refuse_telemarketing"

    /** Mainland France, national format (0ZAB). */
    private val FRANCE = setOf("0162", "0163", "0270", "0271", "0377", "0378", "0424", "0425", "0568", "0569", "0948", "0949")

    /** Overseas, national format (0ZABP), by country code. Saint-Pierre-et-Miquelon has no such range. */
    private val OVERSEAS = mapOf(
        "590" to setOf("09475"),            // Guadeloupe, Saint-Martin, Saint-Barthélemy
        "594" to setOf("09476"),            // French Guiana
        "596" to setOf("09477"),            // Martinique
        "262" to setOf("09478", "09479"),   // Mayotte, La Réunion
    )

    /** Country code of the phone's own network, for numbers dialled in national format (0...). */
    private val LOCAL_CODES = mapOf("fr" to "33", "gp" to "590", "mf" to "590", "bl" to "590", "gf" to "594", "mq" to "596", "re" to "262", "yt" to "262")

    fun refuseTelemarketing(ctx: Context) = ctx.getSharedPreferences("tel", Context.MODE_PRIVATE).getBoolean(OPTION, false)
    fun setRefuseTelemarketing(ctx: Context, on: Boolean) = ctx.getSharedPreferences("tel", Context.MODE_PRIVATE).edit().putBoolean(OPTION, on).apply()

    fun isSpoofed(d: Call.Details?): Boolean = d?.callerNumberVerificationStatus == Connection.VERIFICATION_STATUS_FAILED

    /** True when the number belongs to a French range reserved for automated calling platforms. */
    fun isLikelyTelemarketing(raw: String, country: String): Boolean {
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return false
        val international = raw.trimStart().startsWith("+") || digits.startsWith("00")
        val (code, national) = if (international) {
            val rest = digits.removePrefix("00")
            val cc = (OVERSEAS.keys + "33").firstOrNull { rest.startsWith(it) } ?: return false
            cc to "0" + rest.removePrefix(cc)
        } else {
            (LOCAL_CODES[country] ?: return false) to digits
        }
        return if (code == "33") national.take(4) in FRANCE else national.take(5) in OVERSEAS[code].orEmpty()
    }

    fun isLikelyTelemarketing(ctx: Context, raw: String) = isLikelyTelemarketing(raw, CountryCodes.country(ctx))
}

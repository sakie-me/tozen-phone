package app.sakixi.telephone

import android.content.Context
import java.util.Locale

/**
 * Compare phone numbers whatever their notation and country.
 *
 * The same Belgian number can be written "0485 30 24 24", "+32 485 30 24 24" or "0032 485 30 24 24".
 * Everything is reduced to the "significant number": no country code (32) and no national prefix
 * (the 0, or 8 in Russia, 1 in North America...): "485302424". That is what gets compared.
 */
object CountryCodes {
    // Calling codes of all countries (ISO code + calling code). Source: ITU E.164 numbering plan.
    private val TABLE: Map<String, String> = """
        af93 al355 dz213 as1 ad376 ao244 ai1 ag1 ar54 am374 aw297 au61 at43 az994 bs1 bh973 bd880 bb1 by375 be32
        bz501 bj229 bm1 bt975 bo591 ba387 bw267 br55 vg1 bn673 bg359 bf226 bi257 kh855 cm237 ca1 cv238 ky1 cf236
        td235 cl56 cn86 co57 km269 cg242 cd243 ck682 cr506 ci225 hr385 cu53 cw599 cy357 cz420 dk45 dj253 dm1 do1
        ec593 eg20 sv503 gq240 er291 ee372 sz268 et251 fk500 fo298 fj679 fi358 fr33 gf594 pf689 ga241 gm220 ge995
        de49 gh233 gi350 gr30 gl299 gd1 gp590 gu1 gt502 gg44 gn224 gw245 gy592 ht509 hn504 hk852 hu36 is354 in91
        id62 ir98 iq964 ie353 im44 il972 it39 jm1 jp81 je44 jo962 kz7 ke254 ki686 xk383 kw965 kg996 la856 lv371
        lb961 ls266 lr231 ly218 li423 lt370 lu352 mo853 mg261 mw265 my60 mv960 ml223 mt356 mh692 mq596 mr222 mu230
        yt262 mx52 fm691 md373 mc377 mn976 me382 ms1 ma212 mz258 mm95 na264 nr674 np977 nl31 nc687 nz64 ni505
        ne227 ng234 nu683 kp850 mk389 mp1 no47 om968 pk92 pw680 ps970 pa507 pg675 py595 pe51 ph63 pl48 pt351 pr1
        qa974 re262 ro40 ru7 rw250 bl590 sh290 kn1 lc1 mf590 pm508 vc1 ws685 sm378 st239 sa966 sn221 rs381 sc248
        sl232 sg65 sx1 sk421 si386 sb677 so252 za27 kr82 ss211 es34 lk94 sd249 sr597 se46 ch41 sy963 tw886 tj992
        tz255 th66 tl670 tg228 tk690 to676 tt1 tn216 tr90 tm993 tc1 tv688 ug256 ua380 ae971 gb44 us1 uy598 vi1
        uz998 vu678 va39 ve58 vn84 wf681 ye967 zm260 zw263 ax358 bq599 io246 sj47 eh212
    """.trim().split(Regex("\\s+")).associate { it.take(2) to it.drop(2) }

    /** National prefixes other than "0". Italy, San Marino, Vatican: the 0 is PART of the number. */
    private fun nationalPrefix(country: String, callingCode: String): String? = when {
        callingCode == "1" -> "1"
        country in setOf("ru", "kz", "by", "tm", "tj") -> "8"
        country == "hu" -> "06"
        country in setOf("it", "sm", "va") -> null
        else -> "0"
    }

    /** Phone's country: network, else SIM card, else system language. */
    fun country(ctx: Context): String {
        val tm = ctx.getSystemService(android.telephony.TelephonyManager::class.java)
        return (tm?.networkCountryIso?.takeIf { it.isNotEmpty() } ?: tm?.simCountryIso?.takeIf { it.isNotEmpty() }
            ?: Locale.getDefault().country).lowercase(Locale.ROOT)
    }

    /** All comparable forms of a number (complete or being typed). */
    fun variants(n: String, country: String): List<String> {
        val cc = TABLE[country]
        val digits = n.filter { it.isDigit() }
        val forms = mutableListOf(digits)
        val international = when { n.trim().startsWith("+") -> digits; digits.startsWith("00") -> digits.drop(2); else -> null }
        if (international != null) {
            forms += international
            // Our own country code: keep the significant part ("+32 485..." -> "485...")
            if (cc != null && international.startsWith(cc)) forms += international.drop(cc.length)
        } else if (cc != null) {
            // Written "at home": without the national prefix ("0485..." -> "485..."), plus its international form
            val p = nationalPrefix(country, cc)
            val significant = if (p != null && digits.startsWith(p)) digits.drop(p.length) else digits
            forms += significant
            forms += cc + significant
        }
        return forms.filter { it.isNotEmpty() }.distinct()
    }
}

package app.sakixi.telephone

import android.content.Context
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal as P
import android.provider.ContactsContract.CommonDataKinds.Event as E
import java.text.Normalizer
import java.util.Locale

/** A contact with at least one number. letter = its group on the wheel (A...Z, # for the rest). */
class Contact(val id: Long, val name: String, val key: String, val letter: String)

class PhoneNumber(val number: String, val label: String)

/** A postal address of the contact: its type ("HOME") and the full text, on one line. */
class PostalAddress(val label: String, val text: String)

/**
 * A messaging app where the contact exists (WhatsApp, Signal, Telegram), read from Android's contact data:
 * these apps register their contacts there. message / call = data rows to "open" (null = absent).
 * Messenger registers nothing: it cannot be offered.
 */
class MessagingApp(val name: String, val pkg: String, val message: Pair<Long, String>?, val call: Pair<Long, String>?)

private class Type(val name: String, val pkg: String, val message: String, val call: String)
private val MESSAGING_TYPES = listOf(
    Type("WHATSAPP", "com.whatsapp", "vnd.android.cursor.item/vnd.com.whatsapp.profile", "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"),
    Type("SIGNAL", "org.thoughtcrime.securesms", "vnd.android.cursor.item/vnd.org.thoughtcrime.securesms.contact", "vnd.android.cursor.item/vnd.org.thoughtcrime.securesms.call"),
    Type("TELEGRAM", "org.telegram.messenger", "vnd.android.cursor.item/vnd.org.telegram.messenger.android.profile", "vnd.android.cursor.item/vnd.org.telegram.messenger.android.call"),
    // Viber and Threema: types taken from their docs and forums, not tried on a real phone.
    Type("VIBER", "com.viber.voip", "vnd.android.cursor.item/vnd.com.viber.voip.viber_number_message", "vnd.android.cursor.item/vnd.com.viber.voip.viber_number_call"),
    Type("THREEMA", "ch.threema.app", "vnd.android.cursor.item/vnd.ch.threema.app.profile", "vnd.android.cursor.item/vnd.ch.threema.app.call"),
)

fun stripAccents(s: String) =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase(Locale.ROOT)

object ContactBook {
    /** Number formatted for the phone's country ("+32 493 45 23 55"), unchanged if unknown. */
    fun formatNumber(ctx: Context, n: String): String {
        val country = (ctx.getSystemService(android.telephony.TelephonyManager::class.java)?.networkCountryIso
            ?.takeIf { it.isNotEmpty() } ?: Locale.getDefault().country).uppercase(Locale.ROOT)
        return android.telephony.PhoneNumberUtils.formatNumber(n.filter { it.isDigit() || it == '+' }, country) ?: n
    }

    /** Display name of a contact -> its family name (separate Android field). Used by the "First LAST"
     *  choice of the DISPLAY option. Refilled on every contact read (off the UI thread). */
    @Volatile var familyNames: Map<String, String> = emptyMap()
        private set

    private fun readFamilyNames(ctx: Context) {
        val m = HashMap<String, String>()
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data.DISPLAY_NAME_PRIMARY, ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME),
                "${ContactsContract.Data.MIMETYPE} = ?", arrayOf(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0)?.trim().orEmpty(); val family = c.getString(1)?.trim().orEmpty()
                    if (name.isNotEmpty() && family.isNotEmpty()) m[name] = family
                }
            }
        }
        familyNames = m
    }

    fun contacts(ctx: Context): List<Contact> {
        readFamilyNames(ctx)
        val res = ArrayList<Contact>()
        val starred = ArrayList<Contact>()
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.Contacts.STARRED),
                null, null, null,   // all of them: someone known only through Discord or VRChat is a contact too
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1)?.trim().orEmpty()
                    if (name.isEmpty()) continue
                    val key = stripAccents(name)
                    val l = key.firstOrNull()?.uppercaseChar() ?: '#'
                    res += Contact(c.getLong(0), name, key, if (l in 'A'..'Z') l.toString() else "#")
                    if (c.getInt(2) == 1) starred += Contact(c.getLong(0), name, key, "★")
                }
            }
        }
        // A...Z alphabetical (accents ignored), then "#" (digits, symbols) last.
        // Starred contacts (Android's star, shared with other apps) first, in the wheel's "★" group;
        // they also stay under their letter.
        return starred.sortedBy { it.key } + res.sortedWith(compareBy({ it.letter == "#" }, { it.key }))
    }

    /** Is the contact starred? */
    fun isStarred(ctx: Context, id: Long): Boolean = runCatching {
        ctx.contentResolver.query(android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id),
            arrayOf(ContactsContract.Contacts.STARRED), null, null, null)?.use { it.moveToFirst() && it.getInt(0) == 1 }
    }.getOrNull() == true

    /** Sets or removes the star (Android's real star: also visible in other contact apps). */
    fun setStarred(ctx: Context, id: Long, on: Boolean): Boolean = runCatching {
        ctx.contentResolver.update(android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id),
            android.content.ContentValues().apply { put(ContactsContract.Contacts.STARRED, if (on) 1 else 0) }, null, null) > 0
    }.getOrDefault(false)

    fun contact(ctx: Context, id: Long): Contact? = runCatching {
        ctx.contentResolver.query(
            android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id),
            arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY), null, null, null,
        )?.use { c ->
            if (!c.moveToFirst()) return@use null
            val name = c.getString(0)?.trim().orEmpty()
            val key = stripAccents(name)
            val l = key.firstOrNull()?.uppercaseChar() ?: '#'
            Contact(id, name, key, if (l in 'A'..'Z') l.toString() else "#")
        }
    }.getOrNull()

    fun messagingApps(ctx: Context, id: Long): List<MessagingApp> {
        val found = HashMap<String, Long>()   // type -> data row (the first one is enough)
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID, ContactsContract.Data.MIMETYPE),
                "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} LIKE 'vnd.android.cursor.item/vnd.%'",
                arrayOf(id.toString()), null,
            )?.use { c -> while (c.moveToNext()) found.putIfAbsent(c.getString(1), c.getLong(0)) }
        }
        return MESSAGING_TYPES.mapNotNull { t ->
            val m = found[t.message]?.let { it to t.message }
            val a = found[t.call]?.let { it to t.call }
            if (m == null && a == null) null else MessagingApp(t.name, t.pkg, m, a)
        }
    }

    /** Display name of an Android IM service (custom protocol or legacy protocol). */
    fun imService(protocol: Int, custom: String?): String = when (protocol) {
        ContactsContract.CommonDataKinds.Im.PROTOCOL_CUSTOM -> custom?.trim()?.uppercase(Locale.FRENCH)?.takeIf { it.isNotEmpty() } ?: "AUTRE"
        ContactsContract.CommonDataKinds.Im.PROTOCOL_SKYPE -> "SKYPE"
        ContactsContract.CommonDataKinds.Im.PROTOCOL_JABBER -> "JABBER"
        ContactsContract.CommonDataKinds.Im.PROTOCOL_GOOGLE_TALK -> "GOOGLE TALK"
        ContactsContract.CommonDataKinds.Im.PROTOCOL_ICQ -> "ICQ"
        else -> "MESSAGERIE"
    }
    /** The name written in the contact: "Discord", "VRChat"... (readable by other apps too). */
    fun displayService(s: String): String = when (s.uppercase(Locale.FRENCH)) {
        "DISCORD" -> "Discord"; "VRCHAT" -> "VRChat"; "BLUESKY" -> "Bluesky"; "INSTAGRAM" -> "Instagram"; "X" -> "X"; "FACEBOOK" -> "Facebook"
        "SOUNDCLOUD" -> "SoundCloud"; "MIXCLOUD" -> "Mixcloud"; "TWITCH" -> "Twitch"; "YOUTUBE" -> "YouTube"; "TELEGRAM" -> "Telegram"
        else -> s.trim()
    }
    /** Its postal addresses (stored by Android or another contacts app). */
    fun addresses(ctx: Context, id: Long): List<PostalAddress> = runCatching {
        val l = ArrayList<PostalAddress>()
        ctx.contentResolver.query(ContactsContract.Data.CONTENT_URI, arrayOf(P.FORMATTED_ADDRESS, P.TYPE, P.LABEL),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf(id.toString(), P.CONTENT_ITEM_TYPE), null)?.use { c -> while (c.moveToNext()) {
                val t = c.getString(0).orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
                if (t.isEmpty() || l.any { it.text.equals(t, true) }) continue
                l += PostalAddress(P.getTypeLabel(ctx.resources, c.getInt(1), c.getString(2)).toString().uppercase(Locale.getDefault()), t)
            } }
        l
    }.getOrDefault(emptyList())

    /** Its birthday, written in the phone's language ("14 MARCH 1990", or without the year if missing). */
    fun birthday(ctx: Context, id: Long): String? = runCatching {
        val raw = ctx.contentResolver.query(ContactsContract.Data.CONTENT_URI, arrayOf(E.START_DATE),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ? AND ${E.TYPE} = ?",
            arrayOf(id.toString(), E.CONTENT_ITEM_TYPE, E.TYPE_BIRTHDAY.toString()), null)
            ?.use { if (it.moveToFirst()) it.getString(0)?.trim() else null } ?: return null
        readableDate(ctx, raw)
    }.getOrNull()

    /** An Android birthday date, written in the phone's language. */
    fun readableDate(ctx: Context, raw: String): String = runCatching {
        // Formats stored by Android: "1990-03-14" or "--03-14" (no year).
        val m = Regex("""^(\d{4}|-)-(\d{1,2})-(\d{1,2})""").find(raw) ?: return@runCatching raw.uppercase(Locale.getDefault())
        val year = m.groupValues[1].toIntOrNull()
        val cal = java.util.Calendar.getInstance().apply { clear(); set(year ?: 2000, m.groupValues[2].toInt() - 1, m.groupValues[3].toInt()) }
        val loc = ctx.resources.configuration.locales[0]
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(loc, if (year != null) "dMMMMy" else "dMMMM")
        java.text.SimpleDateFormat(pattern, loc).format(cal.time).uppercase(loc)
    }.getOrDefault(raw)

    /** The contact's links (IM ids, e-mails, "website" field links), for the card. */
    fun links(ctx: Context, id: Long): List<SocialLink> = runCatching {
        val l = ArrayList<SocialLink>()
        ctx.contentResolver.query(ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1, ContactsContract.Data.DATA5, ContactsContract.Data.DATA6),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} IN (?, ?, ?)",
            arrayOf(id.toString(), ContactsContract.CommonDataKinds.Im.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE), null)
            ?.use { c -> while (c.moveToNext()) {
                var v = c.getString(1)?.trim().orEmpty(); if (v.isEmpty()) continue
                // A "website" link without http: completed so it opens as is (not glued to a profile address).
                if (c.getString(0) == ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE && !v.contains("://")) v = "https://$v"
                val s = when (c.getString(0)) {
                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE -> SocialLinks.EMAIL
                    ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE -> SocialLinks.fromUrl(v)
                    else -> imService(c.getInt(2), c.getString(3))
                }
                if (l.none { it.service == s && it.value.equals(v, true) }) l += SocialLink(s, v)
            } }
        l.sortedBy { SocialLinks.SERVICES.indexOf(it.service).let { i -> if (i < 0) 99 else i } }
    }.getOrDefault(emptyList())

    fun numbers(ctx: Context, id: Long): List<PhoneNumber> {
        val res = ArrayList<PhoneNumber>()
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LABEL),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?", arrayOf(id.toString()),
                "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0)?.trim() ?: continue
                    // The same number saved twice (spaces, +32 / 0...): one line only.
                    if (res.any { it.number.filter(Char::isDigit).takeLast(9) == n.filter(Char::isDigit).takeLast(9) }) continue
                    val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(ctx.resources, c.getInt(1), c.getString(2)).toString()
                    res += PhoneNumber(formatNumber(ctx, n), label.uppercase(Locale.FRENCH))
                }
            }
        }
        return res
    }
}

// ---------------- Contact editing (inside SAKIΞ, no third-party app) ----------------

/** A number being edited: dataId = its existing row (null = new). */
class NumberEdit(val dataId: Long?, var number: String, var type: Int)

/** A link being edited (Discord, VRChat, Bluesky..., or e-mail). dataId null = new. */
class LinkEdit(val dataId: Long?, var service: String, var value: String)

/** A postal address being edited (free text on one or more lines). dataId null = new. */
class AddressEdit(val dataId: Long?, var text: String, var type: Int)

/** A link shown on the card. */
class SocialLink(val service: String, val value: String)

/**
 * The offered services. Stored in Android's standard format
 * (IM id with custom protocol; e-mail), so DAVx5 syncs them like everything else.
 * url = the profile address built from the id; null = no address possible (the handle is copied).
 */
object SocialLinks {
    const val EMAIL = "E-MAIL"
    val SERVICES = listOf("DISCORD", "VRCHAT", "BLUESKY", "X", "FACEBOOK", "INSTAGRAM", "SOUNDCLOUD", "MIXCLOUD", "TWITCH", "YOUTUBE", "TELEGRAM", "WEB", EMAIL, "AUTRE")
    /** A link stored in "website": recognised by its address (Bluesky, Instagram...), else "WEB". */
    const val WEB = "WEB"
    private val SITES = listOf("bsky.app" to "BLUESKY", "instagram.com" to "INSTAGRAM", "x.com" to "X", "twitter.com" to "X",
        "facebook.com" to "FACEBOOK", "fb.com" to "FACEBOOK", "soundcloud.com" to "SOUNDCLOUD", "mixcloud.com" to "MIXCLOUD",
        "twitch.tv" to "TWITCH", "youtube.com" to "YOUTUBE", "youtu.be" to "YOUTUBE", "t.me" to "TELEGRAM",
        "discord.gg" to "DISCORD", "discord.com" to "DISCORD", "vrchat.com" to "VRCHAT", "tiktok.com" to "TIKTOK")
    fun fromUrl(v: String): String {
        val host = v.trim().lowercase(Locale.ROOT).substringAfter("://").substringBefore('/').removePrefix("www.").removePrefix("m.")
        return SITES.firstOrNull { (d, _) -> host == d || host.endsWith(".$d") }?.second ?: WEB
    }
    private fun stripAt(v: String) = v.trim().removePrefix("@")
    /** Apps of services where a handle is pasted (no profile link is possible from a handle alone). */
    private val APPS = mapOf("DISCORD" to "com.discord", "VRCHAT" to "com.vrchat.mobile.playstore")
    /** The installed app for this service, to open after copying the handle; null = not installed. */
    fun appIntent(ctx: Context, service: String): android.content.Intent? =
        APPS[service.uppercase()]?.let { ctx.packageManager.getLaunchIntentForPackage(it) }
    /** Package name of the service's app, if installed (to send it the link directly). */
    fun pkg(ctx: Context, service: String): String? = APPS[service.uppercase()]?.takeIf { appIntent(ctx, service) != null }
    /** Does a tap open something (profile, or the app with the handle copied)? Otherwise it only copies. */
    fun canOpen(ctx: Context, service: String, v: String) = url(service, v) != null || appIntent(ctx, service) != null

    fun url(service: String, v: String): String? {
        val t = v.trim()
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        return when (service.uppercase()) {
            // Id (not the handle): 17 to 20 digits for Discord, "usr_..." for VRChat. Leads straight to the profile.
            "DISCORD" -> t.takeIf { it.matches(Regex("\\d{15,21}")) }?.let { "https://discord.com/users/$it" }
            "VRCHAT" -> t.takeIf { it.startsWith("usr_") }?.let { "https://vrchat.com/home/user/$it" }
            EMAIL -> "mailto:$t"
            "BLUESKY" -> "https://bsky.app/profile/${stripAt(t)}"
            "INSTAGRAM" -> "https://instagram.com/${stripAt(t)}"
            "X" -> "https://x.com/${stripAt(t)}"
            "FACEBOOK" -> "https://facebook.com/${stripAt(t)}"
            "SOUNDCLOUD" -> "https://soundcloud.com/${stripAt(t)}"
            "MIXCLOUD" -> "https://www.mixcloud.com/${stripAt(t)}/"
            "TWITCH" -> "https://twitch.tv/${stripAt(t)}"
            "YOUTUBE" -> "https://youtube.com/@${stripAt(t)}"
            "TELEGRAM" -> "https://t.me/${stripAt(t)}"
            WEB -> "https://$t"
            else -> null
        }
    }
}

/** A contact being edited. id = null: new contact. rawId = the raw contact being modified. */
class ContactEdit(val id: Long?, val rawId: Long?, val nameId: Long?, var name: String, val numbers: MutableList<NumberEdit>,
                  val links: MutableList<LinkEdit> = mutableListOf(),
                  val addresses: MutableList<AddressEdit> = mutableListOf(),
                  /** Birthday in Android's format ("1990-03-14", "--03-14" without year); null = none. */
                  var birthday: String? = null, val birthdayId: Long? = null) {
    fun copy() = ContactEdit(id, rawId, nameId, name, numbers.map { NumberEdit(it.dataId, it.number, it.type) }.toMutableList(),
        links.map { LinkEdit(it.dataId, it.service, it.value) }.toMutableList(),
        addresses.map { AddressEdit(it.dataId, it.text, it.type) }.toMutableList(), birthday, birthdayId)
    fun sameAs(o: ContactEdit) = name.trim() == o.name.trim() && birthday == o.birthday &&
        addresses.filter { it.text.isNotBlank() }.map { Triple(it.dataId, it.text.trim(), it.type) } ==
        o.addresses.filter { it.text.isNotBlank() }.map { Triple(it.dataId, it.text.trim(), it.type) } &&
        numbers.filter { it.number.isNotBlank() }.map { Triple(it.dataId, it.number.trim(), it.type) } ==
        o.numbers.filter { it.number.isNotBlank() }.map { Triple(it.dataId, it.number.trim(), it.type) } &&
        links.filter { it.value.isNotBlank() }.map { Triple(it.dataId, it.service.trim(), it.value.trim()) } ==
        o.links.filter { it.value.isNotBlank() }.map { Triple(it.dataId, it.service.trim(), it.value.trim()) }
}

object ContactWriter {
    // Accounts owned by messaging apps: those apps manage their raw contacts, so we leave them alone.
    private val MESSAGING_ACCOUNTS = listOf("whatsapp", "securesms", "signal", "telegram", "viber", "threema", "facebook", "skype", "duo", "meet")
    private fun isMessaging(type: String?) = type != null && MESSAGING_ACCOUNTS.any { type.contains(it, ignoreCase = true) }

    /** Account where a new contact is created: the one already holding the most (usually Google), else the phone. */
    fun defaultAccount(ctx: Context): Pair<String?, String?> = runCatching {
        val n = HashMap<Pair<String?, String?>, Int>()
        ctx.contentResolver.query(ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(ContactsContract.RawContacts.ACCOUNT_TYPE, ContactsContract.RawContacts.ACCOUNT_NAME),
            "${ContactsContract.RawContacts.DELETED} = 0", null, null)?.use { c ->
            while (c.moveToNext()) { val k = c.getString(0) to c.getString(1); if (!isMessaging(k.first)) n[k] = (n[k] ?: 0) + 1 }
        }
        n.maxByOrNull { it.value }?.key
    }.getOrNull() ?: (null to null)

    /** Reads the contact for editing: its name and numbers, taken from its main raw contact (not the messaging ones). */
    fun read(ctx: Context, id: Long): ContactEdit? = runCatching {
        // Raw contacts of the contact, without messaging ones; the main one = the default account's, else the first.
        val raws = ArrayList<Pair<Long, String?>>()
        ctx.contentResolver.query(ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(ContactsContract.RawContacts._ID, ContactsContract.RawContacts.ACCOUNT_TYPE),
            "${ContactsContract.RawContacts.CONTACT_ID} = ? AND ${ContactsContract.RawContacts.DELETED} = 0", arrayOf(id.toString()), null)
            ?.use { c -> while (c.moveToNext()) if (!isMessaging(c.getString(1))) raws += c.getLong(0) to c.getString(1) }
        if (raws.isEmpty()) return null
        val default = defaultAccount(ctx).first
        val raw = (raws.firstOrNull { it.second == default } ?: raws.first()).first
        val ids = raws.map { it.first }.toSet()
        var name = ""; var nameId: Long? = null
        val nums = ArrayList<NumberEdit>()
        val linkEdits = ArrayList<LinkEdit>()
        val addrs = ArrayList<AddressEdit>()
        var birthday: String? = null; var birthdayId: Long? = null
        ctx.contentResolver.query(ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID, ContactsContract.Data.RAW_CONTACT_ID, ContactsContract.Data.MIMETYPE,
                ContactsContract.Data.DATA1, ContactsContract.Data.DATA2, ContactsContract.Data.DATA5, ContactsContract.Data.DATA6),
            "${ContactsContract.Data.CONTACT_ID} = ?", arrayOf(id.toString()), null)?.use { c ->
            while (c.moveToNext()) {
                val r = c.getLong(1); if (r !in ids) continue
                when (c.getString(2)) {
                    ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE ->
                        if (nameId == null || r == raw) { nameId = c.getLong(0).takeIf { r == raw } ?: nameId; name = c.getString(3).orEmpty() }
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> {
                        val n = c.getString(3)?.trim().orEmpty()
                        if (n.isNotEmpty() && nums.none { it.number.filter(Char::isDigit) == n.filter(Char::isDigit) }) nums += NumberEdit(c.getLong(0), n, c.getInt(4))
                    }
                    ContactsContract.CommonDataKinds.Im.CONTENT_ITEM_TYPE -> c.getString(3)?.takeIf { it.isNotBlank() }?.let {
                        linkEdits += LinkEdit(c.getLong(0), ContactBook.imService(c.getInt(5), c.getString(6)), it)
                    }
                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE -> c.getString(3)?.takeIf { it.isNotBlank() }?.let {
                        linkEdits += LinkEdit(c.getLong(0), SocialLinks.EMAIL, it)
                    }
                    // "Website" links: all under WEB in the editor (the card recognises them).
                    ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE -> c.getString(3)?.takeIf { it.isNotBlank() }?.let {
                        linkEdits += LinkEdit(c.getLong(0), SocialLinks.WEB, it.trim())
                    }
                    P.CONTENT_ITEM_TYPE -> c.getString(3)?.takeIf { it.isNotBlank() }?.let {
                        addrs += AddressEdit(c.getLong(0), it.trim(), c.getInt(4))
                    }
                    E.CONTENT_ITEM_TYPE -> if (c.getInt(4) == E.TYPE_BIRTHDAY && birthday == null) {
                        birthday = c.getString(3)?.trim()?.takeIf { it.isNotEmpty() }; birthdayId = c.getLong(0)
                    }
                }
            }
        }
        // A name row found on a raw contact other than the main one only serves to show the name.
        ContactEdit(id, raw, nameId, name, nums, linkEdits, addrs, birthday, birthdayId)
    }.getOrNull()

    private fun insertLink(r: LinkEdit, raw: Long?, back: Boolean): android.content.ContentProviderOperation {
        val b = android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
        if (back) b.withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0) else b.withValue(ContactsContract.Data.RAW_CONTACT_ID, raw)
        if (r.service == SocialLinks.WEB) return b.withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE)
            .withValue(ContactsContract.CommonDataKinds.Website.URL, r.value.trim())
            .withValue(ContactsContract.CommonDataKinds.Website.TYPE, ContactsContract.CommonDataKinds.Website.TYPE_OTHER).build()
        return if (r.service == SocialLinks.EMAIL) b.withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
            .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, r.value.trim())
            .withValue(ContactsContract.CommonDataKinds.Email.TYPE, ContactsContract.CommonDataKinds.Email.TYPE_OTHER).build()
        else b.withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Im.CONTENT_ITEM_TYPE)
            .withValue(ContactsContract.CommonDataKinds.Im.DATA, r.value.trim())
            .withValue(ContactsContract.CommonDataKinds.Im.TYPE, ContactsContract.CommonDataKinds.Im.TYPE_OTHER)
            .withValue(ContactsContract.CommonDataKinds.Im.PROTOCOL, ContactsContract.CommonDataKinds.Im.PROTOCOL_CUSTOM)
            .withValue(ContactsContract.CommonDataKinds.Im.CUSTOM_PROTOCOL, ContactBook.displayService(r.service)).build()
    }

    private fun insertAddress(a: AddressEdit, raw: Long?, back: Boolean): android.content.ContentProviderOperation {
        val b = android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
        if (back) b.withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0) else b.withValue(ContactsContract.Data.RAW_CONTACT_ID, raw)
        // Free-text address: Android stores it as is (street, city... not split).
        return b.withValue(ContactsContract.Data.MIMETYPE, P.CONTENT_ITEM_TYPE)
            .withValue(P.FORMATTED_ADDRESS, a.text.trim()).withValue(P.TYPE, a.type).build()
    }
    private fun insertBirthday(date: String, raw: Long?, back: Boolean): android.content.ContentProviderOperation {
        val b = android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
        if (back) b.withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0) else b.withValue(ContactsContract.Data.RAW_CONTACT_ID, raw)
        return b.withValue(ContactsContract.Data.MIMETYPE, E.CONTENT_ITEM_TYPE)
            .withValue(E.START_DATE, date).withValue(E.TYPE, E.TYPE_BIRTHDAY).build()
    }

    /** Saves; returns the contact id (new or existing), or null on failure. */
    fun save(ctx: Context, e: ContactEdit, before: ContactEdit?): Long? = runCatching {
        val PH = ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
        val NM = ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
        val ops = ArrayList<android.content.ContentProviderOperation>()
        val nums = e.numbers.filter { it.number.isNotBlank() }
        val name = e.name.trim()
        if (e.id == null) {
            val (type, account) = defaultAccount(ctx)
            ops += android.content.ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, type).withValue(ContactsContract.RawContacts.ACCOUNT_NAME, account).build()
            if (name.isNotEmpty()) ops += android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0).withValue(ContactsContract.Data.MIMETYPE, NM)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name).build()
            for (n in nums) ops += android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0).withValue(ContactsContract.Data.MIMETYPE, PH)
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, n.number.trim())
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, n.type).build()
            for (r in e.links) if (r.value.isNotBlank() && r.service.isNotBlank()) ops += insertLink(r, null, back = true)
            for (a in e.addresses) if (a.text.isNotBlank()) ops += insertAddress(a, null, back = true)
            e.birthday?.let { ops += insertBirthday(it, null, back = true) }
            val res = ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            val raw = android.content.ContentUris.parseId(res[0].uri!!)
            return ctx.contentResolver.query(ContactsContract.RawContacts.CONTENT_URI, arrayOf(ContactsContract.RawContacts.CONTACT_ID),
                "${ContactsContract.RawContacts._ID} = ?", arrayOf(raw.toString()), null)?.use { if (it.moveToFirst()) it.getLong(0) else null }
        }
        val raw = e.rawId ?: return null
        // The name
        if (before == null || name != before.name.trim()) {
            if (e.nameId != null) ops += android.content.ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(e.nameId.toString()))
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name)
                // Given/family names recomputed by Android from the full name
                .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, null)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, null)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME, null)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.PREFIX, null)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.SUFFIX, null).build()
            else ops += android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValue(ContactsContract.Data.RAW_CONTACT_ID, raw).withValue(ContactsContract.Data.MIMETYPE, NM)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name).build()
        }
        // Numbers: deleted, modified, added
        val kept = nums.mapNotNull { it.dataId }.toSet()
        before?.numbers?.forEach { a -> if (a.dataId != null && a.dataId !in kept)
            ops += android.content.ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(a.dataId.toString())).build() }
        for (n in nums) {
            val a = before?.numbers?.firstOrNull { it.dataId != null && it.dataId == n.dataId }
            if (n.dataId == null) ops += android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValue(ContactsContract.Data.RAW_CONTACT_ID, raw).withValue(ContactsContract.Data.MIMETYPE, PH)
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, n.number.trim())
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, n.type).build()
            else if (a == null || a.number.trim() != n.number.trim() || a.type != n.type)
                ops += android.content.ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(n.dataId.toString()))
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, n.number.trim())
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, n.type)
                    .withValue(ContactsContract.CommonDataKinds.Phone.LABEL, null).build()
        }
        // Links: deleted, modified (= replaced), added
        val keptLinks = e.links.filter { it.value.isNotBlank() && it.service.isNotBlank() }
        for (a in before?.links.orEmpty()) {
            val n = keptLinks.firstOrNull { it.dataId == a.dataId }
            if (a.dataId != null && (n == null || n.value.trim() != a.value.trim() || n.service.trim() != a.service.trim()))
                ops += android.content.ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(a.dataId.toString())).build()
        }
        for (n in keptLinks) {
            val a = before?.links?.firstOrNull { it.dataId != null && it.dataId == n.dataId }
            if (a == null || a.value.trim() != n.value.trim() || a.service.trim() != n.service.trim()) ops += insertLink(n, raw, back = false)
        }
        // Addresses: like links (a modified address is replaced).
        val keptAddresses = e.addresses.filter { it.text.isNotBlank() }
        for (a in before?.addresses.orEmpty()) {
            val n = keptAddresses.firstOrNull { it.dataId == a.dataId }
            if (a.dataId != null && (n == null || n.text.trim() != a.text.trim() || n.type != a.type))
                ops += android.content.ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(a.dataId.toString())).build()
        }
        for (n in keptAddresses) {
            val a = before?.addresses?.firstOrNull { it.dataId != null && it.dataId == n.dataId }
            if (a == null || a.text.trim() != n.text.trim() || a.type != n.type) ops += insertAddress(n, raw, back = false)
        }
        // Birthday: removed, changed (replaced) or added.
        if (before == null || e.birthday != before.birthday) {
            if (e.birthdayId != null) ops += android.content.ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(e.birthdayId.toString())).build()
            e.birthday?.let { ops += insertBirthday(it, raw, back = false) }
        }
        if (ops.isNotEmpty()) ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        e.id
    }.getOrNull()

    /** Deletes the contact (all its raw contacts). Irreversible: call only after confirmation. */
    fun delete(ctx: Context, id: Long): Boolean = runCatching {
        ctx.contentResolver.delete(android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id), null, null) > 0
    }.getOrDefault(false)
}

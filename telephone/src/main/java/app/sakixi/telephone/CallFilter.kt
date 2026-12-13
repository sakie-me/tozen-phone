package app.sakixi.telephone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService

/*
 * Unknown-caller filter. When on, a call from a number that is neither in the contacts nor called
 * from this phone in the last 30 days does not ring: it is rejected silently, so the caller
 * lands on voicemail (the greeting can invite them to leave a message or write).
 *
 * Two safeguards, because a filter that works too well can make you miss an important call:
 *  - the switch is at the top of RECENTS, one tap (not buried in settings);
 *  - every filtered call leaves a visible trace: in RECENTS ("FILTRÉ") and a quiet
 *    notification with CALL BACK.
 *
 * Nothing leaves the phone: Android asks this service, which answers by looking only at the
 * contacts and the call log, on the device.
 */
class CallFilterService : CallScreeningService() {
    override fun onScreenCall(d: Call.Details) {
        val allow = CallResponse.Builder().build()
        if (d.callDirection != Call.Details.DIRECTION_INCOMING) { respondToCall(d, allow); return }
        val n = d.handle?.schemeSpecificPart.orEmpty()
        // Telemarketing option: spoofed numbers and French telemarketing ranges, never someone known.
        val telemarketing = CallerChecks.refuseTelemarketing(this) &&
            (CallerChecks.isSpoofed(d) || CallerChecks.isLikelyTelemarketing(this, n))
        if (!CallFilter.isOn(this) && !telemarketing) { respondToCall(d, allow); return }
        if (n.isNotBlank() && CallFilter.isKnown(this, n)) { respondToCall(d, allow); return }
        respondToCall(d, CallResponse.Builder()
            .setDisallowCall(true)
            .setRejectCall(true)          // rejected: the carrier sends it to voicemail
            .setSkipCallLog(false)        // keeps the trace in RECENTS
            .setSkipNotification(true)    // no Android "missed call": our own notification says it
            .build())
        CallFilter.notifyBlocked(this, n)
    }
}

object CallFilter {
    private const val CHANNEL = "appel_filtre"

    fun isOn(ctx: Context) = ctx.getSharedPreferences("tel", Context.MODE_PRIVATE).getBoolean("filtre", false)
    fun set(ctx: Context, on: Boolean) = ctx.getSharedPreferences("tel", Context.MODE_PRIVATE).edit().putBoolean("filtre", on).apply()

    /** In the contacts, voicemail, or a number called from this phone in the last 30 days (an expected callback). */
    fun isKnown(ctx: Context, n: String): Boolean {
        if (isVoicemail(ctx, n)) return true
        val contact = runCatching {
            ctx.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n)),
                arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.moveToFirst() }
        }.getOrNull()
        // Contacts not readable: when in doubt, let it ring (never filter blindly).
        if (contact == null || contact) return true
        val country = CountryCodes.country(ctx)
        val since = System.currentTimeMillis() - 30L * 86_400_000L
        return runCatching {
            ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.NUMBER),
                "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.DATE} > ?", arrayOf(CallLog.Calls.OUTGOING_TYPE.toString(), since.toString()), null)
                ?.use { c ->
                    var found = false
                    while (!found && c.moveToNext()) found = android.telephony.PhoneNumberUtils.areSamePhoneNumber(c.getString(0).orEmpty(), n, country)
                    found
                } ?: false
        }.getOrDefault(false)
    }

    /** The visible trace: "Call filtered", the number, CALL BACK. Silent (no sound, no vibration). */
    fun notifyBlocked(ctx: Context, n: String) = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.fi_canal), NotificationManager.IMPORTANCE_LOW))
        val who = if (n.isBlank()) ctx.getString(R.string.numero_masque) else ContactBook.formatNumber(ctx, n).ifEmpty { n }
        val recents = PendingIntent.getActivity(ctx, 3,
            Intent(Intent.ACTION_VIEW).setClass(ctx, TelephoneActivity::class.java).setType(CallLog.Calls.CONTENT_TYPE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setContentTitle(ctx.getString(R.string.fi_titre))
            .setContentText(who)
            .setContentIntent(recents)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MISSED_CALL)
        if (n.isNotBlank()) b.addAction(Notification.Action.Builder(null, ctx.getString(R.string.fi_rappeler), PendingIntent.getActivity(ctx, n.hashCode(),
            Intent(Intent.ACTION_CALL, Uri.fromParts("tel", n, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)).build())
        nm.notify("filtre", n.hashCode(), b.build())
    }

    /** RECENTS is in plain sight: the filter traces no longer need to stay. */
    fun clearNotification(ctx: Context) = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.activeNotifications.filter { it.tag == "filtre" }.forEach { nm.cancel(it.tag, it.id) }
    }
}

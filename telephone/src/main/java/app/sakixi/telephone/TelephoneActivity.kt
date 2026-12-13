package app.sakixi.telephone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import app.sakixi.Palette
import android.window.OnBackInvokedDispatcher
import app.sakixi.EASE_OUT

/** Role requests already shown in this process (survives theme recreations, resets on the next launch). */
private var rolesRequested = false

/**
 * Tozen Phone main screen: contacts (letter wheel), contact card with call, recents, dialpad, options.
 * Also the default phone app (dialer role) and call screener; the in-call screen is CallActivity.
 */
class TelephoneActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(app.sakixi.FontScale.wrap(base))

    private lateinit var list: ContactList
    private lateinit var card: ContactCard
    private lateinit var editor: ContactEditor
    private lateinit var options: OptionsPanel
    private lateinit var dialpad: Dialpad
    private lateinit var tabBar: TabBar
    private lateinit var recents: RecentsList
    private lateinit var blocked: RecentsList
    private lateinit var menu: ActionMenu
    private lateinit var search: LinearLayout
    private lateinit var field: EditText
    private lateinit var results: LinearLayout
    private lateinit var mono: Typeface
    private var allContacts: List<Contact> = emptyList()
    private var found: List<Contact> = emptyList()
    private var keyboardShown = false
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        app.sakixi.Palette.applyToWindow(this)   // window background and system bars follow the theme
        app.sakixi.ThemeSync.track(this)   // remembers this screen's theme (see Palette.isStale)
        mono = Typeface.createFromAsset(assets, "mono.ttf")
        val monoLight = Typeface.createFromAsset(assets, "mono-light.ttf")
        list = ContactList(this, mono) { openCard(it) }
        card = ContactCard(this, mono, monoLight, onBack = { closeCard() }, onCall = { call(it) }, onMessage = { message(it) },
            onOpenAppLine = { (id, type), pkg ->
                // Straight into the app (no "open with..." question).
                // Variant of the app under another name (Threema Libre...): without forcing the name.
                val i = Intent(Intent.ACTION_VIEW).setDataAndType(
                    android.content.ContentUris.withAppendedId(android.provider.ContactsContract.Data.CONTENT_URI, id), type)
                runCatching { startActivity(Intent(i).setPackage(pkg)) }.onFailure { runCatching { startActivity(i) } }
            })
        card.visibility = View.GONE
        card.onEdit = { card.contact?.let { editContact(it.id) } }
        // SHOW ON MAP: the user's default maps app, with the address as the query.
        card.onOpenAddress = { a ->
            val ok = runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.text)))) }.isSuccess
            if (!ok) android.widget.Toast.makeText(this, getString(R.string.fc_pas_de_carte), android.widget.Toast.LENGTH_SHORT).show()
        }
        card.onOpenLink = { r ->
            val url = SocialLinks.url(r.service, r.value)
            // The link goes straight to the service's app if present: Android may otherwise hand it to the browser
            // (seen with Discord, whose discord.com links are not always recognized as its own).
            val view = url?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            val opened = view != null && (SocialLinks.pkg(this, r.service)?.let { p -> runCatching { startActivity(Intent(view).setPackage(p)) }.isSuccess } == true
                || runCatching { startActivity(view) }.isSuccess)
            // No profile URL (Discord or VRChat username...): the username is copied, and the app opens if installed.
            if (!opened) {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText(r.service, r.value))
                val appIntent = SocialLinks.appIntent(this, r.service)
                val launched = appIntent != null && runCatching { startActivity(appIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                android.widget.Toast.makeText(this, if (launched) getString(R.string.ta_copie_colle, ContactBook.displayService(r.service))
                    else getString(R.string.ta_copie, r.service), android.widget.Toast.LENGTH_LONG).show()
            }
        }
        card.onToggleStar = {
            card.contact?.let { ct ->
                if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(Manifest.permission.WRITE_CONTACTS), 3)
                else if (ContactBook.setStarred(this, ct.id, !card.isStarred)) {
                    card.isStarred = !card.isStarred
                    Thread { val l = ContactBook.contacts(this); runOnUiThread { allContacts = l; list.contacts = l } }.start()
                }
            }
        }
        list.onOpenSearch = { openSearch() }
        dialpad = Dialpad(this, mono, monoLight, onCall = { call(it) }, onVoicemail = {
            // "voicemail:" : Android dials the carrier's voicemail number, whatever it is.
            callUri(Uri.fromParts("voicemail", "", null))
        })
        dialpad.visibility = View.GONE
        recents = RecentsList(this, mono, monoLight) { r ->
            val c = CallHistory.lookup(this, r.number).second?.let { ContactBook.contact(this, it) }
            if (c != null) { openCard(c); card.origin = getString(R.string.tab_recents) }
            else { dialpad.number = r.number; tabBar.select(1); showTab(1) }   // unknown: number ready in the dialpad
        }
        recents.visibility = View.GONE
        menu = ActionMenu(this, mono, monoLight).apply { visibility = View.GONE }
        recents.onLongPress = { recentMenu(it) }
        recents.onLink = { openBlocked() }
        // Unknown-caller filter: the switch, within reach of a tap.
        recents.onLeftLink = {
            CallFilter.set(this, !CallFilter.isOn(this)); updateFilter()
            android.widget.Toast.makeText(this, if (CallFilter.isOn(this)) getString(R.string.ta_filtre_on) else getString(R.string.ta_filtre_off), android.widget.Toast.LENGTH_SHORT).show()
        }
        updateFilter()
        editor = ContactEditor(this, mono, monoLight,
            onCancel = { leaveEditor() },
            onSave = { saveContact(it) },
            onDelete = { e -> e.id?.let { id ->
                menu.open(e.name.ifBlank { getString(R.string.ta_ce_contact) }, getString(R.string.ta_efface), listOf(
                    ActionMenu.Action(getString(R.string.ta_supprimer), isDanger = true) {
                        Thread { val ok = ContactWriter.delete(this, id); runOnUiThread {
                            if (ok) { editor.close(); card.visibility = View.GONE; reloadContacts() }
                        } }.start()
                    },
                    ActionMenu.Action(getString(R.string.ta_annuler)) {},
                )) } },
            pickService = { pick ->
                menu.open(getString(R.string.ta_ajouter_reseau), "", SocialLinks.SERVICES.map { s -> ActionMenu.Action(if (s == "AUTRE") getString(R.string.autre) else s) { pick(s) } })
            })
        list.link = getString(R.string.ta_nouveau)
        list.onLink = { newContact(null) }
        // Blocked numbers: panel over RECENTS; a tap or long press = unblock, copy...
        blocked = RecentsList(this, mono, monoLight) { blockedMenu(it) }.apply {
            visibility = View.GONE; backLabel = getString(R.string.tab_recents); title = getString(R.string.ta_bloques_titre); emptyText = getString(R.string.ta_aucun_bloque)
            info = { r -> if (r.name != null) ContactBook.formatNumber(this@TelephoneActivity, r.number).ifEmpty { r.number } else getString(R.string.re_bloque) }
            onBack = { closeBlocked() }
        }
        blocked.onLongPress = { blockedMenu(it) }
        tabBar = TabBar(this, mono, listOf(getString(R.string.tab_contacts), getString(R.string.tab_clavier), getString(R.string.tab_recents))) { showTab(it) }
        options = OptionsPanel(this, mono, monoLight) { options.close() }
        options.onFilterChange = { updateFilter() }
        options.onDisplayChange = { list.invalidate(); recents.invalidate(); blocked.invalidate() }
        tabBar.onOpenOptions = { closeSearch(); options.open() }
        // Options reopened at the same spot after a theme change, or if Android rebuilt the screen.
        val optionsY = if (app.sakixi.ThemeOptions.reopenAt >= 0) app.sakixi.ThemeOptions.reopenAt else state?.getInt("options_y", -1) ?: -1
        app.sakixi.ThemeOptions.reopenAt = -1
        if (optionsY >= 0) options.open(optionsY, instant = true)
        app.sakixi.ThemeOptions.offerIfNeeded(this, mono, monoLight)
        tabBar.onOpenCall = { startActivity(Intent(this, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        setContentView(FrameLayout(this).also { root ->
            root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {   // once, after all layers are in place
                    root.viewTreeObserver.removeOnPreDrawListener(this)
                    app.sakixi.hideCovered(root, listOf(search, blocked, card, editor, options, menu))
                    return true
                }
            })
        }.apply {
            addView(list, FrameLayout.LayoutParams(-1, -1))
            addView(dialpad, FrameLayout.LayoutParams(-1, -1))
            addView(recents, FrameLayout.LayoutParams(-1, -1))
            addView(tabBar, FrameLayout.LayoutParams(-1, -1))
            addView(buildSearch(), FrameLayout.LayoutParams(-1, -1))
            addView(blocked, FrameLayout.LayoutParams(-1, -1))
            addView(card, FrameLayout.LayoutParams(-1, -1))
            addView(editor, FrameLayout.LayoutParams(-1, -1))
            addView(options, FrameLayout.LayoutParams(-1, -1))
            addView(menu, FrameLayout.LayoutParams(-1, -1))
        })
        checkLaunchedFromLauncher(); handleRequest(intent)
        window.insetsController?.hide(WindowInsets.Type.statusBars())
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            if (menu.isOpen) menu.close()
            else if (editor.isOpen) leaveEditor()
            else if (options.isOpen) options.close()
            else if (card.visibility == View.VISIBLE) closeCard()
            else if (blocked.visibility == View.VISIBLE) closeBlocked()
            else if (search.visibility == View.VISIBLE) closeSearch()
            // Arrived on the dialpad from recents: back returns there instead of leaving the app.
            else if (tabHistory.isNotEmpty()) { val i = tabHistory.removeLast(); tabBar.select(i); showTab(i, isBack = true) }
            // At the end: back NEVER leaves to Android's home (that is a swipe from the bottom).
            // Only exception: opened by another app (a "tel:" link), then control goes back to that app.
            else if (openedByOtherApp) { openedByOtherApp = false; finish() }
        }
    }

    private val permissions = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.POST_NOTIFICATIONS)
    private fun hasContacts() = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    // ---- Ongoing call: the red "CALL 01:23" tab, refreshed every second
    private val callListener = { updateCallTab() }
    private val callTick = object : Runnable { override fun run() { updateCallTab(); tabBar.postDelayed(this, 1000) } }
    private fun updateCallTab() {
        val c = Calls.mainCall?.takeIf { it.state != android.telecom.Call.STATE_DISCONNECTED }
        tabBar.callLabel = c?.let { a ->
            if (a.state == android.telecom.Call.STATE_RINGING) getString(R.string.ap_entrant)
            else Calls.startTimes[a]?.let { val t = (System.currentTimeMillis() - it) / 1000; getString(R.string.ta_appel_chrono, t / 60, t % 60) } ?: getString(R.string.ap_appel_pp)
        }
    }
    override fun onStart() { super.onStart(); Calls.listen(callListener); tabBar.post(callTick) }
    override fun onStop() { options.save(); Calls.unlisten(callListener); tabBar.removeCallbacks(callTick); super.onStop() }

    private fun updateFilter() {
        val on = CallFilter.isOn(this)
        recents.leftLink = if (on) getString(R.string.ta_inconnus_filtres) else getString(R.string.ta_filtre_non)
        recents.leftLinkLit = on
    }

    /** The call log (access granted automatically to the default phone app). */
    private fun loadRecents() {
        if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            recents.empty = getString(R.string.ta_autoriser_journal)
            recents.onEmptyTap = { requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG), 2) }
            return
        }
        recents.empty = null
        CallHistory.lastRead?.let { if (recents.recents !== it) recents.recents = it }    // immediately, from memory
        Thread {
            val l = CallHistory.read(this); CallHistory.lastRead = l
            val b = CallHistory.blockedCalls(this)
            runOnUiThread {
                recents.recents = l
                recents.link = if (b.isEmpty()) null else getString(R.string.ta_bloques_lien, b.size)
                if (blocked.visibility == View.VISIBLE) blocked.recents = b
            }
        }.start()
        if (recents.visibility == View.VISIBLE) markMissedCallsSeen()
    }

    /** Recents are on screen: missed calls count as seen and their notification is cleared (default-app role). */
    private fun markMissedCallsSeen() {
        runCatching { getSystemService(android.telecom.TelecomManager::class.java)?.cancelMissedCallsNotification() }
        CallFilter.clearNotification(this)
        Thread {
            runCatching {
                contentResolver.update(android.provider.CallLog.Calls.CONTENT_URI,
                    android.content.ContentValues().apply { put(android.provider.CallLog.Calls.NEW, 0); put(android.provider.CallLog.Calls.IS_READ, 1) },
                    "${android.provider.CallLog.Calls.NEW} = 1 AND ${android.provider.CallLog.Calls.TYPE} = ${android.provider.CallLog.Calls.MISSED_TYPE}", null)
            }
        }.start()
    }

    override fun onDestroy() { app.sakixi.ThemeOptions.forgetDialog(this); app.sakixi.ThemeSync.forget(this); super.onDestroy() }

    override fun onSaveInstanceState(b: Bundle) {
        super.onSaveInstanceState(b)
        if (::options.isInitialized && options.isOpen) b.putInt("options_y", options.position)
    }

    override fun onResume() {
        super.onResume()
        // Theme changed (here or in the other app): the screen is rebuilt with the new palette.
        if (app.sakixi.Palette.isStale(this)) { recreate(); return }
        // First the roles (default phone app, then call screening), the contacts prompt comes on the next resume.
        if (requestRoles()) return
        loadRecents()          // preloaded at launch: the RECENTS tab is ready before it is touched
        if (!hasContacts()) {
            list.empty = getString(R.string.ta_autoriser_contacts)
            list.onEmptyTap = {
                if (shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS) ||
                    !getSharedPreferences("tel", MODE_PRIVATE).getBoolean("demande", false)) {
                    getSharedPreferences("tel", MODE_PRIVATE).edit().putBoolean("demande", true).apply()
                    requestPermissions(permissions, 1)
                } else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
            if (!getSharedPreferences("tel", MODE_PRIVATE).getBoolean("demande", false)) list.onEmptyTap()
            return
        }
        Thread {
            val l = ContactBook.contacts(this)
            runOnUiThread { allContacts = l; list.empty = if (l.isEmpty()) getString(R.string.ta_aucun_contact) else null; list.contacts = l }
        }.start()
    }

    /**
     * Asks Android to make Tozen Phone the default phone app, then the call screener.
     * Once per launch at most: Android itself stops showing its dialog after repeated refusals.
     * Returns true when a request window was opened.
     */
    private fun requestRoles(): Boolean {
        if (rolesRequested) return false
        rolesRequested = true
        val rm = getSystemService(android.app.role.RoleManager::class.java) ?: return false
        val role = when {
            !rm.isRoleHeld(android.app.role.RoleManager.ROLE_DIALER) -> android.app.role.RoleManager.ROLE_DIALER
            !rm.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING) -> android.app.role.RoleManager.ROLE_CALL_SCREENING
            else -> return false
        }
        @Suppress("DEPRECATION")
        return runCatching { startActivityForResult(rm.createRequestRoleIntent(role), if (role == android.app.role.RoleManager.ROLE_DIALER) 7 else 8) }.isSuccess
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        // Default phone app granted: chain straight to call screening.
        if (requestCode == 7) {
            val rm = getSystemService(android.app.role.RoleManager::class.java)
            if (rm != null && rm.isRoleHeld(android.app.role.RoleManager.ROLE_DIALER) &&
                !rm.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING))
                @Suppress("DEPRECATION") runCatching { startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING), 8) }
        }
    }

    // ---- Contact management, inside the app (no third-party app for it)
    private fun canWriteContacts(): Boolean {
        if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED) return true
        requestPermissions(arrayOf(Manifest.permission.WRITE_CONTACTS), 3); return false
    }
    private fun editContact(id: Long) {
        if (!canWriteContacts()) return
        Thread { val e = ContactWriter.read(this, id); runOnUiThread { if (e != null) editor.open(e) } }.start()
    }
    private fun newContact(number: String?) {
        if (!canWriteContacts()) return
        editor.open(ContactEdit(null, null, null, "",
            mutableListOf(NumberEdit(null, number.orEmpty(), android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE))))
    }
    /** Cancel / back gesture: if changes are unsaved, ask first. */
    private fun leaveEditor() {
        if (!editor.isModified) { editor.close(); return }
        menu.open(getString(R.string.ta_pas_enregistre), getString(R.string.ta_perdus), listOf(
            ActionMenu.Action(getString(R.string.ta_abandonner), isDanger = true) { editor.close() },
            ActionMenu.Action(getString(R.string.ta_continuer)) {},
        ))
    }
    private fun saveContact(e: ContactEdit) {
        if (e.name.isBlank() && e.numbers.all { it.number.isBlank() }) { editor.close(); return }
        val before = if (e.id == null) null else ContactWriter.read(this, e.id)
        Thread {
            val id = ContactWriter.save(this, e, before)
            val c = id?.let { ContactBook.contact(this, it) }
            runOnUiThread {
                editor.close()
                reloadContacts()
                if (c != null) { val o = if (card.visibility == View.VISIBLE) card.origin else getString(R.string.tab_contacts); openCard(c, animate = card.visibility != View.VISIBLE); card.origin = o }
            }
        }.start()
    }
    private fun reloadContacts() {
        Thread { val l = ContactBook.contacts(this); runOnUiThread { allContacts = l; list.empty = if (l.isEmpty()) getString(R.string.ta_aucun_contact) else null; list.contacts = l } }.start()
    }

    private fun openBlocked() {
        Thread { val b = CallHistory.blockedCalls(this); runOnUiThread { blocked.recents = b } }.start()
        blocked.visibility = View.VISIBLE
    }
    private fun closeBlocked() { blocked.visibility = View.GONE }

    /** A blocked number was tapped: unblock it (and a few useful actions). */
    private fun blockedMenu(r: Recent) {
        val n = r.number
        val readable = ContactBook.formatNumber(this, n).ifEmpty { n }
        menu.open(r.name ?: readable, if (r.name != null) readable else getString(R.string.re_bloque), listOf(
            ActionMenu.Action(getString(R.string.ta_debloquer)) {
                runCatching { android.provider.BlockedNumberContract.unblock(this, n) }
                loadRecents()
                Thread { val b = CallHistory.blockedCalls(this); runOnUiThread { blocked.recents = b } }.start()
            },
            ActionMenu.Action(getString(R.string.ta_copier)) {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("numéro", n))
            },
        ))
    }

    /** Long press on a recent call: actions on that number. */
    private fun recentMenu(r: Recent) {
        val n = r.number
        val readable = ContactBook.formatNumber(this, n).ifEmpty { n }
        if (n.isBlank()) return                              // hidden number: nothing to do
        val isBlocked = runCatching { android.provider.BlockedNumberContract.isBlocked(this, n) }.getOrDefault(false)
        val l = mutableListOf<ActionMenu.Action>()
        l += if (isBlocked) ActionMenu.Action(getString(R.string.ta_debloquer)) {
            runCatching { android.provider.BlockedNumberContract.unblock(this, n) }
            loadRecents()
        } else ActionMenu.Action(getString(R.string.ta_bloquer), isDanger = true) {
            // Android's block list: no more calls or texts from this number (default phone app only).
            runCatching { contentResolver.insert(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                android.content.ContentValues().apply { put(android.provider.BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, n) }) }
            loadRecents()
        }
        if (CallHistory.lookup(this, n).second == null) l += ActionMenu.Action(getString(R.string.ta_ajouter_contacts)) { newContact(n) }
        l += ActionMenu.Action(getString(R.string.ta_sms)) { message(n) }
        l += ActionMenu.Action(getString(R.string.ta_copier)) {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("numéro", n))
        }
        l += ActionMenu.Action(getString(R.string.ta_suppr_hist)) { if (CallHistory.delete(this, r)) loadRecents() }
        menu.open(r.name ?: readable, if (r.name != null) readable else (if (isBlocked) getString(R.string.re_bloque) else ""), l)
    }

    // Visited tabs: the back gesture pops them one by one (rule: back ALWAYS returns to the previous panel;
    // the app only closes when nothing is left behind).
    private val tabHistory = ArrayDeque<Int>()
    private var currentTab = 0
    private var openedByOtherApp = false

    /** Tab chosen: the content switches instantly. */
    private fun showTab(i: Int, isBack: Boolean = false) {
        if (!isBack && i != currentTab) {
            tabHistory.remove(i); tabHistory.remove(currentTab)   // no A>B>A>B loops: each tab appears once
            tabHistory.addLast(currentTab)
        }
        currentTab = i
        list.visibility = if (i == 0) View.VISIBLE else View.GONE
        dialpad.visibility = if (i == 1) View.VISIBLE else View.GONE
        recents.visibility = if (i == 2) View.VISIBLE else View.GONE
        if (i == 2) loadRecents()
        if (i != 2) blocked.visibility = View.GONE
    }

    // ---- Card requested by the launcher search: extra "contact" = contact id.
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); checkLaunchedFromLauncher(); handleRequest(i) }

    /** Opened from the launcher: at the end of the history, back returns to the launcher (the previous panel).
     *  Opened from Android's home: back at the end does nothing. */
    private fun checkLaunchedFromLauncher() {
        if (referrer?.host == "app.tozen.launcher") { openedByOtherApp = true; tabHistory.clear() }
        else if (intent?.action == Intent.ACTION_MAIN) openedByOtherApp = false
    }
    private fun handleRequest(i: Intent?) {
        // "ADD A CALL" from the call screen: the dialpad, empty.
        if (i?.getBooleanExtra("clavier", false) == true) {
            i.removeExtra("clavier")
            closeSearch(); if (card.visibility == View.VISIBLE) card.visibility = View.GONE
            dialpad.number = ""; tabBar.select(1, animate = false); showTab(1)
            return
        }
        // Missed-call notification tapped: call history, RECENTS tab.
        if (i?.action == Intent.ACTION_VIEW && i.type == android.provider.CallLog.Calls.CONTENT_TYPE) {
            closeSearch(); if (card.visibility == View.VISIBLE) card.visibility = View.GONE
            tabBar.select(2, animate = false); showTab(2)
            i.action = Intent.ACTION_MAIN
            return
        }
        // "Dial this number" from another app (tel: link, a website button...): dialpad, number ready.
        if (i?.action == Intent.ACTION_DIAL || i?.action == Intent.ACTION_VIEW) {
            closeSearch(); if (card.visibility == View.VISIBLE) card.visibility = View.GONE
            tabBar.select(1, animate = false); showTab(1); tabHistory.clear(); openedByOtherApp = true   // came from another app: back goes there
            dialpad.number = i.data?.schemeSpecificPart.orEmpty()
            i.action = Intent.ACTION_MAIN
            return
        }
        // Development: "--ez role true" opens Android's request to become the default phone app.
        if (i?.getBooleanExtra("role", false) == true) {
            i.removeExtra("role")
            val rm = getSystemService(android.app.role.RoleManager::class.java)
            if (!rm.isRoleHeld(android.app.role.RoleManager.ROLE_DIALER))
                startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_DIALER), 7)
        }
        val id = i?.getLongExtra("contact", -1L) ?: -1L
        if (id < 0 || !hasContacts()) return
        i?.removeExtra("contact")
        Thread {
            val c = ContactBook.contact(this, id) ?: return@Thread
            runOnUiThread { closeSearch(); openCard(c, animate = false) }
        }.start()
    }

    // ---- Search in contacts only (same style as the launcher's).
    private fun buildSearch(): View {
        search = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BACKGROUND)
            visibility = View.GONE
            isClickable = true
            setPadding(dp(28f), dp(72f), dp(28f), 0)
            setOnApplyWindowInsetsListener { v, ins ->
                v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight,
                    ins.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.navigationBars()).bottom)
                // A single Back gesture: the keyboard closing closes the search with it.
                val keyboard = ins.isVisible(WindowInsets.Type.ime())
                if (keyboardShown && !keyboard && visibility == View.VISIBLE) post { closeSearch() }
                keyboardShown = keyboard
                ins
            }
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(this).apply {
            text = "›"; typeface = mono; textSize = 22f; setTextColor(Palette.ACCENT); setPadding(0, 0, dp(12f), 0)
        })
        field = EditText(this).apply {
            typeface = mono; textSize = 20f; letterSpacing = 0.06f
            setTextColor(Palette.TEXT); setHintTextColor(Palette.TEXT_MUTED); hint = getString(R.string.ta_hint)
            background = null; setPadding(0, dp(10f), 0, dp(10f)); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_PERSON_NAME
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            textCursorDrawable = GradientDrawable().apply { setColor(Palette.ACCENT); setSize(dp(2f), dp(24f)) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = filter(s.toString())
            })
            setOnEditorActionListener { _, _, _ -> found.firstOrNull()?.let { pick(it) }; true }
        }
        row.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        search.addView(row)
        search.addView(View(this).apply { setBackgroundColor(Palette.ACCENT_LINE) },
            LinearLayout.LayoutParams(-1, dp(1f)).apply { bottomMargin = dp(8f) })
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        search.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(results)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        return search
    }

    private fun filter(typed: String) {
        val t = stripAccents(typed.trim())
        // Start of the name or of a word in it first ("mam" -> Maman), then matches elsewhere.
        found = if (t.isEmpty()) emptyList() else allContacts.filter { it.key.contains(t) }
            .sortedBy { if (it.key.startsWith(t)) 0 else if (it.key.contains(" $t")) 1 else 2 }
        results.removeAllViews()
        for ((i, c) in found.withIndex()) {
            results.addView(TextView(this).apply {
                text = c.name.uppercase(java.util.Locale.FRENCH); typeface = mono; textSize = 18f; letterSpacing = 0.06f
                setTextColor(if (i == 0) Palette.TEXT else Palette.TEXT_SECONDARY)
                // The first result (in white) scrolls if too long; the others stay truncated.
                isSingleLine = true
                if (i == 0) { ellipsize = android.text.TextUtils.TruncateAt.MARQUEE; marqueeRepeatLimit = -1; isSelected = true }
                else ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                background = StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(Palette.PRESSED)) }
                setOnClickListener { pick(c) }
            }, LinearLayout.LayoutParams(-1, dp(52f)))
        }
    }

    private fun pick(c: Contact) { openCard(c) }

    private fun openSearch() {
        if (allContacts.isEmpty()) return
        field.setText(""); filter("")
        search.visibility = View.VISIBLE
        field.requestFocus()
        field.post { getSystemService(InputMethodManager::class.java).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun closeSearch() {
        if (!::search.isInitialized || search.visibility != View.VISIBLE) return
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
        keyboardShown = false
        field.clearFocus()
        search.visibility = View.GONE
    }

    private fun openCard(c: Contact, animate: Boolean = true) {
        card.origin = getString(R.string.tab_contacts)
        card.isStarred = ContactBook.isStarred(this, c.id)
        card.contact = c
        card.numbers = emptyList(); card.messagingApps = emptyList(); card.history = emptyList(); card.links = emptyList()
        card.addresses = emptyList(); card.birthday = null
        Thread {
            val n = ContactBook.numbers(this, c.id); val m = ContactBook.messagingApps(this, c.id); val r = ContactBook.links(this, c.id)
            val ad = ContactBook.addresses(this, c.id); val an = ContactBook.birthday(this, c.id)
            runOnUiThread { if (card.contact === c) { card.numbers = n; card.messagingApps = m; card.links = r; card.addresses = ad; card.birthday = an } }
            if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
                val h = CallHistory.history(this, n.map { it.number })
                runOnUiThread { if (card.contact === c) card.history = h }
            }
        }.start()
        // Slides in from the right (entering), like a launcher folder.
        // From the search: the keyboard is put away, the search stays behind (Back returns to it).
        if (::field.isInitialized) getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
        card.animate().cancel()
        card.visibility = View.VISIBLE
        if (!animate) { card.alpha = 1f; card.translationX = 0f; return }
        card.alpha = 0f; card.translationX = 28f * resources.displayMetrics.density
        card.animate().alpha(1f).translationX(0f).setDuration(180).setInterpolator(EASE_OUT).start()
    }

    private fun closeCard() {
        card.animate().cancel()
        card.animate().alpha(0f).translationX(28f * resources.displayMetrics.density).setDuration(130).setInterpolator(EASE_OUT)
            .withEndAction { card.visibility = View.GONE }.start()
    }

    /** SMS: opens the user's default SMS app with the recipient filled in (no permission needed). */
    private fun message(number: String) {
        runCatching { startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))) }
    }

    private fun call(number: String) = callUri(Uri.fromParts("tel", number, null))

    /**
     * Places a call. As the default phone app we go through TelecomManager.placeCall: it is the only path
     * that lets EMERGENCY numbers (112...) through. A plain ACTION_CALL to 112 is sent back by Android
     * to the default phone app, i.e. us: loop, no call.
     */
    private fun callUri(uri: Uri) {
        val tm = getSystemService(android.telecom.TelecomManager::class.java)
        val isDefault = tm?.defaultDialerPackage == packageName
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            if (isDefault && runCatching { tm!!.placeCall(uri, Bundle()) }.isSuccess) return
            if (runCatching { startActivity(Intent(Intent.ACTION_CALL, uri)) }.isSuccess) return
        }
        // Without the permission, or as a last resort: the system dialer, number ready.
        runCatching { startActivity(Intent(Intent.ACTION_DIAL, uri)) }
    }
}

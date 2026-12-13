package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.sakixi.Palette

/** The phone's settings, kept on the device (nothing leaves it). */
object PhonePrefs {
    private const val MAX = 6
    /** Starting messages: neutral (no feminine or masculine agreement); each user rewrites them. */
    fun defaultMessages(ctx: Context) = listOf(
        ctx.getString(R.string.msg_1), ctx.getString(R.string.msg_2), ctx.getString(R.string.msg_3),
    )
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("tel", Context.MODE_PRIVATE)

    /** The messages of "DECLINE WITH A MESSAGE" (may be empty: WRITE A MESSAGE... remains). */
    fun messages(ctx: Context): List<String> =
        prefs(ctx).getString("messages", null)?.split('\n')?.filter { it.isNotBlank() } ?: defaultMessages(ctx)

    fun saveMessages(ctx: Context, l: List<String>) {
        val clean = l.map { it.replace('\n', ' ').trim() }.filter { it.isNotEmpty() }.take(MAX)
        prefs(ctx).edit().putString("messages", clean.joinToString("\n")).apply()
    }

    const val MAX_MESSAGES = MAX

    /** How names are written in CONTACTS, RECENTS and the card (DISPLAY option).
     *  0 = FIRST LAST (default) · 1 = First LAST · 2 = First Last. */
    fun nameStyleLabels(ctx: Context) = listOf(ctx.getString(R.string.noms_0), ctx.getString(R.string.noms_1), ctx.getString(R.string.noms_2))   // each choice shows itself
    fun nameStyle(ctx: Context) = prefs(ctx).getInt("noms", 0).coerceIn(0, 2)
    fun setNameStyle(ctx: Context, s: Int) { prefs(ctx).edit().putInt("noms", s).apply() }

    /** First letter of each word (and after a hyphen: Jean-Pierre) always capitalized. */
    private fun capitalize(s: String): String {
        val b = StringBuilder(s.length); var atStart = true
        for (c in s) { b.append(if (atStart) c.uppercaseChar() else c); atStart = c == ' ' || c == '-' }
        return b.toString()
    }

    /** The name as displayed. "First LAST": the family name comes from Android's separate field;
     *  a contact without a family name ("Maman") is written as in Normal. */
    fun displayName(ctx: Context, name: String): String = when (nameStyle(ctx)) {
        0 -> name.uppercase(java.util.Locale.FRENCH)
        1 -> {
            val family = ContactBook.familyNames[name]
            val i = if (family == null) -1 else name.lastIndexOf(family, ignoreCase = true)
            if (family == null || i < 0) capitalize(name)
            else capitalize(name.substring(0, i)) + name.substring(i, i + family.length).uppercase(java.util.Locale.FRENCH) + capitalize(name.substring(i + family.length))
        }
        else -> capitalize(name)
    }
}

/**
 * OPTIONS panel (opened from the tab row). Everything saves by itself: no SAVE button,
 * closing keeps it (like iPhone settings).
 *  - Unknown-caller filter: the same switch as in RECENTS.
 *  - Decline messages: rewrite, remove (x), add, restore the defaults.
 */
@SuppressLint("ViewConstructor")
class OptionsPanel(ctx: Context, private val mono: Typeface, private val monoLight: Typeface, private val onCloseRequest: () -> Unit) : LinearLayout(ctx) {
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    val isOpen get() = visibility == VISIBLE
    /** Called when the filter switch changes (RECENTS refreshes). */
    var onFilterChange: () -> Unit = {}
    /** Called when the name display option changes (lists redraw). */
    var onDisplayChange: () -> Unit = {}
    private val namesState = TextView(ctx)

    private val filterState = TextView(ctx)
    private val stateTelemarketing = TextView(ctx)
    private val rows = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val addButton: TextView
    private val fields = ArrayList<EditText>()

    private fun cursor() = GradientDrawable().apply { setColor(Palette.ACCENT); setSize(dp(2f), dp(22f)) }
    private fun label(t: String) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Palette.TEXT_SECONDARY)
    }
    private fun note(t: String) = TextView(context).apply {
        text = t; typeface = mono; textSize = 11f; letterSpacing = 0.08f; setTextColor(Palette.TEXT_SECONDARY); setLineSpacing(0f, 1.3f)
    }
    private fun action(t: String, color: Int = Palette.ACCENT, run: () -> Unit) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(color)
        setPadding(0, dp(14f), 0, dp(14f))
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); run() }
    }

    private lateinit var scrollView: ScrollView

    init {
        orientation = VERTICAL
        setBackgroundColor(Palette.BACKGROUND)
        isClickable = true
        visibility = GONE
        setPadding(dp(28f), dp(72f), dp(28f), 0)
        setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight,
                ins.getInsets(WindowInsets.Type.ime()).bottom)   // keyboard only: the chibi touches the bottom of the screen, as in Tozen Home
            ins
        }
        // Header like the control panel and EDIT: title on the left (white, red line below),
        // action on the right in red. A grey "OPTIONS" on the right invited taps.
        val header = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(ctx).apply { text = context.getString(R.string.opt_titre); typeface = mono; textSize = 15f; letterSpacing = 0.08f; setTextColor(Palette.TEXT) })
        header.addView(View(ctx), LayoutParams(0, 1, 1f))
        header.addView(action(context.getString(R.string.fermer)) { onCloseRequest() })
        addView(header)
        addView(View(ctx).apply { setBackgroundColor(Palette.ACCENT_LINE) }, LayoutParams(dp(28f), dp(2f)).apply { topMargin = dp(2f) })

        val body = LinearLayout(ctx).apply { orientation = VERTICAL }

        // Unknown-caller filter: the whole row toggles.
        body.addView(label(context.getString(R.string.po_filtre)).apply { setPadding(0, dp(32f), 0, 0) })
        val filterRow = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12f), 0, dp(12f))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                CallFilter.set(context, !CallFilter.isOn(context)); refreshFilter(); onFilterChange()
            }
        }
        filterRow.addView(TextView(ctx).apply {
            text = context.getString(R.string.po_refuser); typeface = monoLight; textSize = 18f; setTextColor(Palette.TEXT)
        }, LayoutParams(0, -2, 1f))
        filterState.apply { typeface = mono; textSize = 12f; letterSpacing = 0.12f }
        filterRow.addView(filterState)
        body.addView(filterRow)
        body.addView(note(context.getString(R.string.po_filtre_note)))

        // Telemarketing: French telemarketing ranges and spoofed numbers, independent of the unknown callers filter.
        val lineTelemarketing = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(24f), 0, dp(12f))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                CallerChecks.setRefuseTelemarketing(context, !CallerChecks.refuseTelemarketing(context)); refreshFilter()
            }
        }
        lineTelemarketing.addView(TextView(ctx).apply {
            text = context.getString(R.string.po_telemarketing); typeface = monoLight; textSize = 18f; setTextColor(Palette.TEXT)
        }, LayoutParams(0, -2, 1f))
        stateTelemarketing.apply { typeface = mono; textSize = 12f; letterSpacing = 0.12f }
        lineTelemarketing.addView(stateTelemarketing)
        body.addView(lineTelemarketing)
        body.addView(note(context.getString(R.string.po_telemarketing_note)))

        // Name display: the whole row toggles, like the filter.
        body.addView(label(context.getString(R.string.po_affichage)).apply { setPadding(0, dp(40f), 0, 0) })
        val caseRow = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12f), 0, dp(12f))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                PhonePrefs.setNameStyle(context, (PhonePrefs.nameStyle(context) + 1) % 3); refreshNames(); onDisplayChange()
            }
        }
        caseRow.addView(TextView(ctx).apply {
            text = context.getString(R.string.po_noms); typeface = monoLight; textSize = 18f; setTextColor(Palette.TEXT)
        }, LayoutParams(0, -2, 1f))
        namesState.apply { typeface = mono; textSize = 12f; letterSpacing = 0.06f; setTextColor(Palette.ACCENT) }
        caseRow.addView(namesState)
        body.addView(caseRow)

        // THEME: a tap rebuilds the screen with the new palette, options reopened at the same spot.
        body.addView(label(context.getString(app.sakixi.commun.R.string.theme_title)).apply { setPadding(0, dp(40f), 0, 0) })
        body.addView(app.sakixi.ThemeOptions.tiles(context, mono) {
            save()
            app.sakixi.ThemeOptions.reopenAt = scrollView.scrollY
            (context as? android.app.Activity)?.recreate()
        })

        // LANGUAGE: re-read first, then AUTOMATIC.
        body.addView(label(context.getString(R.string.opt_langue)).apply { setPadding(0, dp(40f), 0, 0) })
        body.addView(app.sakixi.languageRows(context, mono, monoLight, context.getString(R.string.langue_auto)))

        // Decline messages
        body.addView(label(context.getString(R.string.po_messages)).apply { setPadding(0, dp(40f), 0, dp(4f)) })
        body.addView(note(context.getString(R.string.po_messages_note)))
        body.addView(rows)
        addButton = action(context.getString(R.string.po_ajouter_msg)) {
            read().let { l -> if (l.size < PhonePrefs.MAX_MESSAGES) fill(l + "", focusLast = true) }
        }
        body.addView(addButton)
        body.addView(action(context.getString(R.string.po_retablir), Palette.TEXT_SECONDARY) {
            PhonePrefs.defaultMessages(context).let { PhonePrefs.saveMessages(context, it); fill(it) }
        }.apply { setPadding(0, dp(24f), 0, dp(32f)) })

        body.addView(label(context.getString(R.string.opt_gestes)).apply { setPadding(0, dp(8f), 0, dp(8f)) })
        body.addView(app.sakixi.gestureRows(context, mono, listOf(
            context.getString(R.string.g_tirer_contacts) to context.getString(R.string.g_chercher),
            context.getString(R.string.g_long_recent) to context.getString(R.string.g_actions),
            context.getString(R.string.g_long_effacer) to context.getString(R.string.g_tout_effacer),
        )).apply { setPadding(0, 0, 0, dp(40f)) })

        // ABOUT, as in Tozen Home.
        body.addView(label(context.getString(R.string.opt_apropos)).apply { setPadding(0, dp(8f), 0, dp(4f)) })
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()
        body.addView(TextView(ctx).apply {
            text = "Tozen Phone" + if (version.isNotEmpty()) "  ·  $version" else ""
            typeface = monoLight; textSize = 18f; setTextColor(Palette.TEXT); setPadding(0, dp(8f), 0, dp(4f))
        })
        body.addView(action(context.getString(R.string.opt_par), Palette.TEXT_SECONDARY) {
            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://sakie.me")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }.apply { setPadding(0, dp(12f), 0, dp(12f)) })
        body.addView(note(context.getString(R.string.po_credits)).apply { setPadding(0, dp(4f), 0, dp(32f)) })
        body.addView(TextView(ctx).apply {
            text = "Made with care, curiosity,\nand a little stubbornness.\nThank you for using Tozen Phone ღ\n\n- Sakuya"
            typeface = monoLight; textSize = 14f; setTextColor(Palette.TEXT); gravity = Gravity.CENTER
            setLineSpacing(dp(6f).toFloat(), 1f); setPadding(0, dp(8f), 0, dp(28f))
        }, LayoutParams(-1, -2))
        // Static chibi, cut at mid-shorts, placed at the very bottom: it runs off the screen edge.
        body.addView(android.widget.ImageView(ctx).apply {
            setImageResource(R.drawable.chibi); adjustViewBounds = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams((resources.displayMetrics.widthPixels * 0.62f).toInt(), -2).apply { gravity = Gravity.CENTER_HORIZONTAL })

        scrollView = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(body)
        }
        addView(scrollView, LayoutParams(-1, 0, 1f))
    }

    private fun refreshNames() { namesState.text = PhonePrefs.nameStyleLabels(context)[PhonePrefs.nameStyle(context)] }

    private fun refreshFilter() {
        val on = CallFilter.isOn(context)
        filterState.text = if (on) "ON" else "OFF"
        filterState.setTextColor(if (on) Palette.ACCENT else Palette.TEXT_SECONDARY)
        val tm = CallerChecks.refuseTelemarketing(context)
        stateTelemarketing.text = if (tm) "ON" else "OFF"
        stateTelemarketing.setTextColor(if (tm) Palette.ACCENT else Palette.TEXT_SECONDARY)
    }

    private fun read(): List<String> = fields.map { it.text.toString() }

    private fun fill(l: List<String>, focusLast: Boolean = false) {
        rows.removeAllViews(); fields.clear()
        for (m in l) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            val field = EditText(context).apply {
                setText(m); typeface = monoLight; textSize = 17f; setTextColor(Palette.TEXT)
                setHintTextColor(Palette.TEXT_MUTED); hint = context.getString(R.string.po_ton_message)
                background = null; setPadding(0, dp(12f), dp(8f), dp(12f))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                setHorizontallyScrolling(false); maxLines = 4
                textCursorDrawable = cursor()
            }
            fields += field
            row.addView(field, LayoutParams(0, -2, 1f))
            row.addView(TextView(context).apply {
                text = "×"; typeface = mono; textSize = 20f; setTextColor(Palette.TEXT_SECONDARY)
                setPadding(dp(16f), dp(8f), 0, dp(8f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    val i = fields.indexOf(field); val rest = read().toMutableList().apply { removeAt(i) }
                    fill(rest)
                }
            })
            rows.addView(row)
        }
        addButton.visibility = if (l.size < PhonePrefs.MAX_MESSAGES) VISIBLE else GONE
        if (focusLast) fields.lastOrNull()?.let { v ->
            v.post { v.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(v, 0) }
        }
    }

    /** Current scroll position (kept if Android rebuilds the screen). */
    val position get() = scrollView.scrollY

    /** instant: reopening after a screen restart (no animation here anyway). */
    fun open(position: Int = 0, @Suppress("UNUSED_PARAMETER") instant: Boolean = false) {
        refreshFilter(); refreshNames(); fill(PhonePrefs.messages(context))
        scrollView.scrollTo(0, 0)   // always from the top (except when returning after a theme change)
        if (position > 0) scrollView.post { scrollView.scrollTo(0, position) }
        visibility = VISIBLE
    }

    /** Keeps what is written (also when the app is left with the panel open). Empty messages are ignored. */
    fun save() { if (isOpen) PhonePrefs.saveMessages(context, read()) }

    fun close() {
        save()
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        visibility = GONE
    }
}

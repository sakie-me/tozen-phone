package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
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

/**
 * Contact editor, inside SAKIΞ (contact management is part of the app).
 * Name, numbers (with their type: MOBILE, DOMICILE, TRAVAIL, AUTRE), links, addresses, birthday, and contact deletion.
 * Top row: "‹ ANNULER" on the left, "ENREGISTRER" on the right, like the contact card.
 */
@SuppressLint("ViewConstructor")
class ContactEditor(
    ctx: Context,
    private val mono: Typeface,
    private val monoLight: Typeface,
    private val onCancel: () -> Unit,
    private val onSave: (ContactEdit) -> Unit,
    private val onDelete: (ContactEdit) -> Unit,
    /** Shows the list of services (bottom menu) and hands back the choice. */
    private val pickService: ((String) -> Unit) -> Unit,
) : LinearLayout(ctx) {
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private val TYPES = listOf(Phone.TYPE_MOBILE to context.getString(R.string.ed_mobile), Phone.TYPE_HOME to context.getString(R.string.ed_domicile), Phone.TYPE_WORK to context.getString(R.string.ed_travail), Phone.TYPE_OTHER to context.getString(R.string.autre))
    private fun typeName(t: Int) = TYPES.firstOrNull { it.first == t }?.second ?: context.getString(R.string.autre)

    var edit: ContactEdit? = null; private set
    private var before: ContactEdit? = null
    /** Any unsaved changes? (the back gesture then asks for confirmation) */
    val isModified get() = edit?.let { e -> before?.let { !e.sameAs(it) } } ?: false
    val isOpen get() = visibility == VISIBLE

    private val title = TextView(ctx)
    private val nameField = EditText(ctx)
    private val numberRows = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val linkRows = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val addressRows = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val birthdayRow = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private val ADDRESS_TYPES = listOf(android.provider.ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME to context.getString(R.string.ed_domicile),
        android.provider.ContactsContract.CommonDataKinds.StructuredPostal.TYPE_WORK to context.getString(R.string.ed_travail),
        android.provider.ContactsContract.CommonDataKinds.StructuredPostal.TYPE_OTHER to context.getString(R.string.autre))
    private fun addressTypeName(t: Int) = ADDRESS_TYPES.firstOrNull { it.first == t }?.second ?: context.getString(R.string.autre)
    private val deleteButton = TextView(ctx)

    private fun cursor() = GradientDrawable().apply { setColor(Palette.ACCENT); setSize(dp(2f), dp(24f)) }
    private fun label(t: String) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Palette.TEXT_SECONDARY)
    }
    private fun action(t: String, run: () -> Unit) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Palette.ACCENT)
        setPadding(0, dp(14f), 0, dp(14f))
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); run() }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Palette.BACKGROUND)
        isClickable = true
        visibility = GONE
        setPadding(dp(28f), dp(72f), dp(28f), 0)
        setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight,
                ins.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.navigationBars()).bottom)
            ins
        }
        // Header
        val top = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(action(context.getString(R.string.ed_annuler)) { onCancel() })
        top.addView(View(ctx), LayoutParams(0, 1, 1f))
        top.addView(action(context.getString(R.string.ed_enregistrer)) { readFields(); edit?.let(onSave) })
        addView(top)

        val body = LinearLayout(ctx).apply { orientation = VERTICAL }
        title.apply { typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Palette.TEXT_SECONDARY); setPadding(0, dp(20f), 0, 0) }
        body.addView(title)
        body.addView(label(context.getString(R.string.ed_nom)).apply { setPadding(0, dp(28f), 0, 0) })
        nameField.apply {
            typeface = monoLight; textSize = 26f; setTextColor(Palette.TEXT); setHintTextColor(Palette.TEXT_MUTED); hint = context.getString(R.string.ed_nom_hint)
            background = null; setPadding(0, dp(8f), 0, dp(10f)); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            textCursorDrawable = cursor()
        }
        body.addView(nameField)
        body.addView(View(ctx).apply { setBackgroundColor(Palette.ACCENT_LINE) }, LayoutParams(dp(28f), dp(2f)))
        body.addView(label(context.getString(R.string.ed_numeros)).apply { setPadding(0, dp(36f), 0, dp(4f)) })
        body.addView(numberRows)
        body.addView(action(context.getString(R.string.ed_ajouter_numero)) {
            readFields(); edit?.numbers?.add(NumberEdit(null, "", Phone.TYPE_MOBILE)); fillNumbers(focusLast = true)
        })
        body.addView(label(context.getString(R.string.ed_reseaux)).apply { setPadding(0, dp(28f), 0, dp(4f)) })
        body.addView(linkRows)
        body.addView(action(context.getString(R.string.ed_ajouter_reseau)) {
            readFields()
            pickService { s ->
                edit?.links?.add(LinkEdit(null, if (s == "AUTRE") "" else s, "")); fillLinks(focusLast = true)
            }
        })
        // Addresses: type on the left (a tap cycles to the next), free text over several lines, × to remove.
        body.addView(label(context.getString(R.string.ed_postal)).apply { setPadding(0, dp(28f), 0, dp(4f)) })
        body.addView(addressRows)
        body.addView(action(context.getString(R.string.ed_ajouter_postal)) {
            readFields(); edit?.addresses?.add(AddressEdit(null, "", android.provider.ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME)); fillAddresses(focusLast = true)
        })
        // Birthday: a tap opens Android's calendar.
        body.addView(label(context.getString(R.string.fc_anniversaire)).apply { setPadding(0, dp(28f), 0, 0) })
        body.addView(birthdayRow)
        deleteButton.apply {
            text = context.getString(R.string.ed_supprimer); typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Palette.ACCENT)
            setPadding(0, dp(48f), 0, dp(32f))
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); edit?.let(onDelete) }
        }
        body.addView(deleteButton)
        addView(ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(body)
        }, LayoutParams(-1, 0, 1f))
    }

    /** Opens the editor on this contact (id null = new contact). */
    fun open(e: ContactEdit) {
        before = e.copy(); edit = e
        title.text = if (e.id == null) context.getString(R.string.ed_nouveau) else context.getString(R.string.ed_modifier)
        nameField.setText(e.name)
        if (e.numbers.isEmpty()) e.numbers += NumberEdit(null, "", Phone.TYPE_MOBILE)
        fillNumbers(focusLast = false)
        fillLinks(focusLast = false)
        fillAddresses(focusLast = false)
        fillBirthday()
        deleteButton.visibility = if (e.id == null) GONE else VISIBLE
        visibility = VISIBLE
        // New contact: the keyboard opens on the name (the number is often already there).
        if (e.id == null) nameField.post {
            nameField.requestFocus()
            context.getSystemService(InputMethodManager::class.java).showSoftInput(nameField, 0)
        }
    }

    fun close() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        visibility = GONE; edit = null; before = null
    }

    /** Copies the fields back into the edit. */
    private fun readFields() {
        val e = edit ?: return
        e.name = nameField.text.toString()
        for (i in 0 until numberRows.childCount) {
            val l = numberRows.getChildAt(i) as LinearLayout
            e.numbers.getOrNull(i)?.number = (l.getChildAt(1) as EditText).text.toString()
        }
    }

    private fun field(text: String, hintText: String, size: Float, type: Int, onChange: (String) -> Unit) = EditText(context).apply {
        setText(text); typeface = mono; textSize = size; letterSpacing = 0.04f
        setTextColor(Palette.TEXT); setHintTextColor(Palette.TEXT_MUTED); hint = hintText
        background = null; setPadding(0, dp(12f), 0, dp(12f)); isSingleLine = true
        inputType = type
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        textCursorDrawable = cursor()
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { onChange(s.toString()) }
        })
    }

    /** Links: service on the left (free name for AUTRE), the handle, × to remove. */
    private fun fillLinks(focusLast: Boolean) {
        val e = edit ?: return
        linkRows.removeAllViews()
        var last: View? = null
        for ((i, r) in e.links.withIndex()) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            val known = r.service in SocialLinks.SERVICES || (r.service.isNotEmpty() && r.dataId != null)
            val left: View = if (known) TextView(context).apply {
                text = r.service; typeface = mono; textSize = 11f; letterSpacing = 0.12f; setTextColor(Palette.ACCENT)
                setPadding(0, dp(16f), dp(12f), dp(16f)); isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            } else field(r.service, context.getString(R.string.ed_service), 12f, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) { r.service = it.uppercase() }.apply {
                setTextColor(Palette.ACCENT); letterSpacing = 0.12f
            }
            row.addView(left, LayoutParams(dp(110f), -2))
            val value = field(r.value, if (r.service == SocialLinks.EMAIL) context.getString(R.string.ed_adresse) else context.getString(R.string.ed_pseudo), 17f,
                if (r.service == SocialLinks.EMAIL) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_URI) { r.value = it }
            row.addView(value, LayoutParams(0, -2, 1f))
            row.addView(TextView(context).apply {
                text = "×"; typeface = mono; textSize = 22f; setTextColor(Palette.TEXT_SECONDARY)
                setPadding(dp(16f), dp(8f), 0, dp(8f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    e.links.removeAt(i); fillLinks(focusLast = false)
                }
            })
            linkRows.addView(row)
            last = if (known) value else left
        }
        if (focusLast) last?.let { v ->
            v.post { v.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(v, 0) }
        }
    }

    private fun fillAddresses(focusLast: Boolean) {
        val e = edit ?: return
        addressRows.removeAllViews()
        for ((i, a) in e.addresses.withIndex()) {
            val row = LinearLayout(context).apply { gravity = Gravity.TOP }
            row.addView(TextView(context).apply {
                text = addressTypeName(a.type); typeface = mono; textSize = 11f; letterSpacing = 0.12f; setTextColor(Palette.ACCENT)
                setPadding(0, dp(16f), dp(12f), dp(16f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    val k = ADDRESS_TYPES.indexOfFirst { it.first == a.type }
                    a.type = ADDRESS_TYPES[(k + 1) % ADDRESS_TYPES.size].first; text = addressTypeName(a.type)
                }
            }, LayoutParams(dp(96f), -2))
            row.addView(field(a.text, context.getString(R.string.ed_postal_hint), 17f,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_MULTI_LINE) { a.text = it }.apply {
                isSingleLine = false; maxLines = 4; imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            }, LayoutParams(0, -2, 1f))
            row.addView(TextView(context).apply {
                text = "×"; typeface = mono; textSize = 22f; setTextColor(Palette.TEXT_SECONDARY)
                setPadding(dp(16f), dp(8f), 0, dp(8f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    e.addresses.removeAt(i); fillAddresses(focusLast = false)
                }
            })
            addressRows.addView(row)
        }
        if (focusLast) (addressRows.getChildAt(addressRows.childCount - 1) as? LinearLayout)?.getChildAt(1)?.let { v ->
            v.post { v.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(v, 0) }
        }
    }

    /** Birthday: the date (tap = change it) and ×, or "+ AJOUTER L'ANNIVERSAIRE". */
    private fun fillBirthday() {
        val e = edit ?: return
        birthdayRow.removeAllViews()
        val date = e.birthday
        birthdayRow.addView(TextView(context).apply {
            if (date != null) { text = ContactBook.readableDate(context, date); typeface = mono; textSize = 17f; letterSpacing = 0.04f; setTextColor(Palette.TEXT); setPadding(0, dp(12f), 0, dp(12f)) }
            else { text = context.getString(R.string.ed_ajouter_anniv); typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Palette.ACCENT); setPadding(0, dp(14f), 0, dp(14f)) }
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); pickDate() }
        }, LayoutParams(0, -2, 1f))
        if (date != null) birthdayRow.addView(TextView(context).apply {
            text = "×"; typeface = mono; textSize = 22f; setTextColor(Palette.TEXT_SECONDARY)
            setPadding(dp(16f), dp(8f), 0, dp(8f))
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); e.birthday = null; fillBirthday() }
        })
    }

    /** Android's calendar, opened on the known date (else 1 January 2000). A date without a year keeps the suggested year 2000. */
    private fun pickDate() {
        val e = edit ?: return
        readFields()
        val m = Regex("""^(\d{4}|-)-(\d{1,2})-(\d{1,2})""").find(e.birthday.orEmpty())
        val year = m?.groupValues?.get(1)?.toIntOrNull() ?: 2000
        val month = (m?.groupValues?.get(2)?.toIntOrNull() ?: 1) - 1
        val day = m?.groupValues?.get(3)?.toIntOrNull() ?: 1
        val theme = if (Palette.theme.isLight) android.R.style.Theme_DeviceDefault_Light_Dialog else android.R.style.Theme_DeviceDefault_Dialog
        android.app.DatePickerDialog(context, theme, { _, y, mo, d ->
            e.birthday = String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", y, mo + 1, d); fillBirthday()
        }, year, month, day).show()
    }

    private fun fillNumbers(focusLast: Boolean) {
        val e = edit ?: return
        numberRows.removeAllViews()
        for ((i, n) in e.numbers.withIndex()) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            // Type: a tap cycles to the next (MOBILE → DOMICILE → TRAVAIL → AUTRE)
            row.addView(TextView(context).apply {
                text = typeName(n.type); typeface = mono; textSize = 11f; letterSpacing = 0.12f; setTextColor(Palette.ACCENT)
                setPadding(0, dp(16f), dp(12f), dp(16f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    val k = TYPES.indexOfFirst { it.first == n.type }
                    n.type = TYPES[(k + 1) % TYPES.size].first; text = typeName(n.type)
                }
            }, LayoutParams(dp(96f), -2))
            row.addView(EditText(context).apply {
                setText(n.number); typeface = mono; textSize = 19f; letterSpacing = 0.04f
                setTextColor(Palette.TEXT); setHintTextColor(Palette.TEXT_MUTED); hint = context.getString(R.string.ed_numero)
                background = null; setPadding(0, dp(12f), 0, dp(12f)); isSingleLine = true
                inputType = InputType.TYPE_CLASS_PHONE
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                textCursorDrawable = cursor()
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) { n.number = s.toString() }
                })
            }, LayoutParams(0, -2, 1f))
            // ×: removes this number
            row.addView(TextView(context).apply {
                text = "×"; typeface = mono; textSize = 22f; setTextColor(Palette.TEXT_SECONDARY)
                setPadding(dp(16f), dp(8f), 0, dp(8f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    readFields(); e.numbers.removeAt(i); fillNumbers(focusLast = false)
                }
            })
            numberRows.addView(row)
        }
        if (focusLast) (numberRows.getChildAt(numberRows.childCount - 1) as? LinearLayout)?.getChildAt(1)?.let { v ->
            v.post { v.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(v, 0) }
        }
    }
}

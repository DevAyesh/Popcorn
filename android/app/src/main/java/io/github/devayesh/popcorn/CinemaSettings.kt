package io.github.devayesh.popcorn

import android.content.Context
import android.content.res.ColorStateList
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import androidx.core.view.ViewCompat

/** Grouped native settings; the app, not the view, owns all preferences. */
internal class CinemaSettings(
    private val context: Context,
    private val ui: PopcornUi,
    private val appearance: String,
    private val chooseAppearance: (String) -> Unit,
    private val chooseFolder: () -> Unit,
    private val refreshLibrary: () -> Unit,
    private val tmdb: TmdbClient,
    private val savedKey: () -> String?,
    private val saveKey: (String?) -> Unit,
) {
    private val p = ui.palette
    private val dp = ui.dp
    private val folderStatus = ui.label("No folder selected", 15)
    private val libraryStatus = ui.label("", 14, p.smoke).apply { visibility = View.GONE }
    val view = CinemaWidthScroll(context, dp(650)).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        setBackgroundColor(p.velvet)
    }

    init {
        val content = ui.column().apply { setPadding(dp(16), dp(16), dp(16), dp(32)) }
        view.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        with(content) {
            addView(heading("Settings", 28))
            addView(group("Appearance") {
                addView(ui.label("Choose how Popcorn looks.", 15, p.smoke), gap(4))
                addView(appearanceOptions(), gap(4))
            }, gap(16))
            addView(group("Library") {
                addView(folderStatus, gap(4))
                addView(libraryStatus, gap(4))
                addView(ui.button("Choose folder", primary = true, action = chooseFolder), gap(8))
                addView(ui.button("Refresh library", action = refreshLibrary), gap(8))
                addView(ui.label("Your videos stay on this device.", 14, p.smoke), gap(8))
            }, gap(20))
            addView(group("Playback") {
                addView(ui.label(
                    "Use Playback options while watching to change speed, subtitles, audio tracks, and picture fit.",
                    15, p.smoke
                ), gap(4))
            }, gap(20))
            addView(metadataGroup(), gap(20))
            addView(group("About") {
                @Suppress("DEPRECATION")
                val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
                addView(ui.label("Popcorn Cinema" + version.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty(),
                    15), gap(4))
                addView(ui.label("Open source · GPL-3.0", 14, p.smoke), gap(4))
                addView(ui.button("Source code") {
                    openCinemaLink(context, "https://github.com/DevAyesh/Popcorn")
                }, gap(8))
            }, gap(20))
        }
        ViewCompat.setAccessibilityLiveRegion(libraryStatus, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
    }

    fun updateFolder(message: String, folderName: String? = null) {
        folderStatus.text = folderName?.takeIf(String::isNotBlank) ?: "Media folder"
        libraryStatus.text = message
        libraryStatus.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
    }

    private fun heading(name: String, size: Int = 20) =
        ui.label(name, size, heading = true).apply { ViewCompat.setAccessibilityHeading(this, true) }

    private fun group(name: String, body: LinearLayout.() -> Unit) = ui.column().apply {
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = ui.surface(p.curtain, 12)
        addView(heading(name))
        body()
    }

    private fun gap(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun appearanceOptions() = RadioGroup(context).apply {
        orientation = RadioGroup.VERTICAL
        val values = mapOf(
            "system" to "Follow system",
            "light" to "Light",
            "dark" to "Dark",
        )
        val selected = appearance.takeIf(values::containsKey) ?: "system"
        val ids = values.entries.associate { (mode, title) ->
            val button = RadioButton(context).apply {
                id = View.generateViewId()
                text = title
                textSize = 16f
                minHeight = dp(48)
                setTextColor(p.kernel)
                buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(p.butter, p.smoke)
                )
                setPaddingRelative(dp(4), 0, dp(4), 0)
                compoundDrawablePadding = dp(8)
                background = ui.ripple(8)
            }
            addView(button, RadioGroup.LayoutParams(-1, -2))
            button.id to mode
        }
        ids.entries.firstOrNull { it.value == selected }?.let { check(it.key) }
        setOnCheckedChangeListener { _, checkedId ->
            ids[checkedId]?.takeUnless { it == selected }?.let(chooseAppearance)
        }
    }

    private fun metadataGroup() = group("Metadata") {
        addView(ui.label("The Movie Database", 16, heading = true), gap(4))
        addView(ui.label(
            "Optional artwork, ratings, and details. Popcorn looks up titles and episode numbers; it never uploads videos.",
            15, p.smoke
        ), gap(4))
        val status = ui.label(if (savedKey() != null) "A key is saved." else "No key is saved.", 14, p.smoke)
        val input = EditText(context).apply {
            hint = "TMDB key or read access token"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(p.kernel)
            setHintTextColor(p.smoke)
            textSize = 15f
            setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
            minHeight = dp(48)
            background = ui.surface(p.velvet, 8, p.seat)
            isSaveEnabled = false
            if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        addView(input, gap(12))
        addView(status, gap(4))
        ViewCompat.setAccessibilityLiveRegion(status, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        val test = ui.button("Test key") {}
        val save = ui.button("Save key", primary = true) {}
        val remove = ui.button("Remove") {}

        fun note(text: String, error: Boolean = false) {
            status.text = text
            status.setTextColor(if (error) p.danger else p.smoke)
        }
        fun busy(value: Boolean) {
            for (control in listOf(input, test, save, remove)) control.isEnabled = !value
        }
        fun verify(persist: Boolean) {
            val raw = input.text.toString()
            val previous = savedKey()
            val key = if (raw.isBlank() && !persist) previous else TmdbQuery.key(raw)
            if (key == null) {
                note("Paste a valid TMDB API key or read access token.", true)
                return
            }
            busy(true)
            note("Testing key…")
            tmdb.test(key) { response ->
                if (!view.isAttachedToWindow) return@test
                busy(false)
                if (response.value == true && persist && savedKey() == previous) {
                    saveKey(key)
                    input.text.clear()
                    note("Key verified and saved on this device.")
                } else note(response.note ?: "Couldn't check the key right now.", response.value != true)
            }
        }
        test.setOnClickListener { verify(persist = false) }
        save.setOnClickListener { verify(persist = true) }
        remove.setOnClickListener {
            saveKey(null)
            input.text.clear()
            note("Key removed.")
        }
        addView(save, gap(8))
        addView(test, gap(8))
        addView(remove, gap(8))
        addView(ui.label("This product uses the TMDB API but is not endorsed or certified by TMDB.", 13, p.smoke), gap(12))
    }
}

package com.dvil.retui.keyboard

import com.dvil.retui.contract.RetuiVisualContract
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.widget.doAfterTextChanged
import org.json.JSONObject
import java.io.File
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class KeyboardSettingsActivity : ComponentActivity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var frameRenderer: LauncherFrameRenderer
    private lateinit var list: LinearLayout
    private lateinit var sectionHost: LinearLayout
    private lateinit var footerHost: LinearLayout
    private lateinit var settingsFrame: FrameLayout
    private lateinit var previewDock: LinearLayout
    private lateinit var previewInput: EditText
    private lateinit var backgroundPicker: ActivityResultLauncher<Intent>
    private lateinit var fontPicker: ActivityResultLauncher<Intent>
    private lateinit var languagePackPicker: ActivityResultLauncher<Intent>
    private lateinit var voicePackPicker: ActivityResultLauncher<Intent>
    private lateinit var profileBackupPicker: ActivityResultLauncher<Intent>
    private lateinit var profileRestorePicker: ActivityResultLauncher<Intent>
    private var theme = SettingsTheme()
    private var themeDraft = SettingsTheme()
    private var topInsetPx = 0
    private var bottomInsetPx = 0
    private var imeInsetPx = 0
    private var dictionaryEditorOpen = false
    private var correctionsEditorOpen = false
    private val previewHandler = Handler(Looper.getMainLooper())
    private var previewFocusRunnable: Runnable? = null
    private var previewThemeRunnable: Runnable? = null
    private var cachedSettingsFontUri: String? = null
    private var cachedSettingsTypeface: Typeface? = null
    private val expandedSections = mutableSetOf<String>()
    private var surface = Onboarding.Surface.SETTINGS
    private var setupPage = 0
    private val framePrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == LauncherFrameRenderer.KEY_REVISION || key == KeyboardPrefs.KEY_ACCEPT_LAUNCHER_FRAMES) {
            if (key == KeyboardPrefs.KEY_ACCEPT_LAUNCHER_FRAMES) frameRenderer.reload()
            window.decorView.invalidate()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerActivityResultLaunchers()
        prefs = getSharedPreferences(KeyboardPrefs.PREFS_NAME, MODE_PRIVATE)
        frameRenderer = LauncherFrameRenderer.shared(this, prefs)
        KeyboardPrefs.migrateLayout(prefs)
        surface = Onboarding.surfaceFor(prefs, keyboardEnabled(), Onboarding.versionCode(this))
        setupPage = savedInstanceState?.getInt(STATE_SETUP_PAGE) ?: 0
        theme = loadSettingsTheme(intent)
        themeDraft = theme
        configureWindow()
        setContentView(settingsView())
        showPreviewKeyboard()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SETUP_PAGE, setupPage)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Returning from Android's keyboard list or chooser: refresh the step status.
        if (hasFocus && surface == Onboarding.Surface.SETUP) {
            if (setupPage == 0 && keyboardSelected()) setupPage = 1
            // The launcher's look may have arrived while Keys was being switched on.
            theme = loadSettingsTheme(intent)
            themeDraft = theme
            rebuildRows()
            updateSurfaceMargins()
            if (wantsPreview()) showPreviewKeyboard(delayMs = 80L)
        }
    }

    private fun keyboardEnabled(): Boolean {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    private fun keyboardSelected(): Boolean =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true

    /** The preview field and keyboard only help once Keys can actually be the keyboard shown. */
    private fun wantsPreview(): Boolean = when (surface) {
        Onboarding.Surface.SETTINGS -> true
        Onboarding.Surface.SETUP -> setupPage > 0
        Onboarding.Surface.CHANGELOG -> false
    }

    private fun showSurface(next: Onboarding.Surface, page: Int = 0) {
        surface = next
        setupPage = page
        rebuildRows()
        updateSurfaceMargins()
        if (wantsPreview()) showPreviewKeyboard(delayMs = 80L)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        cancelPreviewCallbacks()
        setIntent(intent)
        theme = loadSettingsTheme(intent)
        themeDraft = theme
        configureWindow()
        setContentView(settingsView())
        showPreviewKeyboard()
    }

    private fun configureWindow() {
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.decorView.setBackgroundColor(Color.TRANSPARENT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        applyLegacySystemBarColors(Color.TRANSPARENT)
        window.setSoftInputMode(visibleResizeSoftInputMode())
    }

    @Suppress("DEPRECATION")
    private fun applyLegacySystemBarColors(navigationColor: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM
        ) {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = navigationColor
        }
    }

    @Suppress("DEPRECATION")
    private fun visibleResizeSoftInputMode(): Int {
        return WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    }

    override fun onResume() {
        super.onResume()
        showPreviewKeyboard()
    }

    override fun onStart() {
        super.onStart()
        prefs.registerOnSharedPreferenceChangeListener(framePrefsListener)
    }

    override fun onStop() {
        prefs.unregisterOnSharedPreferenceChangeListener(framePrefsListener)
        super.onStop()
    }

    override fun onPause() {
        cancelPreviewCallbacks()
        super.onPause()
    }

    override fun onDestroy() {
        cancelPreviewCallbacks()
        super.onDestroy()
    }

    private fun registerActivityResultLaunchers() {
        backgroundPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) handleBackgroundResult(result.data)
        }
        fontPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) handleFontResult(result.data)
        }
        languagePackPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data
            if (result.resultCode == RESULT_OK && uri != null) importLanguagePack(uri)
        }
        voicePackPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data
            if (result.resultCode == RESULT_OK && uri != null) importVoicePack(uri)
        }
        profileBackupPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data
            if (result.resultCode == RESULT_OK && uri != null) backupProfile(uri)
        }
        profileRestorePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data
            if (result.resultCode == RESULT_OK && uri != null) restoreProfile(uri)
        }
    }

    private fun handleBackgroundResult(data: Intent?) {
        val uri = data?.data ?: return
        if (data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
            }
        }
        prefs.edit().putString(KeyboardPrefs.KEY_BACKGROUND_IMAGE_URI, uri.toString()).apply()
        rebuildRows()
        refreshKeyboard()
    }

    private fun handleFontResult(data: Intent?) {
        val uri = data?.data ?: return
        if (data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
            }
        }
        prefs.edit().putString(KeyboardPrefs.KEY_FONT_URI, uri.toString()).apply()
        clearSettingsTypefaceCache()
        rebuildRows()
        refreshKeyboard()
    }

    private fun settingsView(): View {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.TRANSPARENT)
        root.clipToPadding = false
        root.clipChildren = false
        root.setOnApplyWindowInsetsListener { _, insets ->
            applySystemInsets(insets)
            insets
        }

        settingsFrame = FrameLayout(this)
        settingsFrame.clipChildren = false
        settingsFrame.clipToPadding = false
        root.addView(settingsFrame, FrameLayout.LayoutParams(-1, -1))

        val dock = previewDockView()
        root.addView(dock, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        dock.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateSurfaceMargins() }

        if (theme.crtFilter) {
            val overlay = View(this)
            overlay.background = TerminalCrtOverlayDrawable(resources.displayMetrics.density, theme.inputText)
            overlay.isClickable = false
            overlay.isFocusable = false
            overlay.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            overlay.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        }

        rebuildRows()
        root.post {
            updateSurfaceMargins()
            root.requestApplyInsets()
        }
        return root
    }

    private fun rebuildRows() {
        if (!::settingsFrame.isInitialized) return
        settingsFrame.removeAllViews()

        val window = FrameLayout(this)
        window.clipToPadding = false
        window.clipChildren = false
        settingsFrame.addView(window, FrameLayout.LayoutParams(-1, -1))

        val windowBorder = FrameLayout(this)
        windowBorder.clipToPadding = false
        windowBorder.clipChildren = false
        windowBorder.setPadding(dp(14), dp(30), dp(14), dp(14))
        windowBorder.background = panelDrawable(
            fill = theme.panelBg,
            stroke = theme.border,
            strokeDp = 1.5f,
            radiusDp = theme.outputCornerRadiusDp,
            notch = true,
            role = RetuiVisualContract.FRAME_ROLE_SETTINGS
        )
        val borderParams = FrameLayout.LayoutParams(-1, -1)
        borderParams.topMargin = dp(18)
        borderParams.bottomMargin = dp(2)
        window.addView(windowBorder, borderParams)

        val windowContent = LinearLayout(this)
        windowContent.orientation = LinearLayout.VERTICAL
        windowContent.clipToPadding = false
        windowBorder.addView(windowContent, FrameLayout.LayoutParams(-1, -1))

        if (::previewDock.isInitialized) {
            previewDock.visibility = if (wantsPreview()) View.VISIBLE else View.GONE
            if (!wantsPreview()) {
                cancelPreviewCallbacks()
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(previewDock.windowToken, 0)
            }
        }
        val titleText = if (surface == Onboarding.Surface.SETUP) "RE:TUI KEYS SETUP" else getString(R.string.settings_title).uppercase(Locale.US)
        val title = terminalTab(titleText, minWidthDp = 160)
        val titleParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
        titleParams.leftMargin = dp(44)
        titleParams.topMargin = dp(8)
        window.addView(title, titleParams)
        title.bringToFront()

        val close = terminalIconButton("X", minWidthDp = 48)
        val closeParams = FrameLayout.LayoutParams(dp(48), dp(36), Gravity.TOP or Gravity.END)
        closeParams.topMargin = dp(8)
        window.addView(close, closeParams)
        close.bringToFront()
        close.setOnClickListener {
            when (surface) {
                Onboarding.Surface.SETTINGS -> finish()
                Onboarding.Surface.SETUP -> finishSetup()
                Onboarding.Surface.CHANGELOG -> showSurface(Onboarding.Surface.SETTINGS)
            }
        }
        close.contentDescription = if (surface == Onboarding.Surface.SETUP) "Skip setup" else "Close"
        bindPanelCutouts(windowBorder, title, close)

        val outputFrame = FrameLayout(this)
        outputFrame.clipToPadding = false
        outputFrame.clipChildren = true
        outputFrame.setPadding(dp(8), dp(8), dp(8), dp(8))
        outputFrame.background = panelDrawable(
            fill = theme.outputBg,
            stroke = withAlpha(theme.outputBorder, 210),
            strokeDp = 1.2f,
            radiusDp = theme.outputCornerRadiusDp,
            notch = true,
            role = RetuiVisualContract.FRAME_ROLE_SETTINGS
        )
        windowContent.addView(outputFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        footerHost = windowContent

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.TRANSPARENT)
        scroll.isFillViewport = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.isVerticalScrollBarEnabled = false
        val scrollParams = FrameLayout.LayoutParams(-1, -1)
        scrollParams.topMargin = dp(48)
        outputFrame.addView(scroll, scrollParams)

        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.clipToPadding = false
        list.setPadding(0, dp(4), 0, dp(14))
        sectionHost = list
        scroll.addView(list, FrameLayout.LayoutParams(-1, -2))

        val surfaceLabel = when (surface) {
            Onboarding.Surface.SETTINGS -> "SETTINGS"
            Onboarding.Surface.SETUP -> "STEP ${setupPage + 1}/$SETUP_PAGES"
            Onboarding.Surface.CHANGELOG -> "WHAT'S NEW"
        }
        val settingsLabel = terminalTab(surfaceLabel, minWidthDp = 104, small = true)
        val settingsLabelParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
        settingsLabelParams.leftMargin = dp(12)
        settingsLabelParams.topMargin = 0
        outputFrame.addView(settingsLabel, settingsLabelParams)
        settingsLabel.bringToFront()
        bindPanelCutouts(outputFrame, settingsLabel)

        when (surface) {
            Onboarding.Surface.SETUP -> return addSetupRows(list)
            Onboarding.Surface.CHANGELOG -> return addChangelogRows(list)
            Onboarding.Surface.SETTINGS -> Unit
        }

        addSectionLabel(list, "KEYS & ROWS")
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_show_number_row),
            summary = getString(R.string.setting_show_number_row_summary),
            key = KeyboardPrefs.KEY_SHOW_NUMBER_ROW,
            defaultValue = KeyboardPrefs.DEFAULT_SHOW_NUMBER_ROW
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_show_arrow_row),
            summary = getString(R.string.setting_show_arrow_row_summary),
            key = KeyboardPrefs.KEY_SHOW_ARROW_ROW,
            defaultValue = KeyboardPrefs.DEFAULT_SHOW_ARROW_ROW
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_split_keyboard),
            summary = getString(R.string.setting_split_keyboard_summary),
            key = KeyboardPrefs.KEY_SPLIT_KEYBOARD,
            defaultValue = KeyboardPrefs.DEFAULT_SPLIT_KEYBOARD
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_portrait_special_keys),
            summary = getString(R.string.setting_portrait_special_keys_summary),
            key = KeyboardPrefs.KEY_SHOW_PORTRAIT_SPECIAL_KEYS,
            defaultValue = KeyboardPrefs.DEFAULT_SHOW_PORTRAIT_SPECIAL_KEYS
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_quick_period),
            summary = getString(R.string.setting_quick_period_summary),
            key = KeyboardPrefs.KEY_QUICK_PERIOD,
            defaultValue = KeyboardPrefs.DEFAULT_QUICK_PERIOD
        )

        addSectionLabel(list, "SIZE & SPACING")
        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_portrait_keyboard_height),
            summary = getString(R.string.setting_portrait_keyboard_height_summary),
            key = KeyboardPrefs.KEY_PORTRAIT_HEIGHT_PERCENT,
            min = 80,
            max = 180,
            defaultValue = KeyboardPrefs.DEFAULT_PORTRAIT_HEIGHT_PERCENT,
            suffix = "%"
        )
        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_landscape_keyboard_height),
            summary = getString(R.string.setting_landscape_keyboard_height_summary),
            key = KeyboardPrefs.KEY_LANDSCAPE_HEIGHT_PERCENT,
            min = 80,
            max = 180,
            defaultValue = KeyboardPrefs.DEFAULT_LANDSCAPE_HEIGHT_PERCENT,
            suffix = "%"
        )
        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_character_size),
            summary = getString(R.string.setting_character_size_summary),
            key = KeyboardPrefs.KEY_CHARACTER_SIZE_SP,
            min = 10,
            max = 24,
            defaultValue = KeyboardPrefs.DEFAULT_CHARACTER_SIZE_SP,
            suffix = "sp"
        )
        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_bottom_margin),
            summary = getString(R.string.setting_bottom_margin_summary),
            key = KeyboardPrefs.KEY_BOTTOM_MARGIN_DP,
            min = -64,
            max = 64,
            defaultValue = KeyboardPrefs.DEFAULT_BOTTOM_MARGIN_DP,
            suffix = "dp"
        )
        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_horizontal_margins),
            summary = getString(R.string.setting_horizontal_margins_summary),
            key = KeyboardPrefs.KEY_HORIZONTAL_MARGIN_DP,
            min = 0,
            max = 48,
            defaultValue = KeyboardPrefs.DEFAULT_HORIZONTAL_MARGIN_DP,
            suffix = "dp"
        )
        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_key_gap),
            summary = getString(R.string.setting_key_gap_summary),
            key = KeyboardPrefs.KEY_KEY_GAP_DP,
            min = 0,
            max = 8,
            defaultValue = KeyboardPrefs.DEFAULT_KEY_GAP_DP,
            suffix = "dp"
        )
        addSectionLabel(list, "TAP FEEDBACK")
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_vibrate_on_keypress),
            summary = getString(R.string.setting_vibrate_on_keypress_summary),
            key = KeyboardPrefs.KEY_VIBRATE_ON_KEYPRESS,
            defaultValue = KeyboardPrefs.DEFAULT_VIBRATE_ON_KEYPRESS
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_sound_on_keypress),
            summary = getString(R.string.setting_sound_on_keypress_summary),
            key = KeyboardPrefs.KEY_SOUND_ON_KEYPRESS,
            defaultValue = KeyboardPrefs.DEFAULT_SOUND_ON_KEYPRESS
        )

        addSectionLabel(list, "SUGGESTIONS & CORRECTION")
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_local_suggestions),
            summary = getString(R.string.setting_local_suggestions_summary),
            key = KeyboardPrefs.KEY_LOCAL_SUGGESTIONS,
            defaultValue = KeyboardPrefs.DEFAULT_LOCAL_SUGGESTIONS
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_auto_correct),
            summary = getString(R.string.setting_auto_correct_summary),
            key = KeyboardPrefs.KEY_AUTO_CORRECT,
            defaultValue = KeyboardPrefs.DEFAULT_AUTO_CORRECT
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_delete_whole_word),
            summary = getString(R.string.setting_delete_whole_word_summary),
            key = KeyboardPrefs.KEY_DELETE_WHOLE_WORD,
            defaultValue = KeyboardPrefs.DEFAULT_DELETE_WHOLE_WORD
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_double_space_period),
            summary = getString(R.string.setting_double_space_period_summary),
            key = KeyboardPrefs.KEY_DOUBLE_SPACE_PERIOD,
            defaultValue = KeyboardPrefs.DEFAULT_DOUBLE_SPACE_PERIOD
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_learn_local_words),
            summary = getString(R.string.setting_learn_local_words_summary),
            key = KeyboardPrefs.KEY_LEARN_LOCAL_WORDS,
            defaultValue = KeyboardPrefs.DEFAULT_LEARN_LOCAL_WORDS
        )

        addSectionLabel(list, "LANGUAGE PACKS")
        addLanguagePackControls(list)

        addSectionLabel(list, "VOICE INPUT")
        addVoiceEngineControls(list)
        addVoiceFilterControls(list)

        addSectionLabel(list, "CLIPBOARD")
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_clipboard_auto_save),
            summary = getString(R.string.setting_clipboard_auto_save_summary),
            key = KeyboardPrefs.KEY_CLIPBOARD_AUTO_SAVE,
            defaultValue = KeyboardPrefs.DEFAULT_CLIPBOARD_AUTO_SAVE
        )
        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_clipboard_retention_days),
            summary = getString(R.string.setting_clipboard_retention_days_summary),
            key = KeyboardPrefs.KEY_CLIPBOARD_RETENTION_DAYS,
            min = 1,
            max = 365,
            defaultValue = KeyboardPrefs.DEFAULT_CLIPBOARD_RETENTION_DAYS,
            suffix = getString(R.string.setting_clipboard_retention_suffix)
        )

        addSectionLabel(list, "GLIDE TYPING")
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_glide_typing),
            summary = getString(R.string.setting_glide_typing_summary),
            key = KeyboardPrefs.KEY_GLIDE_TYPING,
            defaultValue = KeyboardPrefs.DEFAULT_GLIDE_TYPING
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_glide_diagnostics),
            summary = getString(R.string.setting_glide_diagnostics_summary),
            key = KeyboardPrefs.KEY_GLIDE_DIAGNOSTICS,
            defaultValue = KeyboardPrefs.DEFAULT_GLIDE_DIAGNOSTICS
        )
        addCommandButton(list, getString(R.string.setting_glide_training)) {
            showGlideTrainingSurface()
        }

        addSectionLabel(list, "DICTIONARY")
        addDictionaryControls(list)

        addSectionLabel(list, "APPEARANCE")
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_accept_launcher_frames),
            summary = getString(R.string.setting_accept_launcher_frames_summary),
            key = KeyboardPrefs.KEY_ACCEPT_LAUNCHER_FRAMES,
            defaultValue = KeyboardPrefs.DEFAULT_ACCEPT_LAUNCHER_FRAMES
        )
        addTerminalToggle(
            parent = list,
            label = getString(R.string.setting_cyberdeck_mode),
            summary = getString(R.string.setting_cyberdeck_mode_summary),
            key = THEME_OVERRIDE_PREFIX + "cyberdeckMode",
            defaultValue = SettingsTheme.DEFAULT.cyberdeckMode,
            initialValue = theme.cyberdeckMode,
            onChanged = ::saveCyberdeckMode
        )
        val fontLabel = terminalLabel("FONT: ${fontLabel()}", TEXT_MEDIUM_SP, bold = true)
        fontLabel.setTextColor(settingsAccentColor)
        val fontParams = LinearLayout.LayoutParams(-1, -2)
        fontParams.setMargins(0, dp(8), 0, dp(5))
        list.addView(fontLabel, fontParams)

        addCommandButton(list, getString(R.string.setting_pick_font)) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            intent.type = "*/*"
            intent.putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-opentype")
            )
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            fontPicker.launch(intent)
        }

        addCommandButton(list, getString(R.string.setting_clear_font)) {
            prefs.edit().remove(KeyboardPrefs.KEY_FONT_URI).apply()
            clearSettingsTypefaceCache()
            rebuildRows()
            refreshKeyboard()
        }

        addThemeColorControls(list)

        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_corner_radius),
            summary = getString(R.string.setting_corner_radius_summary),
            key = KeyboardPrefs.KEY_CORNER_RADIUS_DP,
            min = 0,
            max = 18,
            defaultValue = KeyboardPrefs.DEFAULT_CORNER_RADIUS_DP,
            suffix = "dp"
        )
        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_stroke_width),
            summary = getString(R.string.setting_stroke_width_summary),
            key = KeyboardPrefs.KEY_STROKE_WIDTH_DP,
            min = 0,
            max = 5,
            defaultValue = KeyboardPrefs.DEFAULT_STROKE_WIDTH_DP,
            suffix = "dp"
        )
        addTerminalControl(
            parent = list,
            label = getString(R.string.setting_background_opacity),
            summary = getString(R.string.setting_background_opacity_summary),
            key = KeyboardPrefs.KEY_BACKGROUND_IMAGE_OPACITY,
            min = 0,
            max = 100,
            defaultValue = KeyboardPrefs.DEFAULT_BACKGROUND_IMAGE_OPACITY,
            suffix = "%"
        )

        val imageLabel = terminalLabel("BACKGROUND: ${backgroundLabel()}", TEXT_MEDIUM_SP, bold = true)
        imageLabel.setTextColor(settingsAccentColor)
        val imageParams = LinearLayout.LayoutParams(-1, -2)
        imageParams.setMargins(0, dp(8), 0, dp(5))
        list.addView(imageLabel, imageParams)

        addCommandButton(list, getString(R.string.setting_pick_background)) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            intent.type = "image/*"
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            backgroundPicker.launch(intent)
        }

        addCommandButton(list, getString(R.string.setting_clear_background)) {
            prefs.edit().remove(KeyboardPrefs.KEY_BACKGROUND_IMAGE_URI).apply()
            rebuildRows()
            refreshKeyboard()
        }

        addSectionLabel(list, "SYSTEM & DATA")
        addProfileControls(list)

        addCommandButton(list, "What's new") { showSurface(Onboarding.Surface.CHANGELOG) }
        addCommandButton(list, "Run setup again") { showSurface(Onboarding.Surface.SETUP) }

        addCommandButton(list, getString(R.string.setting_input_methods)) {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }

        addCommandButton(list, getString(R.string.setting_privacy_policy)) {
            showAssetText(PRIVACY_ASSET, getString(R.string.setting_privacy_policy))
        }

        addCommandButton(list, getString(R.string.setting_open_source_licenses)) {
            showLicenses()
        }

        addCommandButton(list, getString(R.string.setting_reset_layout)) {
            val editor = prefs.edit()
            KeyboardPrefs.resetLayout(editor)
            editor.apply()
            rebuildRows()
            refreshKeyboard()
        }
    }

    private fun addSectionLabel(parent: LinearLayout, label: String) {
        val sectionKey = label.uppercase(Locale.US)
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.visibility = if (sectionKey in expandedSections) View.VISIBLE else View.GONE

        val section = terminalLabel(
            "${if (body.visibility == View.VISIBLE) "▼" else "▶"} $sectionKey",
            TEXT_MEDIUM_SP,
            bold = true
        )
        section.setTextColor(settingsAccentColor)
        section.setPadding(dp(8), dp(10), dp(8), dp(5))
        section.isClickable = true
        section.isFocusable = true
        section.contentDescription = "Expand $label settings"
        fun renderSection(expanded: Boolean) {
            section.background = panelDrawable(
                fill = theme.rowBg,
                stroke = withAlpha(theme.border, if (expanded) 255 else 170),
                strokeDp = if (expanded) 1.5f else 1f,
                radiusDp = theme.moduleCornerRadiusDp,
                notch = false,
                role = if (expanded) {
                    RetuiVisualContract.FRAME_ROLE_LIST_ITEM_SELECTED
                } else {
                    RetuiVisualContract.FRAME_ROLE_LIST_ITEM
                }
            )
        }
        renderSection(body.visibility == View.VISIBLE)
        section.setOnClickListener {
            val expanded = body.visibility != View.VISIBLE
            body.visibility = if (expanded) View.VISIBLE else View.GONE
            if (expanded) expandedSections.add(sectionKey) else expandedSections.remove(sectionKey)
            section.text = "${if (expanded) "▼" else "▶"} $sectionKey"
            section.contentDescription = "${if (expanded) "Collapse" else "Expand"} $label settings"
            renderSection(expanded)
        }
        val params = LinearLayout.LayoutParams(-1, dp(34))
        params.setMargins(0, dp(4), 0, dp(2))
        sectionHost.addView(section, params)
        sectionHost.addView(body, LinearLayout.LayoutParams(-1, -2))
        list = body
    }

    private fun addTerminalToggle(
        parent: LinearLayout,
        label: String,
        summary: String,
        key: String,
        defaultValue: Boolean,
        initialValue: Boolean? = null,
        onChanged: ((Boolean) -> Unit)? = null
    ) {
        var enabled = initialValue ?: prefs.getBoolean(key, defaultValue)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(8), dp(7), dp(8), dp(7))
        row.isClickable = true
        row.isFocusable = true
        row.background = panelDrawable(
            fill = theme.rowBg,
            stroke = withAlpha(theme.border, 170),
            strokeDp = 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_LIST_ITEM
        )
        val rowParams = LinearLayout.LayoutParams(-1, -2)
        rowParams.setMargins(0, 0, 0, dp(7))
        parent.addView(row, rowParams)

        val copy = LinearLayout(this)
        copy.orientation = LinearLayout.VERTICAL
        copy.gravity = Gravity.CENTER_VERTICAL
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))

        val title = terminalLabel(
            label.uppercase(Locale.US),
            TEXT_MEDIUM_SP,
            bold = true
        )
        copy.addView(title, LinearLayout.LayoutParams(-1, dp(22)))

        val description = terminalLabel(summary, TEXT_SMALL_SP, bold = false)
        description.setTextColor(settingsDimColor)
        description.maxLines = 2
        copy.addView(description, LinearLayout.LayoutParams(-1, -2))

        val toggle = terminalToggleChip(enabled)
        val toggleParams = LinearLayout.LayoutParams(dp(66), dp(36))
        toggleParams.leftMargin = dp(10)
        row.addView(toggle, toggleParams)

        fun render(next: Boolean) {
            enabled = next
            toggle.text = if (enabled) "ON" else "OFF"
            toggle.setTextColor(if (enabled) withAlpha(theme.bg, 255) else settingsDimColor)
            toggle.background = panelDrawable(
                fill = if (enabled) settingsAccentColor else theme.inputBg,
                stroke = if (enabled) settingsAccentColor else withAlpha(theme.inputBorder, 160),
                strokeDp = 1f,
                radiusDp = theme.headerCornerRadiusDp.coerceAtLeast(theme.moduleCornerRadiusDp),
                notch = false,
                frameFill = Color.TRANSPARENT,
                role = if (enabled) {
                    RetuiVisualContract.FRAME_ROLE_TOGGLE_ON
                } else {
                    RetuiVisualContract.FRAME_ROLE_TOGGLE_OFF
                }
            )
        }

        row.setOnClickListener {
            val next = !enabled
            if (key == KeyboardPrefs.KEY_GLIDE_TYPING && next) {
                showGlideTypingWarning {
                    if (onChanged == null) prefs.edit().putBoolean(key, true).apply() else onChanged(true)
                    render(true)
                    if (onChanged == null) refreshKeyboard()
                }
            } else {
                if (onChanged == null) prefs.edit().putBoolean(key, next).apply() else onChanged(next)
                render(next)
                if (onChanged == null) refreshKeyboard()
            }
        }
        render(enabled)
    }

    private fun addTerminalControl(
        parent: LinearLayout,
        label: String,
        summary: String = "",
        key: String,
        min: Int,
        max: Int,
        defaultValue: Int,
        suffix: String,
        step: Int = 1
    ) {
        var value = prefs.getInt(key, defaultValue).coerceIn(min, max)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.setPadding(dp(8), dp(7), dp(8), dp(7))
        row.background = panelDrawable(
            fill = theme.rowBg,
            stroke = withAlpha(theme.border, 170),
            strokeDp = 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_LIST_ITEM
        )
        val rowParams = LinearLayout.LayoutParams(-1, -2)
        rowParams.setMargins(0, 0, 0, dp(7))
        parent.addView(row, rowParams)

        val headerRow = LinearLayout(this)
        headerRow.orientation = LinearLayout.HORIZONTAL
        headerRow.gravity = Gravity.CENTER_VERTICAL

        val header = terminalLabel(
            label.uppercase(Locale.US),
            TEXT_MEDIUM_SP,
            bold = true
        )
        headerRow.addView(header, LinearLayout.LayoutParams(0, dp(34), 1f))

        val valueInput = terminalValueInput(value)
        headerRow.addView(valueInput, LinearLayout.LayoutParams(dp(58), dp(34)))

        val suffixView = terminalLabel(suffix, TEXT_SMALL_SP, bold = true)
        suffixView.gravity = Gravity.CENTER_VERTICAL
        suffixView.setTextColor(settingsDimColor)
        suffixView.setPadding(dp(6), 0, 0, 0)
        headerRow.addView(suffixView, LinearLayout.LayoutParams(dp(34), dp(34)))
        row.addView(headerRow, LinearLayout.LayoutParams(-1, dp(34)))

        if (summary.isNotBlank()) {
            val description = terminalLabel(summary, TEXT_SMALL_SP, bold = false)
            description.setTextColor(settingsDimColor)
            description.setPadding(0, 0, 0, dp(5))
            row.addView(description, LinearLayout.LayoutParams(-1, -2))
        }

        val controlRow = LinearLayout(this)
        controlRow.orientation = LinearLayout.HORIZONTAL
        controlRow.gravity = Gravity.CENTER_VERTICAL

        val minus = terminalMicroButton("-")
        val plus = terminalMicroButton("+")
        val bar = terminalBar(value, min, max)

        fun updateViews(next: Int, syncField: Boolean) {
            value = next.coerceIn(min, max)
            bar.text = glyphBar(value, min, max)
            if (syncField && valueInput.text.toString() != value.toString()) {
                valueInput.setText(value.toString())
                valueInput.setSelection(valueInput.text.length)
            }
        }

        fun persist(nextRaw: Int, syncField: Boolean, focusPreview: Boolean) {
            val next = nextRaw.coerceIn(min, max)
            val changed = next != value || prefs.getInt(key, defaultValue) != next
            if (!changed) {
                updateViews(next, syncField)
                return
            }
            prefs.edit().putInt(key, next).apply()
            if (focusPreview && currentFocus != previewInput) {
                valueInput.clearFocus()
                previewInput.requestFocus()
            }
            updateViews(next, syncField)
            refreshKeyboard()
        }

        fun persistManual() {
            val parsed = valueInput.text.toString().trim().toIntOrNull()
            if (parsed == null) {
                updateViews(prefs.getInt(key, defaultValue).coerceIn(min, max), syncField = true)
                return
            }
            persist(parsed, syncField = true, focusPreview = false)
        }

        val unitStep = step.coerceAtLeast(1)
        bindRepeatingMicroButton(minus) {
            persist(value - unitStep, syncField = true, focusPreview = true)
        }
        bindRepeatingMicroButton(plus) {
            persist(value + unitStep, syncField = true, focusPreview = true)
        }
        valueInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                persistManual()
                true
            } else {
                false
            }
        }
        valueInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) persistManual()
        }

        val buttonParams = LinearLayout.LayoutParams(dp(38), dp(36))
        controlRow.addView(minus, buttonParams)
        val barParams = LinearLayout.LayoutParams(0, dp(36), 1f)
        barParams.setMargins(dp(8), 0, dp(8), 0)
        controlRow.addView(bar, barParams)
        controlRow.addView(plus, LinearLayout.LayoutParams(dp(38), dp(36)))
        row.addView(controlRow, LinearLayout.LayoutParams(-1, dp(40)))
    }

    private fun addThemeColorControls(parent: LinearLayout) {
        val source = when {
            prefs.getBoolean(KeyboardPrefs.KEY_THEME_COLORS_OVERRIDDEN, false) -> "THEME SOURCE: KEYBOARD OVERRIDE"
            prefs.getBoolean(KeyboardPrefs.KEY_THEME_LAUNCHER_AVAILABLE, false) -> "THEME SOURCE: RETUI LAUNCHER"
            else -> "THEME SOURCE: KEYBOARD DEFAULT"
        }
        val sourceLabel = terminalLabel(source, TEXT_MEDIUM_SP, bold = true)
        sourceLabel.setTextColor(settingsAccentColor)
        val sourceParams = LinearLayout.LayoutParams(-1, dp(28))
        sourceParams.setMargins(0, dp(2), 0, dp(4))
        parent.addView(sourceLabel, sourceParams)

        addCommandButton(parent, getString(R.string.setting_sync_launcher_colors)) {
            syncColorsFromLauncher()
        }

        colorBindings().forEach { binding ->
            addThemeColorControl(parent, binding)
        }

    }

    private fun addThemeColorControl(parent: LinearLayout, binding: ColorBinding) {
        var value = binding.get(themeDraft)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.setPadding(dp(8), dp(7), dp(8), dp(7))
        row.background = panelDrawable(
            fill = theme.rowBg,
            stroke = withAlpha(theme.border, 170),
            strokeDp = 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_LIST_ITEM
        )
        val rowParams = LinearLayout.LayoutParams(-1, -2)
        rowParams.setMargins(0, 0, 0, dp(7))
        parent.addView(row, rowParams)

        val title = terminalLabel(
            binding.label.uppercase(Locale.US),
            TEXT_MEDIUM_SP,
            bold = true
        )
        row.addView(title, LinearLayout.LayoutParams(-1, dp(24)))

        val description = terminalLabel(binding.summary, TEXT_SMALL_SP, bold = false)
        description.setTextColor(settingsDimColor)
        description.maxLines = 2
        row.addView(description, LinearLayout.LayoutParams(-1, -2))

        val valueRow = LinearLayout(this)
        valueRow.orientation = LinearLayout.HORIZONTAL
        valueRow.gravity = Gravity.CENTER_VERTICAL
        val valueRowParams = LinearLayout.LayoutParams(-1, dp(42))
        valueRowParams.setMargins(0, dp(8), 0, dp(2))
        row.addView(valueRow, valueRowParams)

        val swatch = View(this)
        valueRow.addView(swatch, LinearLayout.LayoutParams(dp(48), dp(34)))

        val hexInput = terminalHexInput(value)
        val hexParams = LinearLayout.LayoutParams(0, dp(34), 1f)
        hexParams.leftMargin = dp(8)
        valueRow.addView(hexInput, hexParams)

        val channelViews = LinkedHashMap<Char, Pair<SeekBar, TextView>>()

        fun updateChannelViews() {
            channelViews.forEach { (channel, pair) ->
                val channelValue = colorChannel(value, channel)
                val slider = pair.first
                val label = pair.second
                if (slider.progress != channelValue) slider.progress = channelValue
                label.text = "$channel ${channelValue.toString().padStart(3, '0')}"
            }
        }

        fun render(next: Int, syncField: Boolean) {
            value = next
            themeDraft = binding.set(themeDraft, value)
            swatch.background = ColorSwatchDrawable(value, theme.border)
            if (syncField) {
                val hex = colorHex(value)
                if (hexInput.text.toString() != hex) {
                    hexInput.setText(hex)
                    hexInput.setSelection(hexInput.text.length)
                }
            }
            updateChannelViews()
        }

        fun persistManualHex() {
            val parsed = RetuiVisualContract.parseColor(hexInput.text.toString())
            if (parsed == null) {
                render(value, syncField = true)
                toast("INVALID COLOR")
            } else {
                render(parsed, syncField = true)
                persistColorOverride(themeDraft)
                hexInput.clearFocus()
                previewInput.requestFocus()
            }
        }

        hexInput.doAfterTextChanged { text ->
            RetuiVisualContract.parseColor(text?.toString())?.let { color ->
                render(color, syncField = false)
                sendPreviewTheme(themeDraft)
            }
        }

        listOf('A', 'R', 'G', 'B').forEach { channel ->
            val channelRow = LinearLayout(this)
            channelRow.orientation = LinearLayout.HORIZONTAL
            channelRow.gravity = Gravity.CENTER_VERTICAL
            val channelLabel = terminalLabel("$channel 000", TEXT_SMALL_SP, bold = true)
            channelLabel.setTextColor(settingsDimColor)
            channelRow.addView(channelLabel, LinearLayout.LayoutParams(dp(54), dp(34)))

            val slider = SeekBar(this)
            slider.max = 255
            slider.progress = colorChannel(value, channel)
            styleSlider(slider)
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) render(replaceColorChannel(value, channel, progress), syncField = true)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    persistColorOverride(themeDraft)
                }
            })
            channelRow.addView(slider, LinearLayout.LayoutParams(0, dp(34), 1f))
            channelViews[channel] = slider to channelLabel
            row.addView(channelRow, LinearLayout.LayoutParams(-1, dp(34)))
        }

        hexInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                persistManualHex()
                true
            } else {
                false
            }
        }
        hexInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) persistManualHex()
        }

        render(value, syncField = true)
    }

    private fun terminalHexInput(value: Int): EditText {
        val input = EditText(this)
        input.typeface = settingsTypeface()
        input.setSingleLine(true)
        input.setSelectAllOnFocus(true)
        input.gravity = Gravity.CENTER_VERTICAL
        input.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        input.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
        input.setTextColor(settingsInputTextColor)
        input.setHintTextColor(withAlpha(settingsDimColor, 150))
        input.textSize = TEXT_MEDIUM_SP
        input.setPadding(dp(10), 0, dp(10), 0)
        input.background = panelDrawable(
            fill = theme.inputBg,
            stroke = withAlpha(theme.inputBorder, 160),
            strokeDp = 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_UI_INPUT
        )
        input.setText(colorHex(value))
        return input
    }

    private fun syncColorsFromLauncher() {
        if (!prefs.getBoolean(KeyboardPrefs.KEY_THEME_LAUNCHER_AVAILABLE, false)) {
            toast("OPEN RETUI LAUNCHER FIRST")
            return
        }
        val launcherTheme = deriveSettingsTheme(readSettingsThemeSnapshot(KeyboardPrefs.KEY_THEME_LAUNCHER_PREFIX, SettingsTheme.DEFAULT))
        prefs.edit().putBoolean(KeyboardPrefs.KEY_THEME_COLORS_OVERRIDDEN, false).apply()
        theme = launcherTheme
        themeDraft = launcherTheme
        toast("FOLLOWING RETUI LAUNCHER THEME")
        configureWindow()
        rebuildRows()
        refreshKeyboard()
    }

    private fun persistColorOverride(next: SettingsTheme) {
        val saved = deriveSettingsTheme(next)
        if (saved == theme && prefs.getBoolean(KeyboardPrefs.KEY_THEME_COLORS_OVERRIDDEN, false)) return
        saveSettingsTheme(saved, overrideColors = true)
        theme = saved
        themeDraft = saved
        refreshKeyboard()
    }

    private fun saveCyberdeckMode(enabled: Boolean) {
        val saved = deriveSettingsTheme(theme.copy(cyberdeckMode = enabled))
        saveSettingsTheme(saved, overrideColors = true)
        theme = saved
        themeDraft = saved
        configureWindow()
        rebuildRows()
        refreshKeyboard()
    }

    private fun addDictionaryControls(parent: LinearLayout) {
        val words = LocalDictionary.userWords(prefs)
        val count = terminalLabel("LOCAL WORDS: ${words.size}", TEXT_MEDIUM_SP, bold = true)
        count.setTextColor(settingsAccentColor)
        val countParams = LinearLayout.LayoutParams(-1, dp(30))
        countParams.setMargins(0, dp(2), 0, dp(4))
        parent.addView(count, countParams)

        addDictionaryAddRow(parent)
        addCommandButton(parent, getString(R.string.setting_dictionary_edit)) {
            dictionaryEditorOpen = true
            expandedSections.add("DICTIONARY")
            rebuildRows()
        }
        if (dictionaryEditorOpen) {
            addDictionaryEditor(parent)
        }

        val corrections = LearnedCorrections.pairs(prefs).size
        val learned = terminalLabel("LEARNED CORRECTIONS: $corrections", TEXT_MEDIUM_SP, bold = true)
        learned.setTextColor(settingsAccentColor)
        val learnedParams = LinearLayout.LayoutParams(-1, dp(30))
        learnedParams.setMargins(0, dp(2), 0, dp(4))
        parent.addView(learned, learnedParams)
        addCommandButton(parent, getString(R.string.setting_corrections_edit)) {
            correctionsEditorOpen = true
            expandedSections.add("DICTIONARY")
            rebuildRows()
        }
        if (correctionsEditorOpen) {
            addTextListEditor(
                parent = parent,
                text = LearnedCorrections.editableText(prefs),
                onSave = { text -> toast("KEPT ${LearnedCorrections.keepOnly(prefs, text)} CORRECTIONS") },
                onClose = { correctionsEditorOpen = false }
            )
        }
    }

    private fun addProfileControls(parent: LinearLayout) {
        addCommandButton(parent, getString(R.string.setting_profile_backup)) {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            intent.type = "application/json"
            intent.putExtra(Intent.EXTRA_TITLE, "retui-keyboard-profile.json")
            profileBackupPicker.launch(intent)
        }
        addCommandButton(parent, getString(R.string.setting_profile_restore)) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            intent.type = "application/json"
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            profileRestorePicker.launch(intent)
        }
    }

    private fun addDictionaryAddRow(parent: LinearLayout) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(8), dp(7), dp(8), dp(7))
        row.background = panelDrawable(
            fill = theme.rowBg,
            stroke = withAlpha(theme.border, 170),
            strokeDp = 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_LIST_ITEM
        )
        val rowParams = LinearLayout.LayoutParams(-1, dp(52))
        rowParams.setMargins(0, 0, 0, dp(7))
        parent.addView(row, rowParams)

        val input = terminalWordInput()
        row.addView(input, LinearLayout.LayoutParams(0, dp(36), 1f))

        val add = terminalMicroButton("+")
        val addParams = LinearLayout.LayoutParams(dp(42), dp(36))
        addParams.leftMargin = dp(8)
        row.addView(add, addParams)

        fun addWord() {
            val raw = input.text.toString()
            if (LocalDictionary.learnTypedWord(prefs, raw, force = true)) {
                input.setText("")
                toast("WORD ADDED")
                rebuildRows()
                refreshKeyboard()
            } else {
                toast("INVALID WORD")
            }
        }
        add.setOnClickListener { addWord() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                addWord()
                true
            } else {
                false
            }
        }
    }

    private fun addDictionaryEditor(parent: LinearLayout) {
        addTextListEditor(
            parent = parent,
            text = LocalDictionary.editableText(prefs),
            onSave = { text -> toast("SAVED ${LocalDictionary.replaceUserWords(prefs, text).wordCount} WORDS") },
            onClose = { dictionaryEditorOpen = false }
        )
    }

    /** A multi-line list with SAVE and CLOSE, one entry per line. */
    private fun addTextListEditor(parent: LinearLayout, text: String, onSave: (String) -> Unit, onClose: () -> Unit) {
        val editor = terminalDictionaryEditor()
        editor.setText(text)
        val editorParams = LinearLayout.LayoutParams(-1, dp(178))
        editorParams.setMargins(0, 0, 0, dp(7))
        parent.addView(editor, editorParams)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.gravity = Gravity.CENTER_VERTICAL
        val actionsParams = LinearLayout.LayoutParams(-1, dp(44))
        actionsParams.setMargins(0, 0, 0, dp(7))
        parent.addView(actions, actionsParams)

        val save = terminalEditorButton("SAVE")
        val close = terminalEditorButton("CLOSE")
        val saveParams = LinearLayout.LayoutParams(0, -1, 1f)
        saveParams.rightMargin = dp(4)
        val closeParams = LinearLayout.LayoutParams(0, -1, 1f)
        closeParams.leftMargin = dp(4)
        actions.addView(save, saveParams)
        actions.addView(close, closeParams)

        save.setOnClickListener {
            onSave(editor.text.toString())
            onClose()
            rebuildRows()
            refreshKeyboard()
        }
        close.setOnClickListener {
            onClose()
            rebuildRows()
        }
    }

    // ---- First-install setup and "what's new" ----

    private fun addStaticHeader(parent: LinearLayout, text: String) {
        val header = terminalLabel(text.uppercase(Locale.US), TEXT_MEDIUM_SP, bold = true)
        header.setTextColor(settingsAccentColor)
        header.setPadding(dp(4), dp(10), dp(4), dp(4))
        parent.addView(header, LinearLayout.LayoutParams(-1, -2))
    }

    private fun addBodyText(parent: LinearLayout, text: String, dim: Boolean = true, sizeSp: Float = TEXT_MEDIUM_SP) {
        val body = terminalLabel(text, sizeSp, bold = !dim)
        if (dim) body.setTextColor(settingsDimColor)
        body.setLineSpacing(dp(3).toFloat(), 1f)
        body.setPadding(dp(4), dp(2), dp(4), dp(6))
        parent.addView(body, LinearLayout.LayoutParams(-1, -2))
    }

    /** A row that is one of several exclusive choices; the selected one carries the marker. */
    private fun addChoiceRow(parent: LinearLayout, label: String, summary: String, selected: Boolean, onChoose: () -> Unit) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(8), dp(7), dp(8), dp(7))
        row.minimumHeight = dp(48)
        row.isClickable = true
        row.isFocusable = true
        row.contentDescription = "$label. ${if (selected) "Selected" else "Not selected"}. $summary"
        row.background = panelDrawable(
            fill = theme.rowBg,
            stroke = if (selected) settingsAccentColor else withAlpha(theme.border, 170),
            strokeDp = if (selected) 1.5f else 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = if (selected) RetuiVisualContract.FRAME_ROLE_LIST_ITEM_SELECTED else RetuiVisualContract.FRAME_ROLE_LIST_ITEM
        )
        val marker = terminalLabel(if (selected) "(•)" else "( )", TEXT_MEDIUM_SP, bold = true)
        if (selected) marker.setTextColor(settingsAccentColor) else marker.setTextColor(settingsDimColor)
        row.addView(marker, LinearLayout.LayoutParams(dp(34), -2))
        val copy = LinearLayout(this)
        copy.orientation = LinearLayout.VERTICAL
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        copy.addView(terminalLabel(label.uppercase(Locale.US), TEXT_MEDIUM_SP, bold = true), LinearLayout.LayoutParams(-1, dp(22)))
        val description = terminalLabel(summary, TEXT_SMALL_SP, bold = false)
        description.setTextColor(settingsDimColor)
        copy.addView(description, LinearLayout.LayoutParams(-1, -2))
        row.setOnClickListener { if (!selected) onChoose() }
        val params = LinearLayout.LayoutParams(-1, -2)
        params.setMargins(0, 0, 0, dp(7))
        parent.addView(row, params)
    }

    private fun addSetupStep(parent: LinearLayout, label: String, summary: String, done: Boolean, action: String, onAction: () -> Unit) {
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(terminalLabel(label.uppercase(Locale.US), TEXT_MEDIUM_SP, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        val status = terminalLabel(if (done) "[ DONE ]" else "[ TO DO ]", TEXT_SMALL_SP, bold = true)
        status.setTextColor(if (done) settingsAccentColor else settingsDimColor)
        head.addView(status, LinearLayout.LayoutParams(-2, -2))
        head.setPadding(dp(4), dp(10), dp(4), dp(2))
        parent.addView(head, LinearLayout.LayoutParams(-1, -2))
        addBodyText(parent, summary)
        val button = commandButton(action)
        if (!done) button.background = buttonDrawable(primary = true)
        button.setOnClickListener { onAction() }
        val params = LinearLayout.LayoutParams(-1, dp(44))
        params.setMargins(0, dp(2), 0, dp(6))
        parent.addView(button, params)
    }

    private fun addNavRow(backLabel: String?, onBack: () -> Unit, nextLabel: String, onNext: () -> Unit) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        if (backLabel != null) {
            val back = commandButton(backLabel)
            back.setOnClickListener { onBack() }
            row.addView(back, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        val next = commandButton(nextLabel)
        next.background = buttonDrawable(primary = true)
        next.setOnClickListener { onNext() }
        val nextParams = LinearLayout.LayoutParams(0, dp(44), 1f)
        if (backLabel != null) nextParams.leftMargin = dp(6)
        row.addView(next, nextParams)
        // Pinned under the scrolling page so Back and Next never scroll out of reach.
        val params = LinearLayout.LayoutParams(-1, dp(44))
        params.setMargins(0, dp(8), 0, 0)
        footerHost.addView(row, params)
    }

    private fun addSetupRows(parent: LinearLayout) {
        prefs.edit().putBoolean(Onboarding.KEY_SETUP_STARTED, true).apply()
        when (setupPage) {
            0 -> addSetupKeyboardPage(parent)
            1 -> addSetupLookPage(parent)
            else -> addSetupVoicePage(parent)
        }
    }

    private fun addSetupKeyboardPage(parent: LinearLayout) {
        addBodyText(parent, "WELCOME.", dim = false, sizeSp = TEXT_LARGE_SP)
        addBodyText(parent, "Three short steps. Everything stays on this phone: Keys has no internet permission.")
        val enabled = keyboardEnabled()
        addSetupStep(
            parent, "1  Turn on Re:TUI Keys",
            "Opens Android's keyboard list. Android shows the same warning for every keyboard you add.",
            done = enabled, action = "Open keyboard list"
        ) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        addSetupStep(
            parent, "2  Switch to it",
            if (enabled) "Pick Re:TUI Keys in the chooser. This screen moves on by itself." else "Turn Keys on first, then pick it in the chooser.",
            done = keyboardSelected(), action = "Choose keyboard"
        ) { (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() }
        addStaticHeader(parent, "Had Keys before?")
        addBodyText(parent, "Restore a backup and skip the rest.")
        addCommandButton(parent, getString(R.string.setting_profile_restore)) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            intent.type = "application/json"
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            profileRestorePicker.launch(intent)
        }
        addNavRow("Skip setup", ::finishSetup, "Next >") { showSurface(Onboarding.Surface.SETUP, 1) }
    }

    private fun addSetupLookPage(parent: LinearLayout) {
        addStaticHeader(parent, "Look")
        if (prefs.getBoolean(KeyboardPrefs.KEY_THEME_LAUNCHER_AVAILABLE, false)) {
            val following = !prefs.getBoolean(KeyboardPrefs.KEY_THEME_COLORS_OVERRIDDEN, false)
            addChoiceRow(parent, "Follow the Re:TUI launcher", "Colours, borders and font match the launcher.", following) {
                syncColorsFromLauncher()
            }
            addChoiceRow(parent, "Keys' own theme", "Set colours yourself in Settings later.", !following) {
                persistColorOverride(theme)
                rebuildRows()
            }
        } else {
            addBodyText(parent, "Using Keys' own theme. If you install the Re:TUI launcher, Keys picks up its look the first time you type there.")
        }
        addStaticHeader(parent, "Typing")
        addTerminalToggle(parent, getString(R.string.setting_show_number_row), getString(R.string.setting_show_number_row_summary),
            KeyboardPrefs.KEY_SHOW_NUMBER_ROW, KeyboardPrefs.DEFAULT_SHOW_NUMBER_ROW)
        addTerminalToggle(parent, getString(R.string.setting_show_arrow_row), getString(R.string.setting_show_arrow_row_summary),
            KeyboardPrefs.KEY_SHOW_ARROW_ROW, KeyboardPrefs.DEFAULT_SHOW_ARROW_ROW)
        addTerminalToggle(parent, getString(R.string.setting_glide_typing), getString(R.string.setting_glide_typing_summary),
            KeyboardPrefs.KEY_GLIDE_TYPING, KeyboardPrefs.DEFAULT_GLIDE_TYPING)
        addTerminalToggle(parent, getString(R.string.setting_learn_local_words), getString(R.string.setting_learn_local_words_summary),
            KeyboardPrefs.KEY_LEARN_LOCAL_WORDS, KeyboardPrefs.DEFAULT_LEARN_LOCAL_WORDS)
        addTerminalToggle(parent, getString(R.string.setting_sound_on_keypress), getString(R.string.setting_sound_on_keypress_summary),
            KeyboardPrefs.KEY_SOUND_ON_KEYPRESS, KeyboardPrefs.DEFAULT_SOUND_ON_KEYPRESS)
        addTerminalToggle(parent, getString(R.string.setting_vibrate_on_keypress), getString(R.string.setting_vibrate_on_keypress_summary),
            KeyboardPrefs.KEY_VIBRATE_ON_KEYPRESS, KeyboardPrefs.DEFAULT_VIBRATE_ON_KEYPRESS)
        addBodyText(parent, "The keyboard below changes as you choose.")
        addNavRow("< Back", { showSurface(Onboarding.Surface.SETUP, 0) }, "Next >") { showSurface(Onboarding.Surface.SETUP, 2) }
    }

    private fun addSetupVoicePage(parent: LinearLayout) {
        addStaticHeader(parent, "Voice typing")
        addBodyText(parent, "A voice pack keeps speech on this phone. Keys can't go online, so the pack downloads in your browser and opens back here.")
        addVoiceEngineControls(parent)
        addVoiceFilterControls(parent)
        addStaticHeader(parent, "Microphone")
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            addBodyText(parent, "Allowed. Tap the mic key on the keyboard below to try it.")
        } else {
            addBodyText(parent, "Asked once. Then tap the mic key on the keyboard below to try it.")
            addCommandButton(parent, "Allow microphone") {
                startActivity(Intent(this, MicrophonePermissionActivity::class.java))
            }
        }
        addNavRow("< Back", { showSurface(Onboarding.Surface.SETUP, 1) }, "Finish", ::finishSetup)
    }

    private fun addVoiceFilterControls(parent: LinearLayout) {
        addStaticHeader(parent, "Other people talking")
        val mode = VoiceFilter.mode(prefs)
        fun choose(next: String) {
            prefs.edit().putString(VoiceFilter.KEY, next).apply()
            expandedSections.add("VOICE INPUT")
            rebuildRows()
        }
        addChoiceRow(parent, "Near voice only", "Skips quieter talk nearby. Voice packs only.", mode == VoiceFilter.NEAR) {
            choose(VoiceFilter.NEAR)
        }
        addChoiceRow(parent, "Type everything it hears", "No filtering.", mode == VoiceFilter.OFF) {
            choose(VoiceFilter.OFF)
        }
    }

    private fun finishSetup() {
        Onboarding.markSetupDone(prefs, Onboarding.versionCode(this))
        showSurface(Onboarding.Surface.SETTINGS)
    }

    private fun addChangelogRows(parent: LinearLayout) {
        Onboarding.markChangelogSeen(prefs, Onboarding.versionCode(this))
        addBodyText(parent, "RE:TUI KEYS ${Onboarding.versionName(this)}", dim = false, sizeSp = TEXT_LARGE_SP)
        addStaticHeader(parent, "Your call")
        addTerminalToggle(
            parent = parent,
            label = "Near voice only",
            summary = "New. Skips quieter talk nearby.",
            key = VoiceFilter.KEY,
            defaultValue = true,
            initialValue = VoiceFilter.mode(prefs) == VoiceFilter.NEAR,
            onChanged = { on -> prefs.edit().putString(VoiceFilter.KEY, if (on) VoiceFilter.NEAR else VoiceFilter.OFF).apply() }
        )
        getString(R.string.changelog_release_highlights).trim().split("\n\n").forEach { section ->
            val lines = section.trim().lines()
            addStaticHeader(parent, lines.first().trim())
            addBodyText(parent, lines.drop(1).joinToString("\n") { it.trim() })
        }
        addNavRow("Older versions", {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL)))
            } catch (_: Exception) {
                toast("NO BROWSER AVAILABLE")
            }
        }, "Continue") { showSurface(Onboarding.Surface.SETTINGS) }
    }

    private fun addCommandButton(parent: LinearLayout, label: String, action: () -> Unit) {
        val button = commandButton(label)
        button.setOnClickListener { action() }
        val params = LinearLayout.LayoutParams(-1, dp(44))
        params.setMargins(0, dp(5), 0, dp(3))
        parent.addView(button, params)
    }

    private fun commandButton(label: String): TextView {
        val button = TextView(this)
        button.text = label.uppercase(Locale.US)
        button.typeface = settingsTypeface()
        button.setTextColor(settingsTextColor)
        button.textSize = TEXT_MEDIUM_SP
        button.gravity = Gravity.CENTER
        button.setIncludeFontPadding(false)
        button.isClickable = true
        button.isFocusable = true
        button.minHeight = dp(42)
        button.setPadding(dp(10), 0, dp(10), 0)
        button.background = buttonDrawable(primary = false)
        return button
    }

    private fun showLicenses() {
        val files = (assets.list(LICENSES_ASSET_DIR) ?: emptyArray())
            .sortedWith(compareBy({ it != "THIRD_PARTY_NOTICES.md" }, { it.lowercase(Locale.US) }))
        if (files.isEmpty()) {
            toast("NO LICENSE FILES FOUND")
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.setting_open_source_licenses)
            .setItems(files.toTypedArray()) { _, index -> showAssetText("$LICENSES_ASSET_DIR/${files[index]}", files[index]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showAssetText(path: String, title: String) {
        val text = try {
            assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            toast("CANNOT OPEN $title")
            return
        }
        val body = TextView(this).apply {
            this.text = text
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(android.widget.ScrollView(this).apply { addView(body) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun addVoiceEngineControls(parent: LinearLayout) {
        val selected = VoiceEngines.selected(this, prefs)
        val status = terminalLabel("ENGINE: ${VoiceEngines.label(selected)}", TEXT_MEDIUM_SP, bold = true)
        status.setTextColor(settingsAccentColor)
        status.gravity = Gravity.CENTER
        parent.addView(status, LinearLayout.LayoutParams(-1, dp(38)))

        fun choose(choice: VoiceEngines.Choice) {
            VoiceEngines.select(prefs, choice)
            expandedSections.add("VOICE INPUT")
            rebuildRows()
        }
        if (selected != VoiceEngines.Choice.SystemDefault) {
            addCommandButton(parent, "Use system default") { choose(VoiceEngines.Choice.SystemDefault) }
        }
        val activePackId = (selected as? VoiceEngines.Choice.Local)?.pack?.id
        VoicePackManager.installed(this).forEach { pack ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val active = pack.id == activePackId
            val use = commandButton(if (active) "Using ${pack.name}" else "Use ${pack.name}")
            use.isEnabled = !active
            use.alpha = if (active) 0.7f else 1f
            use.setOnClickListener { choose(VoiceEngines.Choice.Local(pack)) }
            row.addView(use, LinearLayout.LayoutParams(0, dp(44), 1f))

            val delete = commandButton("DEL")
            delete.contentDescription = "Delete ${pack.name} voice pack"
            delete.setOnClickListener {
                if (VoicePackManager.delete(this, pack.id)) {
                    if (active) VoiceEngines.select(prefs, VoiceEngines.Choice.SystemDefault)
                    expandedSections.add("VOICE INPUT")
                    toast("DELETED ${pack.name}")
                    rebuildRows()
                } else {
                    toast("FAILED TO DELETE ${pack.name}")
                }
            }
            val deleteParams = LinearLayout.LayoutParams(dp(64), dp(44))
            deleteParams.leftMargin = dp(6)
            row.addView(delete, deleteParams)

            val rowParams = LinearLayout.LayoutParams(-1, dp(44))
            rowParams.setMargins(0, dp(5), 0, dp(3))
            parent.addView(row, rowParams)
        }
        val activeService = (selected as? VoiceEngines.Choice.Service)?.engine?.component
        VoiceEngines.installed(this).filter { it.component != activeService }.forEach { engine ->
            addCommandButton(parent, "Use ${engine.label}") { choose(VoiceEngines.Choice.Service(engine)) }
        }
        addCommandButton(parent, getString(R.string.setting_get_voice_packs)) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(VOICE_PACKS_URL)))
            } catch (_: Exception) {
                toast("NO BROWSER AVAILABLE")
            }
        }
        addCommandButton(parent, getString(R.string.setting_import_voice_pack)) {
            voicePackPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream", "*/*"))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
    }

    private fun importVoicePack(uri: Uri) {
        toast("INSTALLING VOICE PACK…")
        val appContext = applicationContext
        Thread {
            val result = PackImports.installVoicePack(appContext, prefs, uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                toast(result.uppercase(Locale.US))
                expandedSections.add("VOICE INPUT")
                rebuildRows()
            }
        }.start()
    }

    private fun addLanguagePackControls(parent: LinearLayout) {
        val packs = LanguagePackManager.installedPacks(this)
        val activeId = LanguagePackManager.activeId(prefs)
        val activeName = packs.firstOrNull { it.id == activeId }?.nativeName ?: "English"
        val status = terminalLabel("ACTIVE: $activeName", TEXT_MEDIUM_SP, bold = true)
        status.setTextColor(settingsAccentColor)
        status.gravity = Gravity.CENTER
        parent.addView(status, LinearLayout.LayoutParams(-1, dp(38)))

        if (activeId != LanguagePackManager.ENGLISH_ID) {
            addCommandButton(parent, "Use English") {
                LanguagePackManager.setActive(prefs, LanguagePackManager.ENGLISH_ID)
                rebuildRows()
                refreshKeyboard()
            }
        }
        packs.forEach { pack ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val use = commandButton(
                if (pack.id == activeId) "Using ${pack.nativeName} (${pack.languageTag})"
                else "Use ${pack.nativeName} (${pack.languageTag})"
            )
            use.isEnabled = pack.id != activeId
            use.alpha = if (use.isEnabled) 1f else 0.7f
            use.setOnClickListener {
                if (pack.id != activeId) {
                    LanguagePackManager.setActive(prefs, pack.id)
                    rebuildRows()
                    refreshKeyboard()
                }
            }
            row.addView(use, LinearLayout.LayoutParams(0, dp(44), 1f))

            val delete = commandButton("DEL")
            delete.contentDescription = "Delete ${pack.name} language pack"
            delete.setOnClickListener {
                if (LanguagePackManager.delete(this, prefs, pack.id)) {
                    expandedSections.add("LANGUAGE PACKS")
                    toast("DELETED ${pack.nativeName}; USING ENGLISH")
                    rebuildRows()
                    refreshKeyboard()
                } else {
                    toast("FAILED TO DELETE ${pack.nativeName}")
                }
            }
            val deleteParams = LinearLayout.LayoutParams(dp(64), dp(44))
            deleteParams.leftMargin = dp(6)
            row.addView(delete, deleteParams)

            val rowParams = LinearLayout.LayoutParams(-1, dp(44))
            rowParams.setMargins(0, dp(5), 0, dp(3))
            parent.addView(row, rowParams)
        }
        addCommandButton(parent, getString(R.string.setting_browse_language_packs)) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LANGUAGE_PACKS_URL)))
            } catch (_: Exception) {
                toast("NO BROWSER AVAILABLE")
            }
        }
        addCommandButton(parent, getString(R.string.setting_import_language_pack)) {
            languagePackPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream", "*/*"))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
    }

    private fun importLanguagePack(uri: Uri) {
        val result = try {
            contentResolver.openInputStream(uri)?.use { input ->
                LanguagePackManager.install(this, input)
            }
        } catch (_: Exception) {
            null
        }
        val pack = result?.pack
        if (pack == null) {
            toast(result?.error?.uppercase(Locale.US) ?: "LANGUAGE PACK IMPORT FAILED")
            return
        }
        LanguagePackManager.setActive(prefs, pack.id)
        expandedSections.add("LANGUAGE PACKS")
        toast("INSTALLED ${pack.nativeName}")
        rebuildRows()
        refreshKeyboard()
    }

    private fun showGlideTypingWarning(onAccepted: () -> Unit) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.setting_glide_typing_warning_title)
            .setMessage(R.string.setting_glide_typing_warning_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.setting_glide_typing_warning_enable) { _, _ ->
                onAccepted()
            }
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(
                panelDrawable(
                    fill = theme.panelBg,
                    stroke = theme.border,
                    strokeDp = 1.5f,
                    radiusDp = theme.outputCornerRadiusDp,
                    notch = false,
                    role = RetuiVisualContract.FRAME_ROLE_DIALOG
                )
            )
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.background = buttonDrawable(primary = true)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.background = buttonDrawable(primary = false)
        }
        dialog.show()
    }

    private fun showGlideTrainingSurface() {
        if (!prefs.getBoolean(KeyboardPrefs.KEY_GLIDE_TYPING, KeyboardPrefs.DEFAULT_GLIDE_TYPING)) {
            showGlideTypingWarning {
                showGlideTrainingSurfaceAfterWarning()
            }
            return
        }
        showGlideTrainingSurfaceAfterWarning()
    }

    private fun showGlideTrainingSurfaceAfterWarning() {
        prefs.edit()
            .putBoolean(KeyboardPrefs.KEY_GLIDE_TYPING, true)
            .putBoolean(KeyboardPrefs.KEY_GLIDE_DIAGNOSTICS, true)
            .apply()

        val phrases = glideTrainingPhrases()
        var index = prefs.getInt(GLIDE_TRAINING_INDEX_KEY, 0).coerceIn(0, phrases.size)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(22), dp(12), dp(10))
        root.setBackgroundColor(theme.bg)

        val title = terminalTab("GLIDE TRAINING", minWidthDp = 180)
        root.addView(title, LinearLayout.LayoutParams(-2, dp(34)))

        val progress = terminalLabel("", TEXT_MEDIUM_SP, bold = true)
        progress.setTextColor(settingsAccentColor)
        progress.setPadding(dp(2), dp(12), dp(2), dp(4))
        root.addView(progress, LinearLayout.LayoutParams(-1, dp(42)))

        val prompt = terminalLabel("", 22f, bold = true)
        prompt.gravity = Gravity.CENTER
        prompt.setTextColor(settingsTextColor)
        prompt.setPadding(dp(10), dp(10), dp(10), dp(10))
        prompt.background = panelDrawable(
            fill = theme.outputBg,
            stroke = theme.border,
            strokeDp = 1.2f,
            radiusDp = theme.outputCornerRadiusDp,
            notch = true,
            role = RetuiVisualContract.FRAME_ROLE_LIST_ITEM_SELECTED
        )
        root.addView(prompt, LinearLayout.LayoutParams(-1, dp(92)))

        val input = EditText(this)
        input.typeface = settingsTypeface()
        input.setSingleLine(true)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
        input.setTextColor(settingsInputTextColor)
        input.setHintTextColor(withAlpha(settingsDimColor, 150))
        input.textSize = 18f
        input.setPadding(dp(12), 0, dp(12), 0)
        input.background = panelDrawable(
            fill = theme.inputBg,
            stroke = withAlpha(theme.inputBorder, 190),
            strokeDp = 1.1f,
            radiusDp = theme.outputCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_UI_INPUT
        )
        val inputParams = LinearLayout.LayoutParams(-1, dp(56))
        inputParams.setMargins(0, dp(12), 0, dp(10))
        root.addView(input, inputParams)
        previewInput = input

        fun render() {
            if (index >= phrases.size) {
                progress.text = "COMPLETE: ${phrases.size}/${phrases.size}"
                prompt.text = "training complete"
                input.setText("")
                input.hint = "complete"
                input.isEnabled = false
            } else {
                progress.text = "PHRASE ${index + 1} / ${phrases.size}"
                prompt.text = phrases[index]
                input.hint = "type phrase and press enter"
                input.isEnabled = true
            }
        }

        fun submit() {
            if (index >= phrases.size) return
            val expected = phrases[index]
            val typed = input.text.toString().trim()
            appendGlideTrainingResult(index, expected, typed)
            index = (index + 1).coerceAtMost(phrases.size)
            prefs.edit().putInt(GLIDE_TRAINING_INDEX_KEY, index).apply()
            input.setText("")
            render()
        }

        input.setOnEditorActionListener { _, actionId, event ->
            val enterUp = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP
            if (actionId == EditorInfo.IME_ACTION_DONE || enterUp) {
                submit()
                true
            } else {
                false
            }
        }

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.gravity = Gravity.CENTER
        root.addView(actions, LinearLayout.LayoutParams(-1, dp(48)))

        addInlineTrainingButton(actions, "SKIP") {
            submit()
        }
        addInlineTrainingButton(actions, "RESET") {
            index = 0
            prefs.edit().putInt(GLIDE_TRAINING_INDEX_KEY, index).apply()
            resetGlideTrainingLogs()
            input.setText("")
            render()
        }

        val exportActions = LinearLayout(this)
        exportActions.orientation = LinearLayout.HORIZONTAL
        exportActions.gravity = Gravity.CENTER
        root.addView(exportActions, LinearLayout.LayoutParams(-1, dp(48)))

        addInlineTrainingButton(exportActions, "EXPORT") {
            shareGlideTrainingExport()
        }
        addInlineTrainingButton(exportActions, "CLEAR") {
            resetGlideTrainingLogs()
            Toast.makeText(this, "Glide test logs cleared", Toast.LENGTH_SHORT).show()
        }
        addInlineTrainingButton(exportActions, "CLOSE") {
            setContentView(settingsView())
            showPreviewKeyboard()
        }

        val note = terminalLabel(
            "Offline logs stay local until EXPORT opens the Android share sheet.",
            TEXT_SMALL_SP,
            bold = false
        )
        note.setTextColor(settingsDimColor)
        note.setPadding(dp(2), dp(10), dp(2), 0)
        note.maxLines = 3
        root.addView(note, LinearLayout.LayoutParams(-1, -2))

        setContentView(root)
        render()
        input.requestFocus()
        showPreviewKeyboard(delayMs = 120L)
    }

    private fun addInlineTrainingButton(parent: LinearLayout, label: String, action: () -> Unit) {
        val button = terminalLabel(label, TEXT_MEDIUM_SP, bold = true)
        button.gravity = Gravity.CENTER
        button.setTextColor(settingsTextColor)
        button.isClickable = true
        button.isFocusable = true
        button.background = buttonDrawable(primary = false)
        button.setOnClickListener { action() }
        val params = LinearLayout.LayoutParams(0, dp(42), 1f)
        params.setMargins(dp(3), 0, dp(3), 0)
        parent.addView(button, params)
    }

    private fun appendGlideTrainingResult(index: Int, expected: String, typed: String) {
        try {
            val file = glideTrainingFile()
            val payload = JSONObject()
                .put("timestamp", System.currentTimeMillis())
                .put("index", index)
                .put("expected", expected)
                .put("typed", typed)
                .put("exact", normalizeTrainingText(expected) == normalizeTrainingText(typed))
            file.appendText(payload.toString() + "\n")
        } catch (_: Exception) {
        }
    }

    private fun glideTrainingFile(): File {
        val root = getExternalFilesDir(null) ?: filesDir
        val dir = File(root, "glide-diagnostics")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "glide-training.jsonl")
    }

    private fun glideDiagnosticsDir(): File {
        val root = getExternalFilesDir(null) ?: filesDir
        val dir = File(root, "glide-diagnostics")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun resetGlideTrainingLogs() {
        val dir = glideDiagnosticsDir()
        listOf(
            "glide-training.jsonl",
            "glide-sessions.jsonl",
            "glide-sessions.previous.jsonl"
        ).forEach { name ->
            File(dir, name).delete()
        }
    }

    private fun shareGlideTrainingExport() {
        try {
            val zip = createGlideTrainingExport()
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", zip)
            val intent = Intent(Intent.ACTION_SEND)
                .setType("application/zip")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, "Re:TUI Keyboard glide test results")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(intent, "Share glide test results"))
        } catch (error: Exception) {
            Toast.makeText(this, "No glide test results to export", Toast.LENGTH_SHORT).show()
        }
    }

    private fun createGlideTrainingExport(): File {
        val dir = glideDiagnosticsDir()
        val exportDir = File(dir, "exports")
        if (!exportDir.exists()) exportDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val zip = File(exportDir, "retui-glide-test-$stamp.zip")
        val training = File(dir, "glide-training.jsonl")
        val sessions = File(dir, "glide-sessions.jsonl")
        val previousSessions = File(dir, "glide-sessions.previous.jsonl")
        val available = listOf(training, sessions, previousSessions).filter { it.exists() && it.length() > 0L }
        if (available.isEmpty()) error("No glide logs")

        ZipOutputStream(zip.outputStream()).use { out ->
            out.putTextEntry("README.txt", glideExportReadme())
            out.putTextEntry("summary.txt", glideTrainingSummary(training))
            available.forEach { file ->
                out.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { input -> input.copyTo(out) }
                out.closeEntry()
            }
        }
        return zip
    }

    private fun ZipOutputStream.putTextEntry(name: String, value: String) {
        putNextEntry(ZipEntry(name))
        write(value.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun glideExportReadme(): String {
        return buildString {
            appendLine("Re:TUI Keyboard glide test export")
            appendLine()
            appendLine("This export is created offline from app-scoped files.")
            appendLine("No network upload is performed by the keyboard.")
            appendLine()
            appendLine("Files:")
            appendLine("- glide-training.jsonl: expected phrase, typed phrase, exact match flag")
            appendLine("- glide-sessions.jsonl: local swipe traces, candidates, committed word, context words")
            appendLine("- summary.txt: quick human-readable result summary")
        }
    }

    private fun glideTrainingSummary(training: File): String {
        if (!training.exists() || training.length() == 0L) return "No training records found.\n"
        var total = 0
        var exact = 0
        val mismatches = mutableListOf<String>()
        training.forEachLine { line ->
            try {
                val row = JSONObject(line)
                total += 1
                if (row.optBoolean("exact", false)) {
                    exact += 1
                } else {
                    val expected = row.optString("expected")
                    val typed = row.optString("typed")
                    mismatches.add("expected: $expected\ntyped:    $typed")
                }
            } catch (_: Exception) {
            }
        }
        return buildString {
            appendLine("Glide training summary")
            appendLine()
            appendLine("prompts: $total")
            appendLine("exact: $exact")
            appendLine("mismatches: ${total - exact}")
            if (mismatches.isNotEmpty()) {
                appendLine()
                appendLine("Mismatches:")
                mismatches.forEachIndexed { index, mismatch ->
                    appendLine()
                    appendLine("${index + 1}.")
                    appendLine(mismatch)
                }
            }
        }
    }

    private fun normalizeTrainingText(value: String): String {
        return value.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ")
    }

    private fun glideTrainingPhrases(): List<String> {
        return listOf(
            "hi how are you",
            "hi how are things",
            "how are you doing",
            "what are you doing",
            "are you there",
            "are you free",
            "good morning",
            "good night",
            "thank you",
            "thanks for the update",
            "i will check",
            "i will send it",
            "can you check this",
            "open the settings",
            "open keyboard settings",
            "see you soon",
            "talk to you later",
            "i am working",
            "we should test this",
            "the app works"
        )
    }

    private fun backgroundLabel(): String {
        val uri = prefs.getString(KeyboardPrefs.KEY_BACKGROUND_IMAGE_URI, null)
        if (uri.isNullOrBlank()) return getString(R.string.setting_no_background)
        return try {
            Uri.parse(uri).lastPathSegment ?: getString(R.string.setting_background_selected)
        } catch (_: Exception) {
            getString(R.string.setting_background_selected)
        }
    }

    private fun fontLabel(): String {
        val uri = prefs.getString(KeyboardPrefs.KEY_FONT_URI, null)
        if (uri.isNullOrBlank()) return "DEFAULT MONOSPACE"
        return try {
            Uri.parse(uri).lastPathSegment ?: "CUSTOM FONT"
        } catch (_: Exception) {
            "CUSTOM FONT"
        }
    }

    private fun settingsTypeface(): Typeface {
        val uri = prefs.getString(KeyboardPrefs.KEY_FONT_URI, null)?.takeIf { it.isNotBlank() }
        if (uri == cachedSettingsFontUri) return cachedSettingsTypeface ?: Typeface.MONOSPACE
        cachedSettingsFontUri = uri
        cachedSettingsTypeface = uri?.let {
            try {
                contentResolver.openFileDescriptor(Uri.parse(it), "r")?.use { descriptor ->
                    Typeface.Builder(descriptor.fileDescriptor).build()
                }
            } catch (_: Exception) {
                null
            }
        }
        return cachedSettingsTypeface ?: Typeface.MONOSPACE
    }

    private fun clearSettingsTypefaceCache() {
        cachedSettingsFontUri = null
        cachedSettingsTypeface = null
    }

    private fun previewDockView(): LinearLayout {
        previewDock = LinearLayout(this)
        previewDock.orientation = LinearLayout.VERTICAL
        previewDock.clipChildren = false
        previewDock.clipToPadding = false
        previewDock.setPadding(dp(8), dp(14), dp(8), dp(8))
        previewDock.setBackgroundColor(theme.panelBg)

        val previewFrame = FrameLayout(this)
        previewFrame.clipChildren = false
        previewFrame.clipToPadding = false
        previewFrame.background = panelDrawable(
            fill = theme.inputBg,
            stroke = withAlpha(theme.inputBorder, 180),
            strokeDp = 1.2f,
            radiusDp = theme.outputCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_SETTINGS
        )
        previewDock.addView(previewFrame, LinearLayout.LayoutParams(-1, dp(52)))

        val previewLabel = terminalTab("PREVIEW", minWidthDp = 104, small = true)
        val labelParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
        labelParams.leftMargin = dp(12)
        labelParams.topMargin = -dp(13)
        previewFrame.addView(previewLabel, labelParams)
        previewLabel.bringToFront()
        bindPanelCutouts(previewFrame, previewLabel)

        val group = LinearLayout(this)
        group.orientation = LinearLayout.HORIZONTAL
        group.gravity = Gravity.CENTER_VERTICAL
        group.setPadding(dp(10), dp(4), dp(10), dp(4))
        group.setBackgroundColor(Color.TRANSPARENT)
        val groupParams = FrameLayout.LayoutParams(-1, dp(38), Gravity.BOTTOM)
        groupParams.leftMargin = dp(8)
        groupParams.rightMargin = dp(8)
        groupParams.bottomMargin = dp(3)
        previewFrame.addView(group, groupParams)

        val prefix = terminalLabel("$", TEXT_MEDIUM_SP, bold = true)
        prefix.gravity = Gravity.CENTER
        prefix.setTextColor(settingsInputTextColor)
        group.addView(prefix, LinearLayout.LayoutParams(dp(18), -1))

        previewInput = EditText(this)
        previewInput.isFocusableInTouchMode = true
        previewInput.typeface = settingsTypeface()
        previewInput.setSingleLine(true)
        previewInput.hint = getString(R.string.setting_preview_hint)
        previewInput.setTextColor(settingsInputTextColor)
        previewInput.setHintTextColor(withAlpha(settingsInputTextColor, 150))
        previewInput.setBackgroundColor(Color.TRANSPARENT)
        previewInput.setPadding(dp(6), 0, dp(6), 0)
        previewInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        previewInput.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_FULLSCREEN
        group.addView(previewInput, LinearLayout.LayoutParams(0, -1, 1f))

        return previewDock
    }

    private fun terminalLabel(text: String, sizeSp: Float, bold: Boolean): TextView {
        val view = TextView(this)
        view.text = text
        view.typeface = settingsTypeface()
        view.setTextColor(settingsTextColor)
        view.textSize = sizeSp
        view.gravity = Gravity.CENTER_VERTICAL
        view.setIncludeFontPadding(false)
        if (bold) {
            view.setTypeface(Typeface.create(settingsTypeface(), Typeface.BOLD))
        }
        return view
    }

    private fun terminalTab(text: String, minWidthDp: Int, small: Boolean = false): TextView {
        val size = if (small) {
            TEXT_MEDIUM_SP
        } else {
            TEXT_LARGE_SP
        }
        val view = terminalLabel(text, size, bold = true)
        view.gravity = Gravity.CENTER
        view.setTextColor(settingsHeaderTextColor)
        view.minWidth = dp(minWidthDp)
        view.minHeight = if (small) dp(26) else dp(30)
        view.setPadding(dp(12), dp(2), dp(12), dp(2))
        view.background = tabDrawable(theme.headerBg)
        return view
    }

    private fun terminalIconButton(text: String, minWidthDp: Int): TextView {
        val view = terminalTab(text, minWidthDp)
        view.background = panelDrawable(
            fill = theme.headerBg,
            stroke = theme.headerTabBorder,
            strokeDp = 1.2f,
            radiusDp = theme.headerCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_ICON_BUTTON
        )
        return view
    }

    private fun terminalValueInput(value: Int): EditText {
        val input = EditText(this)
        input.typeface = settingsTypeface()
        input.setSingleLine(true)
        input.setSelectAllOnFocus(true)
        input.gravity = Gravity.CENTER
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
        input.setTextColor(settingsInputTextColor)
        input.setHintTextColor(withAlpha(settingsDimColor, 150))
        input.textSize = TEXT_MEDIUM_SP
        input.setPadding(dp(2), 0, dp(2), 0)
        input.background = panelDrawable(
            fill = theme.inputBg,
            stroke = withAlpha(theme.inputBorder, 160),
            strokeDp = 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_UI_INPUT
        )
        input.setText(value.toString())
        return input
    }

    private fun terminalWordInput(): EditText {
        val input = EditText(this)
        input.typeface = settingsTypeface()
        input.setSingleLine(true)
        input.hint = getString(R.string.setting_dictionary_add_hint).uppercase(Locale.US)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
        input.setTextColor(settingsInputTextColor)
        input.setHintTextColor(withAlpha(settingsDimColor, 150))
        input.textSize = TEXT_MEDIUM_SP
        input.setPadding(dp(10), 0, dp(10), 0)
        input.background = panelDrawable(
            fill = theme.inputBg,
            stroke = withAlpha(theme.inputBorder, 160),
            strokeDp = 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_UI_INPUT
        )
        return input
    }

    private fun terminalDictionaryEditor(): EditText {
        val input = EditText(this)
        input.typeface = settingsTypeface()
        input.setSingleLine(false)
        input.minLines = 6
        input.gravity = Gravity.TOP or Gravity.START
        input.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
        input.setTextColor(settingsInputTextColor)
        input.setHintTextColor(withAlpha(settingsDimColor, 150))
        input.textSize = TEXT_MEDIUM_SP
        input.setPadding(dp(10), dp(8), dp(10), dp(8))
        input.background = panelDrawable(
            fill = theme.inputBg,
            stroke = withAlpha(theme.inputBorder, 160),
            strokeDp = 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_UI_INPUT
        )
        return input
    }

    private fun terminalEditorButton(text: String): TextView {
        val button = terminalLabel(text, TEXT_MEDIUM_SP, bold = true)
        button.gravity = Gravity.CENTER
        button.isClickable = true
        button.isFocusable = true
        button.background = buttonDrawable(primary = text in PRIMARY_ACTIONS)
        return button
    }

    private fun terminalMicroButton(text: String): TextView {
        val button = terminalLabel(text, 18f, bold = true)
        button.gravity = Gravity.CENTER
        button.isClickable = true
        button.isFocusable = true
        button.background = panelDrawable(
            fill = theme.headerBg,
            stroke = theme.border,
            strokeDp = 1f,
            radiusDp = theme.headerCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_ICON_BUTTON
        )
        return button
    }

    private fun bindRepeatingMicroButton(button: View, action: () -> Unit) {
        var pressed = false
        val repeat = object : Runnable {
            override fun run() {
                if (!pressed) return
                action()
                previewHandler.postDelayed(this, CONTROL_REPEAT_INTERVAL_MS)
            }
        }
        button.setOnTouchListener { touched, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressed = true
                    touched.isPressed = true
                    action()
                    previewHandler.postDelayed(repeat, CONTROL_REPEAT_INITIAL_DELAY_MS)
                    true
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    pressed = false
                    touched.isPressed = false
                    previewHandler.removeCallbacks(repeat)
                    true
                }
                else -> true
            }
        }
    }

    private fun terminalToggleChip(enabled: Boolean): TextView {
        val chip = terminalLabel(if (enabled) "ON" else "OFF", TEXT_MEDIUM_SP, bold = true)
        chip.gravity = Gravity.CENTER
        chip.setPadding(dp(8), 0, dp(8), 0)
        chip.isClickable = false
        chip.isFocusable = false
        return chip
    }

    private fun backupProfile(uri: Uri) {
        val written = try {
            val stream = contentResolver.openOutputStream(uri)
            if (stream == null) {
                false
            } else {
                stream.use {
                    OutputStreamWriter(it, Charsets.UTF_8).use { writer ->
                        writer.write(KeyboardProfileBackup.exportJson(prefs))
                    }
                }
                true
            }
        } catch (_: Exception) {
            false
        }
        toast(if (written) "PROFILE BACKED UP" else "BACKUP FAILED")
    }

    private fun restoreProfile(uri: Uri) {
        val result = try {
            val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            if (raw.isNullOrBlank()) {
                null
            } else {
                KeyboardProfileBackup.importJson(prefs, raw)
            }
        } catch (_: Exception) {
            null
        }
        if (result == null) {
            toast("RESTORE FAILED")
            return
        }
        dictionaryEditorOpen = false
        theme = loadSettingsTheme(null)
        themeDraft = theme
        toast("RESTORED ${result.wordCount} WORDS / ${result.preferenceCount} SETTINGS")
        if (surface == Onboarding.Surface.SETUP) return finishSetup()
        rebuildRows()
        refreshKeyboard()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun terminalBar(value: Int, min: Int, max: Int): TextView {
        val bar = terminalLabel(glyphBar(value, min, max), TEXT_MEDIUM_SP, bold = true)
        bar.gravity = Gravity.CENTER
        bar.setTextColor(settingsAccentColor)
        bar.isClickable = false
        bar.isFocusable = false
        bar.background = panelDrawable(
            fill = theme.inputBg,
            stroke = withAlpha(theme.inputBorder, 140),
            strokeDp = 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_SLIDER_TRACK
        )
        return bar
    }

    private fun glyphBar(value: Int, min: Int, max: Int): String {
        val clamped = value.coerceIn(min, max)
        val ratio = if (max == min) 1f else (clamped - min).toFloat() / (max - min).toFloat()
        val filled = (ratio * BAR_SEGMENTS).roundToInt().coerceIn(0, BAR_SEGMENTS)
        val out = StringBuilder("[")
        repeat(filled) { out.append('█') }
        repeat(BAR_SEGMENTS - filled) { out.append('░') }
        return out.append(']').toString()
    }

    private fun refreshKeyboard() {
        if (!::previewInput.isInitialized) return
        sendRefreshSettings()
        sendPreviewTheme()
        if (currentFocus !is EditText || currentFocus == previewInput) {
            showPreviewKeyboard(delayMs = 80L)
        }
    }

    private fun showPreviewKeyboard(delayMs: Long = 250L) {
        if (!::previewInput.isInitialized || !wantsPreview()) return
        cancelPreviewCallbacks()
        previewFocusRunnable = Runnable {
            if (isFinishing || !::previewInput.isInitialized) return@Runnable
            previewInput.requestFocus()
            sendRefreshSettings()
            sendPreviewTheme()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(previewInput, InputMethodManager.SHOW_IMPLICIT)
            previewThemeRunnable = Runnable {
                if (!isFinishing) {
                    sendRefreshSettings()
                    sendPreviewTheme()
                }
            }
            previewHandler.postDelayed(previewThemeRunnable!!, 160L)
        }
        previewHandler.postDelayed(previewFocusRunnable!!, delayMs)
    }

    private fun cancelPreviewCallbacks() {
        previewFocusRunnable?.let { previewHandler.removeCallbacks(it) }
        previewThemeRunnable?.let { previewHandler.removeCallbacks(it) }
        previewFocusRunnable = null
        previewThemeRunnable = null
    }

    private fun sendPreviewTheme(previewTheme: SettingsTheme = theme) {
        if (!::previewInput.isInitialized) return
        val data = Bundle().apply {
            val C = RetuiVisualContract
            putInt(C.BG, previewTheme.bg)
            putInt(C.TEXT, previewTheme.text)
            putInt(C.BORDER, previewTheme.border)
            putInt(C.TERMINAL_BG, previewTheme.panelBg)
            putInt(C.HEADER_BG, previewTheme.headerBg)
            putInt("terminal_header_border_color", previewTheme.headerTabBorder)
            putInt(C.HEADER_TEXT, previewTheme.headerText)
            putInt(C.BUTTON_BG, previewTheme.inputBg)
            putInt(C.BUTTON_TEXT, previewTheme.inputText)
            putInt("keyboard_special_key_bg", previewTheme.specialKeyBg)
            putInt("keyboard_special_key_text", previewTheme.specialKeyText)
            putInt(C.OUTPUT_BG, previewTheme.outputBg)
            putInt(C.OUTPUT_BORDER, previewTheme.outputBorder)
            putBoolean(C.DASHED_BORDERS, previewTheme.dashedBorders)
            putInt(C.DASHED_BORDER_DASH_LENGTH, previewTheme.dashLengthDp)
            putInt(C.DASHED_BORDER_GAP_LENGTH, previewTheme.dashGapDp)
            putFloat(C.DASHED_BORDER_STROKE_WIDTH_DP, previewTheme.dashedStrokeWidthDp)
            putInt(C.MODULE_CORNER_RADIUS, previewTheme.moduleCornerRadiusDp)
            putInt(C.OUTPUT_CORNER_RADIUS, previewTheme.outputCornerRadiusDp)
            putInt(C.HEADER_CORNER_RADIUS, previewTheme.headerCornerRadiusDp)
            putInt(C.BODY_TEXT_SIZE, previewTheme.moduleBodyTextSizeSp)
            putInt(C.OUTPUT_HEADER_TEXT_SIZE, previewTheme.outputHeaderTextSizeSp)
            putBoolean(C.CYBERDECK_MODE, previewTheme.cyberdeckMode)
            putBoolean(C.CRT_FILTER, previewTheme.crtFilter)
        }
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.sendAppPrivateCommand(previewInput, RetuiKeyboardService.ACTION_APPLY_THEME, data)
    }

    private fun sendRefreshSettings() {
        if (!::previewInput.isInitialized) return
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.sendAppPrivateCommand(previewInput, RetuiKeyboardService.ACTION_REFRESH_SETTINGS, Bundle.EMPTY)
    }

    private fun applySystemInsets(insets: WindowInsets) {
        topInsetPx = systemTopInset(insets)
        bottomInsetPx = systemBottomInset(insets)
        imeInsetPx = imeBottomInset(insets)
        updateSurfaceMargins()
    }

    private fun systemTopInset(insets: WindowInsets): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
        } else {
            max(legacySystemWindowInsetTop(insets), legacyDisplayCutoutInsetTop(insets))
        }
    }

    private fun systemBottomInset(insets: WindowInsets): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets.getInsets(WindowInsets.Type.systemBars()).bottom
        } else {
            legacySystemWindowInsetBottom(insets)
        }
    }

    @Suppress("DEPRECATION")
    private fun legacySystemWindowInsetTop(insets: WindowInsets): Int = insets.systemWindowInsetTop

    private fun legacyDisplayCutoutInsetTop(insets: WindowInsets): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) insets.displayCutout?.safeInsetTop ?: 0 else 0

    @Suppress("DEPRECATION")
    private fun legacySystemWindowInsetBottom(insets: WindowInsets): Int = insets.systemWindowInsetBottom

    private fun imeBottomInset(insets: WindowInsets): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets.getInsets(WindowInsets.Type.ime()).bottom
        } else {
            0
        }
    }

    private fun updateSurfaceMargins() {
        if (::settingsFrame.isInitialized) {
            val params = settingsFrame.layoutParams as? FrameLayout.LayoutParams
            if (params != null) {
                val dockHeight = if (::previewDock.isInitialized && previewDock.visibility == View.GONE) {
                    0
                } else if (::previewDock.isInitialized && previewDock.measuredHeight > 0) {
                    previewDock.measuredHeight
                } else {
                    dp(78)
                }
                val topMargin = dp(22) + topInsetPx
                val rootHeight = (settingsFrame.parent as? View)?.height ?: resources.displayMetrics.heightPixels
                val fullBottomMargin = dockHeight + imeInsetPx + dp(4)
                val reservesDock = rootHeight - topMargin - fullBottomMargin >= dp(220)
                params.setMargins(
                    dp(22),
                    topMargin,
                    dp(22),
                    if (reservesDock) fullBottomMargin else imeInsetPx + dp(4)
                )
                settingsFrame.layoutParams = params
            }
        }
        if (::previewDock.isInitialized) {
            previewDock.setPadding(dp(22), dp(2), dp(22), dp(4) + bottomInsetPx)
            previewDock.translationY = -imeInsetPx.toFloat()
        }
    }

    private fun buttonDrawable(primary: Boolean): Drawable {
        val normalFill = if (primary) blendColor(theme.actionBg, settingsAccentColor, 0.12f) else theme.actionBg
        val pressedFill = blendColor(normalFill, Color.WHITE, 0.14f)
        val normal = panelDrawable(
            fill = normalFill,
            stroke = if (primary) settingsAccentColor else theme.border,
            strokeDp = if (primary) 1.5f else 1f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = if (primary) RetuiVisualContract.FRAME_ROLE_BUTTON_PRIMARY else RetuiVisualContract.FRAME_ROLE_BUTTON
        )
        val pressed = panelDrawable(
            fill = pressedFill,
            stroke = settingsAccentColor,
            strokeDp = 1.5f,
            radiusDp = theme.moduleCornerRadiusDp,
            notch = false,
            role = RetuiVisualContract.FRAME_ROLE_BUTTON_PRESSED
        )
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    private fun styleSlider(view: SeekBar) {
        val layers = view.progressDrawable?.mutate() as? LayerDrawable
        if (layers != null) {
            val trackFallback = layers.findDrawableByLayerId(android.R.id.background)
            val progressFallback = layers.findDrawableByLayerId(android.R.id.progress)
            layers.setDrawableByLayerId(
                android.R.id.background,
                frameRenderer.drawable(
                    RetuiVisualContract.FRAME_ROLE_SLIDER_TRACK,
                    withAlpha(theme.inputBg, 180),
                    trackFallback
                )
            )
            layers.setDrawableByLayerId(
                android.R.id.progress,
                ClipDrawable(
                    frameRenderer.drawable(
                        RetuiVisualContract.FRAME_ROLE_SLIDER_PROGRESS,
                        settingsAccentColor,
                        progressFallback
                    ),
                    Gravity.START,
                    ClipDrawable.HORIZONTAL
                )
            )
            view.progressDrawable = layers
        }
        view.thumb = frameRenderer.drawable(
            RetuiVisualContract.FRAME_ROLE_SLIDER_THUMB,
            settingsAccentColor,
            view.thumb,
            intrinsicDp = 24f
        )
        view.splitTrack = false
    }

    private fun panelDrawable(
        fill: Int,
        stroke: Int,
        strokeDp: Float,
        notch: Boolean,
        radiusDp: Int = theme.moduleCornerRadiusDp,
        frameFill: Int = fill,
        role: String = RetuiVisualContract.FRAME_ROLE_SETTINGS
    ): Drawable {
        val strokeWidthPx = when {
            theme.cyberdeckMode -> max(1, dpFloat(strokeDp).roundToInt())
            Color.alpha(stroke) == 0 -> 0
            theme.dashedBorders -> max(
                1,
                dpFloat(clampStrokeWidth(theme.dashedStrokeWidthDp * (strokeDp / 1.5f))).roundToInt()
            )
            else -> 0
        }
        val fallback = KeyboardTerminalBorderDrawable(
            fillColor = fill,
            borderColor = stroke,
            strokeWidthPx = strokeWidthPx,
            radiusPx = if (theme.cyberdeckMode) 0f else dpFloat(radiusDp.coerceIn(0, 48).toFloat()),
            dashed = theme.dashedBorders && !theme.cyberdeckMode,
            dashLengthPx = dpFloat(theme.dashLengthDp.coerceAtLeast(0).toFloat()),
            dashGapPx = dpFloat(theme.dashGapDp.coerceAtLeast(0).toFloat()),
            cyberdeck = theme.cyberdeckMode,
            cyberdeckNotch = notch
        )
        return frameRenderer.drawable(role, frameFill, fallback)
    }

    private fun tabDrawable(fill: Int): Drawable {
        val fallback = if (theme.cyberdeckMode) {
            KeyboardTerminalBorderDrawable(
                fillColor = fill,
                borderColor = theme.headerTabBorder,
                strokeWidthPx = max(1, dpFloat(1.2f).roundToInt()),
                radiusPx = 0f,
                dashed = false,
                dashLengthPx = 0f,
                dashGapPx = 0f,
                cyberdeck = true,
                cyberdeckNotch = true
            )
        } else GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = dpFloat(theme.headerCornerRadiusDp.coerceIn(0, 48).toFloat())
            if (theme.dashedBorders && Color.alpha(theme.headerTabBorder) > 0) {
                val stroke = max(1, dpFloat(clampStrokeWidth(theme.dashedStrokeWidthDp)).roundToInt())
                val dashLength = dpFloat(theme.dashLengthDp.coerceAtLeast(0).toFloat())
                val dashGap = dpFloat(theme.dashGapDp.coerceAtLeast(0).toFloat())
                if (dashLength > 0f && dashGap > 0f) {
                    setStroke(stroke, theme.headerTabBorder, dashLength, dashGap)
                } else {
                    setStroke(stroke, theme.headerTabBorder)
                }
            } else {
                setStroke(0, Color.TRANSPARENT)
            }
        }
        return frameRenderer.drawable(RetuiVisualContract.FRAME_ROLE_HEADER, fill, fallback)
    }

    private fun bindPanelCutouts(panel: View?, vararg cutoutViews: View?) {
        val border = panel ?: return
        val background = border.background
        val drawable = when (background) {
            is KeyboardTerminalBorderDrawable -> background
            is LauncherFrameRenderer.RoleFrameDrawable -> background.fallback as? KeyboardTerminalBorderDrawable
            else -> null
        } ?: return
        val views = cutoutViews.filterNotNull()
        if (views.isEmpty()) {
            drawable.setCutouts(emptyList(), emptyList())
            return
        }
        val runnable = CutoutRunnable(border, drawable, views)
        border.post(runnable)
        for (view in views) {
            view.post(runnable)
        }
    }

    private inner class CutoutRunnable(
        private val panel: View,
        private val drawable: KeyboardTerminalBorderDrawable,
        private val cutoutViews: List<View>
    ) : Runnable {
        override fun run() {
            if (panel.width <= 0 || panel.height <= 0) return
            val panelLocation = IntArray(2)
            panel.getLocationOnScreen(panelLocation)
            val gutter = dp(6)
            val overlapSlop = dp(12)
            val cutoutHeight = max(drawable.strokeWidthPx * 4, dp(10)).toFloat()
            val topOut = ArrayList<RectF>()
            val bottomOut = ArrayList<RectF>()

            for (view in cutoutViews) {
                if (view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) continue
                val childLocation = IntArray(2)
                view.getLocationOnScreen(childLocation)
                val relativeTop = childLocation[1] - panelLocation[1]
                val relativeBottom = relativeTop + view.height
                val left = childLocation[0] - panelLocation[0] - gutter
                val right = childLocation[0] - panelLocation[0] + view.width + gutter
                val cutout = RectF(
                    max(0, left).toFloat(),
                    0f,
                    min(panel.width, right).toFloat(),
                    cutoutHeight
                )
                if (relativeBottom >= -overlapSlop && relativeTop <= overlapSlop) {
                    topOut.add(cutout)
                } else if (relativeTop <= panel.height + overlapSlop && relativeBottom >= panel.height - overlapSlop) {
                    bottomOut.add(RectF(cutout.left, 0f, cutout.right, cutoutHeight))
                }
            }
            drawable.setCutouts(topOut, bottomOut)
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(
            alpha.coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density + 0.5f).toInt()
    }

    private fun dpFloat(value: Float): Float {
        return value * resources.displayMetrics.density
    }

    private fun loadSettingsTheme(intent: Intent?): SettingsTheme {
        var next = activeSettingsTheme()
        intent?.extras?.let { extras ->
            val launcherTheme = applyThemeBundle(
                readSettingsThemeSnapshot(KeyboardPrefs.KEY_THEME_LAUNCHER_PREFIX, SettingsTheme.DEFAULT),
                extras
            )
            if (launcherTheme != readSettingsThemeSnapshot(KeyboardPrefs.KEY_THEME_LAUNCHER_PREFIX, SettingsTheme.DEFAULT)) {
                saveLauncherTheme(launcherTheme)
            }
            if (!prefs.getBoolean(KeyboardPrefs.KEY_THEME_COLORS_OVERRIDDEN, false)) {
                next = launcherTheme
            }
        }
        return deriveSettingsTheme(next)
    }

    private fun activeSettingsTheme(): SettingsTheme {
        return when {
            prefs.getBoolean(KeyboardPrefs.KEY_THEME_COLORS_OVERRIDDEN, false) ->
                readSettingsThemeSnapshot(THEME_OVERRIDE_PREFIX, SettingsTheme.DEFAULT)
            prefs.getBoolean(KeyboardPrefs.KEY_THEME_LAUNCHER_AVAILABLE, false) ->
                readSettingsThemeSnapshot(KeyboardPrefs.KEY_THEME_LAUNCHER_PREFIX, SettingsTheme.DEFAULT)
            else -> SettingsTheme.DEFAULT
        }
    }

    private fun applyThemeBundle(base: SettingsTheme, bundle: Bundle): SettingsTheme {
        val C = RetuiVisualContract
        return base.copy(
            bg = C.color(bundle, base.bg, C.BG),
            text = C.color(bundle, base.text, C.TEXT, C.PANEL_TEXT),
            border = C.color(bundle, base.border, C.BORDER),
            panelBg = C.color(bundle, base.panelBg, C.TERMINAL_BG, C.PANEL_BG),
            headerBg = C.color(bundle, base.headerBg, C.HEADER_BG),
            headerTabBorder = C.color(
                bundle,
                C.color(bundle, base.headerTabBorder, C.PANEL_BORDER, C.BORDER),
                "terminal_header_border_color",
                "terminal_header_tab_border_color",
                "header_tab_border_color"
            ),
            headerText = C.color(bundle, base.headerText, C.HEADER_TEXT, C.PANEL_TEXT),
            inputBg = C.color(bundle, base.inputBg, C.BUTTON_BG, C.INPUT_BG),
            inputText = C.color(bundle, base.inputText, C.BUTTON_TEXT, C.INPUT_TEXT, C.PANEL_TEXT),
            specialKeyBg = C.color(
                bundle,
                base.specialKeyBg,
                "keyboard_special_key_bg",
                "keyboard_special_key_background",
                "special_key_bg_color",
                "special_key_background_color"
            ),
            specialKeyText = C.color(
                bundle,
                base.specialKeyText,
                "keyboard_special_key_text",
                "keyboard_special_key_text_color",
                "special_key_text_color"
            ),
            outputBg = C.color(bundle, base.outputBg, C.OUTPUT_BG),
            outputBorder = C.color(bundle, base.outputBorder, C.OUTPUT_BORDER, C.BORDER),
            dashedBorders = C.boolean(bundle, base.dashedBorders, C.DASHED_BORDERS),
            dashLengthDp = C.int(bundle, base.dashLengthDp, C.DASHED_BORDER_DASH_LENGTH, "dash_length", "terminal_dash_length").coerceIn(0, 48),
            dashGapDp = C.int(bundle, base.dashGapDp, C.DASHED_BORDER_GAP_LENGTH, "dash_gap", "terminal_dash_gap").coerceIn(0, 48),
            dashedStrokeWidthDp = C.float(
                bundle,
                base.dashedStrokeWidthDp,
                C.DASHED_BORDER_STROKE_WIDTH_DP,
                "dashed_border_stroke_width",
                "dash_stroke_width"
            ).let { if (it.isFinite()) it.coerceIn(0.5f, 8f) else base.dashedStrokeWidthDp },
            moduleCornerRadiusDp = C.int(bundle, base.moduleCornerRadiusDp, C.MODULE_CORNER_RADIUS, "corner_radius", "corner_radius_dp").coerceIn(0, 48),
            outputCornerRadiusDp = C.int(bundle, base.outputCornerRadiusDp, C.OUTPUT_CORNER_RADIUS, "terminal_corner_radius").coerceIn(0, 48),
            headerCornerRadiusDp = C.int(bundle, base.headerCornerRadiusDp, C.HEADER_CORNER_RADIUS, "terminal_header_corner_radius").coerceIn(0, 48),
            moduleBodyTextSizeSp = C.int(bundle, base.moduleBodyTextSizeSp, C.BODY_TEXT_SIZE, "output_font_size").coerceIn(8, 32),
            outputHeaderTextSizeSp = C.int(bundle, base.outputHeaderTextSizeSp, C.OUTPUT_HEADER_TEXT_SIZE, C.HEADER_TEXT_SIZE, "header_font_size").coerceIn(8, 32),
            cyberdeckMode = C.boolean(bundle, base.cyberdeckMode, C.CYBERDECK_MODE),
            crtFilter = C.boolean(bundle, base.crtFilter, C.CRT_FILTER)
        )
    }

    private fun deriveSettingsTheme(base: SettingsTheme): SettingsTheme {
        val outputBg = if (base.outputBg != 0) base.outputBg else blendColor(base.panelBg, Color.BLACK, 0.10f)
        val outputBorder = if (base.outputBorder != 0) base.outputBorder else base.border
        val inputBg = if (base.inputBg != 0) base.inputBg else blendColor(base.panelBg, Color.BLACK, 0.16f)
        val inputText = if (base.inputText != 0) base.inputText else base.text
        val specialKeyBg = if (base.specialKeyBg != 0) base.specialKeyBg else base.border
        val specialKeyText = if (base.specialKeyText != 0) base.specialKeyText else Color.WHITE
        return base.copy(
            outputBg = outputBg,
            outputBorder = outputBorder,
            inputBg = inputBg,
            specialKeyBg = specialKeyBg,
            specialKeyText = specialKeyText,
            inputBorder = outputBorder,
            rowBg = blendColor(outputBg, Color.BLACK, 0.08f),
            actionBg = blendColor(inputBg, Color.WHITE, 0.06f),
            accent = inputText,
            dim = blendColor(inputText, base.bg, 0.42f),
            dashLengthDp = base.dashLengthDp.coerceIn(0, 48),
            dashGapDp = base.dashGapDp.coerceIn(0, 48),
            dashedStrokeWidthDp = clampStrokeWidth(base.dashedStrokeWidthDp),
            moduleCornerRadiusDp = base.moduleCornerRadiusDp.coerceIn(0, 48),
            outputCornerRadiusDp = base.outputCornerRadiusDp.coerceIn(0, 48),
            headerCornerRadiusDp = base.headerCornerRadiusDp.coerceIn(0, 48),
            moduleBodyTextSizeSp = clampTextSize(base.moduleBodyTextSizeSp),
            outputHeaderTextSizeSp = clampTextSize(base.outputHeaderTextSizeSp)
        )
    }

    private fun contrastingTextColor(background: Int): Int {
        val brightness = (Color.red(background) * 299) +
            (Color.green(background) * 587) +
            (Color.blue(background) * 114)
        return if (brightness >= 128_000) Color.BLACK else Color.WHITE
    }

    private val settingsTextColor: Int
        get() = contrastingTextColor(theme.panelBg)

    private val settingsHeaderTextColor: Int
        get() = contrastingTextColor(theme.headerBg)

    private val settingsInputTextColor: Int
        get() = contrastingTextColor(theme.inputBg)

    private val settingsDimColor: Int
        get() = blendColor(settingsTextColor, theme.panelBg, 0.42f)

    private val settingsAccentColor: Int
        get() = settingsTextColor

    private fun readSettingsThemeSnapshot(prefix: String, fallback: SettingsTheme): SettingsTheme {
        return fallback.copy(
            bg = prefs.getInt(prefix + "bg", fallback.bg),
            text = prefs.getInt(prefix + "text", fallback.text),
            border = prefs.getInt(prefix + "border", fallback.border),
            panelBg = prefs.getInt(prefix + "panelBg", fallback.panelBg),
            headerBg = prefs.getInt(prefix + "headerBg", fallback.headerBg),
            headerTabBorder = prefs.getInt(prefix + "headerTabBorder", fallback.headerTabBorder),
            headerText = prefs.getInt(prefix + "headerText", fallback.headerText),
            inputBg = prefs.getInt(prefix + "keyBg", fallback.inputBg),
            inputText = prefs.getInt(prefix + "keyText", fallback.inputText),
            specialKeyBg = prefs.getInt(prefix + "specialKeyBg", fallback.specialKeyBg),
            specialKeyText = prefs.getInt(prefix + "specialKeyText", fallback.specialKeyText),
            outputBg = prefs.getInt(prefix + "outputBg", fallback.outputBg),
            outputBorder = prefs.getInt(prefix + "outputBorder", fallback.outputBorder),
            dashedBorders = prefs.getBoolean(prefix + "dashedBorders", fallback.dashedBorders),
            dashLengthDp = prefs.getInt(prefix + "dashLengthDp", fallback.dashLengthDp),
            dashGapDp = prefs.getInt(prefix + "dashGapDp", fallback.dashGapDp),
            dashedStrokeWidthDp = prefs.getFloat(prefix + "dashedStrokeWidthDp", fallback.dashedStrokeWidthDp),
            moduleCornerRadiusDp = prefs.getInt(prefix + "moduleCornerRadiusDp", fallback.moduleCornerRadiusDp),
            outputCornerRadiusDp = prefs.getInt(prefix + "outputCornerRadiusDp", fallback.outputCornerRadiusDp),
            headerCornerRadiusDp = prefs.getInt(prefix + "headerCornerRadiusDp", fallback.headerCornerRadiusDp),
            moduleBodyTextSizeSp = prefs.getInt(prefix + "moduleBodyTextSizeSp", fallback.moduleBodyTextSizeSp),
            outputHeaderTextSizeSp = prefs.getInt(prefix + "outputHeaderTextSizeSp", fallback.outputHeaderTextSizeSp),
            cyberdeckMode = prefs.getBoolean(prefix + "cyberdeckMode", fallback.cyberdeckMode),
            crtFilter = prefs.getBoolean(prefix + "crtFilter", fallback.crtFilter)
        )
    }

    private fun saveSettingsTheme(next: SettingsTheme, overrideColors: Boolean) {
        saveSettingsThemeSnapshot(next, THEME_OVERRIDE_PREFIX, overrideColors)
    }

    private fun saveLauncherTheme(next: SettingsTheme) {
        saveSettingsThemeSnapshot(next, KeyboardPrefs.KEY_THEME_LAUNCHER_PREFIX, overrideColors = false)
    }

    private fun saveSettingsThemeSnapshot(next: SettingsTheme, prefix: String, overrideColors: Boolean) {
        val editor = prefs.edit()
            .putInt(prefix + "bg", next.bg)
            .putInt(prefix + "text", next.text)
            .putInt(prefix + "border", next.border)
            .putInt(prefix + "panelBg", next.panelBg)
            .putInt(prefix + "headerBg", next.headerBg)
            .putInt(prefix + "headerTabBorder", next.headerTabBorder)
            .putInt(prefix + "headerText", next.headerText)
            .putInt(prefix + "keyBg", next.inputBg)
            .putInt(prefix + "keyText", next.inputText)
            .putInt(prefix + "specialKeyBg", next.specialKeyBg)
            .putInt(prefix + "specialKeyText", next.specialKeyText)
            .putInt(prefix + "outputBg", next.outputBg)
            .putInt(prefix + "outputBorder", next.outputBorder)
            .putBoolean(prefix + "dashedBorders", next.dashedBorders)
            .putInt(prefix + "dashLengthDp", next.dashLengthDp)
            .putInt(prefix + "dashGapDp", next.dashGapDp)
            .putFloat(prefix + "dashedStrokeWidthDp", next.dashedStrokeWidthDp)
            .putInt(prefix + "moduleCornerRadiusDp", next.moduleCornerRadiusDp)
            .putInt(prefix + "outputCornerRadiusDp", next.outputCornerRadiusDp)
            .putInt(prefix + "headerCornerRadiusDp", next.headerCornerRadiusDp)
            .putInt(prefix + "moduleBodyTextSizeSp", next.moduleBodyTextSizeSp)
            .putInt(prefix + "outputHeaderTextSizeSp", next.outputHeaderTextSizeSp)
            .putBoolean(prefix + "cyberdeckMode", next.cyberdeckMode)
            .putBoolean(prefix + "crtFilter", next.crtFilter)
        if (overrideColors) {
            editor.putBoolean(KeyboardPrefs.KEY_THEME_COLORS_OVERRIDDEN, true)
        }
        if (prefix == KeyboardPrefs.KEY_THEME_LAUNCHER_PREFIX) {
            editor
                .putBoolean(KeyboardPrefs.KEY_THEME_LAUNCHER_AVAILABLE, true)
                .putLong(KeyboardPrefs.KEY_THEME_LAUNCHER_UPDATED_AT, System.currentTimeMillis())
        }
        editor.apply()
    }

    private fun blendColor(from: Int, to: Int, amount: Float): Int {
        val clamped = amount.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * clamped).roundToInt()
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * clamped).roundToInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * clamped).roundToInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * clamped).roundToInt()
        return Color.argb(a, r, g, b)
    }

    private fun clampStrokeWidth(width: Float): Float {
        if (width.isNaN() || width.isInfinite()) return 1.5f
        return width.coerceIn(0.5f, 8f)
    }

    private fun clampTextSize(size: Int): Int {
        return size.coerceIn(8, 32)
    }

    private fun colorBindings(): List<ColorBinding> {
        return listOf(
            ColorBinding(
                label = "Keyboard background",
                summary = "Color behind the entire keyboard.",
                get = { it.bg },
                set = { state, color -> state.copy(bg = color) }
            ),
            ColorBinding(
                label = "Shared border",
                summary = "Outline color shared by keys and panels.",
                get = { it.border },
                set = { state, color -> state.copy(border = color) }
            ),
            ColorBinding(
                label = "Panel background",
                summary = "Background behind key rows and utility panels.",
                get = { it.panelBg },
                set = { state, color -> state.copy(panelBg = color) }
            ),
            ColorBinding(
                label = "Header background",
                summary = "Background used by keyboard headers and tabs.",
                get = { it.headerBg },
                set = { state, color -> state.copy(headerBg = color) }
            ),
            ColorBinding(
                label = "Header border",
                summary = "Outline used by keyboard headers and tabs.",
                get = { it.headerTabBorder },
                set = { state, color -> state.copy(headerTabBorder = color) }
            ),
            ColorBinding(
                label = "Header text",
                summary = "Text used in keyboard headers and status labels.",
                get = { it.headerText },
                set = { state, color -> state.copy(headerText = color) }
            ),
            ColorBinding(
                label = "Key background",
                summary = "Background used by normal typing keys.",
                get = { it.inputBg },
                set = { state, color -> state.copy(inputBg = color) }
            ),
            ColorBinding(
                label = "Key text",
                summary = "Text and icons used by normal typing keys.",
                get = { it.inputText },
                set = { state, color -> state.copy(inputText = color) }
            ),
            ColorBinding(
                label = "Special key background",
                summary = "Background for Shift, Enter, Backspace, and utility keys.",
                get = { it.specialKeyBg },
                set = { state, color -> state.copy(specialKeyBg = color) }
            ),
            ColorBinding(
                label = "Special key text",
                summary = "Text and icons used by special keys.",
                get = { it.specialKeyText },
                set = { state, color -> state.copy(specialKeyText = color) }
            ),
            ColorBinding(
                label = "Output background",
                summary = "Background used by suggestions, emoji, and clipboard output.",
                get = { it.outputBg },
                set = { state, color -> state.copy(outputBg = color) }
            ),
            ColorBinding(
                label = "Output border",
                summary = "Outline used by suggestions, emoji, and clipboard output.",
                get = { it.outputBorder },
                set = { state, color -> state.copy(outputBorder = color) }
            )
        )
    }

    private fun colorChannel(color: Int, channel: Char): Int {
        return when (channel) {
            'A' -> Color.alpha(color)
            'R' -> Color.red(color)
            'G' -> Color.green(color)
            else -> Color.blue(color)
        }
    }

    private fun replaceColorChannel(color: Int, channel: Char, value: Int): Int {
        val clamped = value.coerceIn(0, 255)
        return Color.argb(
            if (channel == 'A') clamped else Color.alpha(color),
            if (channel == 'R') clamped else Color.red(color),
            if (channel == 'G') clamped else Color.green(color),
            if (channel == 'B') clamped else Color.blue(color)
        )
    }

    private fun colorHex(color: Int): String {
        return String.format(Locale.US, "#%08X", color)
    }

    private data class ColorBinding(
        val label: String,
        val summary: String,
        val get: (SettingsTheme) -> Int,
        val set: (SettingsTheme, Int) -> SettingsTheme
    )

    private data class SettingsTheme(
        val bg: Int = Color.rgb(2, 6, 4),
        val text: Int = Color.rgb(187, 225, 136),
        val border: Int = Color.rgb(142, 184, 83),
        val panelBg: Int = Color.rgb(13, 23, 20),
        val headerBg: Int = Color.rgb(21, 34, 24),
        val headerTabBorder: Int = Color.rgb(142, 184, 83),
        val headerText: Int = Color.rgb(187, 225, 136),
        val inputBg: Int = Color.rgb(3, 12, 8),
        val inputText: Int = Color.rgb(113, 255, 171),
        val specialKeyBg: Int = 0,
        val specialKeyText: Int = Color.WHITE,
        val inputBorder: Int = Color.rgb(142, 184, 83),
        val outputBg: Int = 0,
        val outputBorder: Int = 0,
        val rowBg: Int = Color.rgb(9, 22, 15),
        val actionBg: Int = Color.rgb(7, 30, 17),
        val accent: Int = Color.rgb(113, 255, 171),
        val dim: Int = Color.rgb(117, 164, 91),
        val dashedBorders: Boolean = true,
        val dashLengthDp: Int = 12,
        val dashGapDp: Int = 4,
        val dashedStrokeWidthDp: Float = 1.5f,
        val moduleCornerRadiusDp: Int = 0,
        val outputCornerRadiusDp: Int = 0,
        val headerCornerRadiusDp: Int = 0,
        val moduleBodyTextSizeSp: Int = 14,
        val outputHeaderTextSizeSp: Int = 14,
        val cyberdeckMode: Boolean = false,
        val crtFilter: Boolean = false
    ) {
        companion object {
            val DEFAULT = SettingsTheme()
        }
    }

    private abstract class TranslucentDrawable : Drawable() {
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class ColorSwatchDrawable(
        private val color: Int,
        private val borderColor: Int
    ) : TranslucentDrawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas) {
            val bounds = bounds
            if (bounds.isEmpty) return
            val cell = max(6, bounds.height() / 3)
            var y = bounds.top
            var row = 0
            while (y < bounds.bottom) {
                var x = bounds.left
                var column = 0
                while (x < bounds.right) {
                    paint.style = Paint.Style.FILL
                    paint.color = if ((row + column) % 2 == 0) Color.rgb(54, 62, 58) else Color.rgb(12, 16, 14)
                    canvas.drawRect(
                        x.toFloat(),
                        y.toFloat(),
                        min(x + cell, bounds.right).toFloat(),
                        min(y + cell, bounds.bottom).toFloat(),
                        paint
                    )
                    x += cell
                    column++
                }
                y += cell
                row++
            }

            paint.style = Paint.Style.FILL
            paint.color = color
            canvas.drawRect(bounds, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = borderColor
            canvas.drawRect(bounds, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

    }

    private class KeyboardTerminalBorderDrawable(
        private val fillColor: Int,
        private val borderColor: Int,
        val strokeWidthPx: Int,
        private val radiusPx: Float,
        private val dashed: Boolean,
        private val dashLengthPx: Float,
        private val dashGapPx: Float,
        private val cyberdeck: Boolean = false,
        private val cyberdeckNotch: Boolean = true
    ) : TranslucentDrawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = borderColor
            strokeWidth = strokeWidthPx.toFloat()
            strokeJoin = Paint.Join.MITER
            if (dashed && strokeWidthPx > 0 && dashLengthPx > 0f && dashGapPx > 0f) {
                pathEffect = DashPathEffect(
                    floatArrayOf(max(1f, dashLengthPx), max(1f, dashGapPx)),
                    0f
                )
            }
        }
        private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, strokeWidthPx / 2f)
            color = withAlphaComponent(borderColor, 95)
        }
        private val cutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val topCutouts = ArrayList<RectF>()
        private val bottomCutouts = ArrayList<RectF>()

        fun setCutouts(top: List<RectF>, bottom: List<RectF>) {
            topCutouts.clear()
            topCutouts.addAll(top)
            bottomCutouts.clear()
            bottomCutouts.addAll(bottom)
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return

            if (cyberdeck) {
                drawCyberdeck(canvas)
                return
            }

            val fillRect = RectF(b)
            canvas.drawRoundRect(fillRect, radiusPx, radiusPx, fillPaint)
            if (strokeWidthPx <= 0) return

            val inset = strokeWidthPx / 2f
            val strokeRect = RectF(
                b.left + inset,
                b.top + inset,
                b.right - inset,
                b.bottom - inset
            )
            canvas.drawRoundRect(strokeRect, radiusPx, radiusPx, strokePaint)
            drawCutouts(canvas, max(strokeWidthPx * 3f, 6f))
        }

        private fun drawCyberdeck(canvas: Canvas) {
            val b = bounds
            val width = b.width().toFloat()
            val height = b.height().toFloat()
            if (width <= 0f || height <= 0f) return

            val left = b.left.toFloat()
            val top = b.top.toFloat()
            val right = b.right.toFloat()
            val bottom = b.bottom.toFloat()
            val maxCornerCut = max(20f, strokeWidthPx * 8f)
            val maxNotchDepth = max(12f, strokeWidthPx * 6f)
            val cornerCut = min(min(max(8f, height * 0.34f), width * 0.18f), maxCornerCut)
            val notchDepth = min(min(max(8f, height * 0.22f), width * 0.16f), maxNotchDepth)
            val notchHalfHeight = min(max(1.5f, height * 0.04f), 4f)
            val notchCenter = top + height * 0.52f

            val path = Path()
            path.moveTo(left, top)
            path.lineTo(right, top)
            path.lineTo(right, bottom - cornerCut)
            path.lineTo(right - cornerCut, bottom)
            path.lineTo(left, bottom)
            if (cyberdeckNotch) {
                path.lineTo(left, notchCenter + notchHalfHeight)
                path.lineTo(left + notchDepth, notchCenter + notchHalfHeight)
                path.lineTo(left + notchDepth, notchCenter - notchHalfHeight)
                path.lineTo(left, notchCenter - notchHalfHeight)
            }
            path.close()

            canvas.drawPath(path, fillPaint)
            if (strokeWidthPx > 0) {
                canvas.drawPath(path, strokePaint)
                drawCyberdeckDetails(canvas, left, top, right, bottom, width, height, cornerCut, if (cyberdeckNotch) notchDepth else 0f)
            }
            drawCutouts(canvas, max(strokeWidthPx * 4f, 10f))
        }

        private fun drawCyberdeckDetails(
            canvas: Canvas,
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            width: Float,
            height: Float,
            cornerCut: Float,
            notchDepth: Float
        ) {
            if (width < 56f || height < 44f) return
            val inset = max(3f, strokeWidthPx * 2.2f)
            val topRailY = top + inset
            val bottomRailY = bottom - inset
            val leftRailStart = left + notchDepth + inset
            val leftRailEnd = min(right - cornerCut - inset, left + width * 0.42f)
            if (leftRailEnd > leftRailStart + 8f) {
                canvas.drawLine(leftRailStart, topRailY, leftRailEnd, topRailY, detailPaint)
            }

            val rightRailStart = max(left + width * 0.68f, right - cornerCut - width * 0.18f)
            val rightRailEnd = right - inset
            if (rightRailEnd > rightRailStart + 8f) {
                canvas.drawLine(rightRailStart, topRailY, rightRailEnd, topRailY, detailPaint)
            }

            if (height >= 34f) {
                val verticalX = right - inset
                canvas.drawLine(verticalX, top + height * 0.18f, verticalX, bottom - cornerCut - inset, detailPaint)
                canvas.drawLine(left + inset, bottomRailY, left + min(width * 0.22f, 76f), bottomRailY, detailPaint)
            }
        }

        private fun drawCutouts(canvas: Canvas, cutoutHeight: Float) {
            val b = bounds
            if (topCutouts.isEmpty() && bottomCutouts.isEmpty()) return

            for (cutout in topCutouts) {
                canvas.drawRect(
                    b.left + cutout.left,
                    b.top.toFloat(),
                    b.left + cutout.right,
                    b.top + cutoutHeight,
                    cutoutPaint
                )
            }
            for (cutout in bottomCutouts) {
                canvas.drawRect(
                    b.left + cutout.left,
                    b.bottom - cutoutHeight,
                    b.left + cutout.right,
                    b.bottom.toFloat(),
                    cutoutPaint
                )
            }
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint.alpha = alpha
            detailPaint.alpha = alpha
            cutoutPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            strokePaint.colorFilter = colorFilter
            detailPaint.colorFilter = colorFilter
            cutoutPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        companion object {
            private fun withAlphaComponent(color: Int, alpha: Int): Int {
                return Color.argb(
                    alpha.coerceIn(0, 255),
                    Color.red(color),
                    Color.green(color),
                    Color.blue(color)
                )
            }
        }
    }

    private class TerminalCrtOverlayDrawable(
        density: Float,
        accentColor: Int
    ) : TranslucentDrawable() {
        private val patternPaint = Paint()
        private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            val width = max(4f, density * 4f).roundToInt()
            val height = max(3f, density * 3f).roundToInt()
            val tile = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val tileCanvas = Canvas(tile)
            tileCanvas.drawColor(Color.argb(10, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            tileCanvas.drawRect(0f, 0f, width.toFloat(), max(1f, density), Paint().apply { color = Color.argb(38, 0, 0, 0) })
            tileCanvas.drawRect(0f, max(1f, density), width.toFloat(), max(1f, density * 1.5f), Paint().apply { color = Color.argb(8, 255, 255, 255) })
            tileCanvas.drawRect(0f, 0f, 1f, height.toFloat(), Paint().apply { color = Color.argb(16, 0, 0, 0) })
            patternPaint.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            vignettePaint.style = Paint.Style.FILL
        }

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            if (bounds.isEmpty) {
                vignettePaint.shader = null
                return
            }
            vignettePaint.shader = RadialGradient(
                bounds.exactCenterX(),
                bounds.exactCenterY(),
                max(bounds.width(), bounds.height()) * 0.72f,
                intArrayOf(Color.TRANSPARENT, Color.argb(110, 0, 0, 0)),
                floatArrayOf(0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            canvas.drawRect(b, patternPaint)
            canvas.drawRect(b, vignettePaint)
        }

        override fun setAlpha(alpha: Int) {
            patternPaint.alpha = alpha
            vignettePaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            patternPaint.colorFilter = colorFilter
            vignettePaint.colorFilter = colorFilter
            invalidateSelf()
        }

    }

    companion object {
        private const val BAR_SEGMENTS = 16
        private const val CONTROL_REPEAT_INITIAL_DELAY_MS = 260L
        private const val CONTROL_REPEAT_INTERVAL_MS = 55L
        private const val GLIDE_TRAINING_INDEX_KEY = "typing.glideTraining.v4.index"
        private const val THEME_OVERRIDE_PREFIX = "theme."
        private const val TEXT_SMALL_SP = 11f
        private const val TEXT_MEDIUM_SP = 12f
        private const val TEXT_LARGE_SP = 15f
        private const val STATE_SETUP_PAGE = "setupPage"
        private const val SETUP_PAGES = 3
        private const val RELEASES_URL = "https://github.com/DvilSpawn/Re-TUI-Keys/releases"
        private const val LICENSES_ASSET_DIR = "licenses"
        private const val PRIVACY_ASSET = "PRIVACY.md"
        private const val VOICE_PACKS_URL = "https://github.com/DvilSpawn/Re-TUI-Keys/blob/main/VOICE_PACKS.md"
        private const val LANGUAGE_PACKS_URL = "https://github.com/DvilSpawn/Re-TUI-Keys/blob/main/LANGUAGE_PACKS.md"
        private val PRIMARY_ACTIONS = setOf("APPLY", "SAVE", "DONE", "CONFIRM", "COMMIT")

        private val SURFACE_BG = Color.rgb(2, 6, 4)
        private val PANEL_BG = Color.rgb(13, 23, 20)
        private val PANEL_DEEP_BG = Color.rgb(7, 16, 13)
        private val ROW_BG = Color.rgb(9, 22, 15)
        private val TAB_BG = Color.rgb(21, 34, 24)
        private val ACTION_BG = Color.rgb(7, 30, 17)
        private val INPUT_BG = Color.rgb(3, 12, 8)
        private val BORDER = Color.rgb(142, 184, 83)
        private val TERMINAL_TEXT = Color.rgb(187, 225, 136)
        private val TERMINAL_ACCENT = Color.rgb(113, 255, 171)
        private val TERMINAL_DIM = Color.rgb(117, 164, 91)
    }
}

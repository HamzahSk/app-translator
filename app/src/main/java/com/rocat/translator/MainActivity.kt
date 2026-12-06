package com.rocat.translator

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.rocat.translator.ui.dialogs.SettingsDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Main configuration screen and lifecycle owner for starting screen capture.
 *
 * The activity coordinates permissions, translation mode settings, and the ML Kit model
 * manager UI. Long-running OCR and translation work remains owned by [ScreenCaptureService].
 */
class MainActivity : AppCompatActivity() {

    private lateinit var config: ConfigManager
    private lateinit var i18n: I18nManager
    private lateinit var screenCaptureLauncher: ActivityResultLauncher<Intent>
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>

    private val recognizers: Map<String, TextRecognizer> by lazy {
        mapOf(
            "ja" to TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()),
            "ko" to TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()),
            "zh" to TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()),
            "hi" to TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build()),
            "en" to TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS),
        )
    }

    private val langNames = mapOf(
        "ja" to "Japanese",
        "ko" to "Korean",
        "zh" to "Chinese",
        "hi" to "Devanagari",
        "en" to "Latin/English",
    )

    private val moduleListeners = mutableSetOf<com.google.android.gms.common.moduleinstall.InstallStatusListener>()

    private val statusViews = mutableMapOf<String, TextView>()
    private lateinit var btnOverlay: MaterialButton
    private lateinit var btnAccessibility: MaterialButton
    private lateinit var btnNotification: MaterialButton
    private lateinit var fabStart: ExtendedFloatingActionButton

    // PHASE 7 FIX: Single source of truth for the Start button. The click
    // listener is registered exactly once and routes on this state, so one tap
    // always responds immediately and the "Preparing..." state is never stuck.
    private enum class StartState { IDLE, PREPARING, RUNNING, BLOCKED }

    @Volatile private var startState = StartState.IDLE

    override fun onCreate(savedInstanceState: Bundle?) {
        config = ConfigManager(this)
        i18n = I18nManager(this)
        AppCompatDelegate.setDefaultNightMode(config.appTheme)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Register launchers before lifecycle starts
        screenCaptureLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                    putExtra("resultCode", result.resultCode)
                    putExtra("data", result.data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                startState = StartState.RUNNING
                renderStartButton()
                Snackbar.make(fabStart, i18n.get("service_started"), Snackbar.LENGTH_LONG).show()
            } else {
                startState = StartState.IDLE
                renderStartButton()
                Snackbar.make(fabStart, i18n.get("screen_capture_denied"), Snackbar.LENGTH_LONG).show()
            }
        }

        notificationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { _ ->
            refreshPermissionStatuses()
        }

        btnOverlay = findViewById(R.id.btnOverlayPermission)
        btnAccessibility = findViewById(R.id.btnAccessibilityPermission)
        btnNotification = findViewById(R.id.btnNotificationPermission)
        fabStart = findViewById(R.id.fabStartService)
        localizeViews(findViewById(android.R.id.content))

        setupThemeToggle()
        setupSourceLanguageSpinner()
        setupTargetLanguageSpinner()
        setupCaptureMode()
        setupOnlineMode()
        setupSettingsButton()
        setupAIModelsManager()
        setupPermissionsAndStart()
    }

    private val serviceStopReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ScreenCaptureService.ACTION_MODE_CHANGED) {
                renderCaptureMode()
            } else if (intent?.action == "com.rocat.translator.SERVICE_STOPPED") {
                refreshPermissionStatuses()
                syncServiceState()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatuses()
        syncServiceState()
        if (statusViews.isNotEmpty()) checkModelStatuses()

        renderCaptureMode()
        val filter = android.content.IntentFilter("com.rocat.translator.SERVICE_STOPPED").apply { addAction(ScreenCaptureService.ACTION_MODE_CHANGED) }
        ContextCompat.registerReceiver(
            this,
            serviceStopReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(serviceStopReceiver)
        } catch (e: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun isServiceRunning(serviceClass: Class<*>): Boolean {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        for (service in manager.getRunningServices(Int.MAX_VALUE)) {
            if (serviceClass.name == service.service.className) {
                return true
            }
        }
        return false
    }

    // ==================== THEME ====================
    private fun setupThemeToggle() {
        val toggleGroup = findViewById<MaterialButtonToggleGroup>(R.id.themeToggleGroup)
        when (config.appTheme) {
            AppCompatDelegate.MODE_NIGHT_NO -> toggleGroup.check(R.id.btnThemeLight)
            AppCompatDelegate.MODE_NIGHT_YES -> toggleGroup.check(R.id.btnThemeDark)
            else -> toggleGroup.check(R.id.btnThemeSystem)
        }
        toggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val mode = when (checkedId) {
                    R.id.btnThemeLight -> AppCompatDelegate.MODE_NIGHT_NO
                    R.id.btnThemeDark -> AppCompatDelegate.MODE_NIGHT_YES
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
                if (config.appTheme != mode) {
                    config.appTheme = mode
                    AppCompatDelegate.setDefaultNightMode(mode)
                }
            }
        }
    }

    // ==================== LANGUAGE ====================
    private fun setupSourceLanguageSpinner() {
        val spinner = findViewById<AutoCompleteTextView>(R.id.spinnerSourceLanguage)
        val sourceCodes = listOf("auto", "ja", "ko", "zh", "hi", "en", "id", "mr", "ne")
        val sourceDisplayNames = sourceCodes.map { if (it == "auto") i18n.get("auto_detect") else java.util.Locale(it).displayLanguage }
        val adapter = LanguageChoiceAdapter(this, sourceDisplayNames)
        spinner.setAdapter(adapter)
        val idx = sourceCodes.indexOf(config.sourceLanguage)
        spinner.setText(if (idx >= 0) sourceDisplayNames[idx] else sourceDisplayNames[0], false)
        spinner.setOnItemClickListener { parent, _, position, _ ->
            val selected = sourceDisplayNames.indexOf(parent.getItemAtPosition(position).toString())
            if (selected >= 0) config.sourceLanguage = sourceCodes[selected]
        }
    }

    private fun setupTargetLanguageSpinner() {
        val spinner = findViewById<AutoCompleteTextView>(R.id.spinnerTargetLanguage)
        val codes = com.google.mlkit.nl.translate.TranslateLanguage.getAllLanguages()
        val names = codes.map { java.util.Locale(it).displayLanguage }
        val adapter = LanguageChoiceAdapter(this, names)
        spinner.setAdapter(adapter)
        val idx = codes.indexOf(config.targetLanguage)
        spinner.setText(if (idx >= 0) names[idx] else i18n.get("indonesian"), false)
        spinner.setOnItemClickListener { parent, _, position, _ ->
            val selected = names.indexOf(parent.getItemAtPosition(position).toString())
            if (selected >= 0) config.targetLanguage = codes[selected]
        }
    }

    private fun setupCaptureMode() {
        val group = findViewById<MaterialButtonToggleGroup>(R.id.captureModeGroup)
        renderCaptureMode()
        group.addOnButtonCheckedListener { _, id, checked ->
            if (checked) {
                val mode = if (id == R.id.btnManual) CaptureMode.MANUAL else CaptureMode.AUTOMATIC
                if (config.captureMode != mode) {
                    animateSettingsChange(findViewById(R.id.mainRoot))
                    config.captureMode = mode
                    sendBroadcast(Intent(ScreenCaptureService.ACTION_MODE_CHANGED).setPackage(packageName))
                    renderCaptureMode()
                }
            }
        }
        findViewById<MaterialButton>(R.id.btnSelectRegion).setOnClickListener {
            moveTaskToBack(true)
            lifecycleScope.launch {
                kotlinx.coroutines.delay(300)
                sendBroadcast(Intent(ScreenCaptureService.ACTION_SELECT_REGION).setPackage(packageName))
            }
        }
    }

    private fun renderCaptureMode() {
        val manual = config.captureMode == CaptureMode.MANUAL
        findViewById<MaterialButtonToggleGroup>(R.id.captureModeGroup).check(if (manual) R.id.btnManual else R.id.btnAutomatic)
        findViewById<TextView>(R.id.tvCaptureModeHint).text = i18n.get(if (manual) "manual_hint" else "automatic_hint")
        findViewById<MaterialButton>(R.id.btnSelectRegion).apply {
            showSetting(manual)
            isEnabled = startState == StartState.RUNNING && !TranslationControlState.paused
        }
    }

    // ==================== ONLINE MODE ====================
    private fun setupOnlineMode() {
        val modeGroup = findViewById<MaterialButtonToggleGroup>(R.id.modeToggleGroup)
        val onlineConfig = findViewById<LinearLayout>(R.id.layoutOnlineConfig)
        val modelsCard = findViewById<View>(R.id.layoutModelsCard)
        fun applyMode(mode: String) {
            val offline = mode == "offline"
            onlineConfig.visibility = if (offline) View.GONE else View.VISIBLE
            modelsCard.visibility = View.VISIBLE
            findViewById<TextView>(R.id.tvOnlineHint).text = if (offline) {
                i18n.get("offline_uses")
            } else {
                i18n.get("online_uses")
            }
        }
        when (config.translationMode) {
            "online" -> modeGroup.check(R.id.btnModeOnline)
            else -> modeGroup.check(R.id.btnModeOffline)
        }
        applyMode(config.translationMode)
        modeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                animateSettingsChange(findViewById(R.id.mainRoot))
                config.translationMode = if (checkedId == R.id.btnModeOnline) "online" else "offline"
                applyMode(config.translationMode)
                updateOnlineHint()
            }
        }

        val providerSpinner = findViewById<AutoCompleteTextView>(R.id.spinnerApiProvider)
        val apiKeyLayout = findViewById<View>(R.id.layoutApiKey)
        val baseUrlLayout = findViewById<View>(R.id.layoutApiBaseUrl)
        fun applyProviderVisibility() {
            val visible = SettingsVisibility(config.captureMode, online = true, provider = config.apiProvider).api
            apiKeyLayout.showSetting(visible)
            baseUrlLayout.showSetting(visible)
            findViewById<View>(R.id.layoutApiModel).showSetting(visible)
            apiOnlySettings?.showSetting(visible)
        }
        val providers = listOf(
            i18n.get("provider_openai"),
            i18n.get("provider_gemini"),
            i18n.get("provider_default"),
        )
        val adapter = LanguageChoiceAdapter(this, providers)
        providerSpinner.setAdapter(adapter)
        val providerIdx = when (config.apiProvider) {
            "gemini" -> 1
            "default" -> 2
            else -> 0
        }
        providerSpinner.setText(providers[providerIdx], false)
        providerSpinner.setOnItemClickListener { _, _, position, _ ->
            animateSettingsChange(findViewById(R.id.mainRoot))
            config.apiProvider = when (position) {
                1 -> "gemini"
                2 -> "default"
                else -> "openai"
            }
            updateModelSuggestions()
            findViewById<AutoCompleteTextView>(R.id.editApiModel).setText(config.apiModel, false)
            updateOnlineHint()
            applyProviderVisibility()
        }

        setupAdvancedOnline()
        bindOnlineTextField(R.id.editApiKey) { config.apiKey = it }
        bindOnlineTextField(R.id.editApiBaseUrl) { config.apiBaseUrl = it }
        bindOnlineTextField(R.id.editApiModel) { config.apiModel = it }
        updateModelSuggestions()

        updateOnlineHint()
        applyProviderVisibility()
    }

    private var apiOnlySettings: LinearLayout? = null

    private fun setupAdvancedOnline() {
        val container = findViewById<LinearLayout>(R.id.layoutOnlineConfig)
        fun dropdown(parent: LinearLayout, key: String, keys: List<String>, values: List<String>, initial: String, save: (String) -> Unit) {
            val layout = com.google.android.material.textfield.TextInputLayout(this, null, com.google.android.material.R.attr.textInputOutlinedExposedDropdownMenuStyle)
            layout.hint = i18n.get(key)
            layout.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * resources.displayMetrics.density).toInt() }
            val input = com.google.android.material.textfield.MaterialAutoCompleteTextView(layout.context)
            input.inputType = android.text.InputType.TYPE_NULL
            val labels = keys.map { i18n.get(it) }
            input.setAdapter(LanguageChoiceAdapter(this, labels))
            input.setText(labels[values.indexOf(initial).coerceAtLeast(0)], false)
            input.setOnItemClickListener { _, _, index, _ -> save(values[index]) }
            layout.addView(input)
            parent.addView(layout)
        }
        val instruction = com.google.android.material.textfield.TextInputLayout(this).apply {
            hint = i18n.get("custom_instruction")
            showSetting(SettingsVisibility(config.captureMode, online = true, customStyle = config.translationStyle == "custom").prompt)
        }
        dropdown(container, "translation_style", listOf("style_natural", "style_comic", "style_literal", "style_custom"), listOf("natural", "comic", "literal", "custom"), config.translationStyle) {
            animateSettingsChange(findViewById(R.id.mainRoot))
            config.translationStyle = it
            instruction.showSetting(it == "custom")
        }
        instruction.addView(
            TextInputEditText(instruction.context).apply {
                setText(config.customInstruction)
                doAfterTextChanged { config.customInstruction = it.toString() }
            },
        )
        container.addView(instruction)
        val api = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        apiOnlySettings = api
        container.addView(api)
        dropdown(api, "completion_format", listOf("format_auto", "format_chat", "format_gemini"), listOf("auto", "chat", "gemini"), config.completionFormat) { config.completionFormat = it }
        val advanced = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val advancedToggle = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = i18n.get("advanced_settings")
            setIconResource(R.drawable.ic_settings)
            setOnClickListener {
                animateSettingsChange(findViewById(R.id.mainRoot))
                advanced.showSetting(advanced.visibility != View.VISIBLE)
            }
        }
        api.addView(advancedToggle)
        advanced.addView(
            com.google.android.material.textfield.TextInputLayout(this).apply {
                hint = i18n.get("custom_endpoint")
                addView(
                    TextInputEditText(context).apply {
                        setText(config.apiEndpoint)
                        isSingleLine = true
                        doAfterTextChanged { config.apiEndpoint = it.toString().trim() }
                    },
                )
            },
        )
        val temperatureLabel = TextView(this).apply { text = String.format(i18n.get("temperature"), config.temperature) }
        advanced.addView(temperatureLabel)
        advanced.addView(
            com.google.android.material.slider.Slider(this).apply {
                valueFrom = 0f
                valueTo = 2f
                value = config.temperature
                layoutParams = LinearLayout.LayoutParams(-1, (48 * resources.displayMetrics.density).toInt())
                addOnChangeListener { _, value, fromUser ->
                    if (fromUser) config.temperature = value
                    temperatureLabel.text = String.format(i18n.get("temperature"), value)
                }
            },
        )
        advanced.addView(TextView(this).apply { text = i18n.get("batch_hint") })
        api.addView(advanced)
    }

    private fun bindOnlineTextField(viewId: Int, save: (String) -> Unit) {
        val edit = findViewById<android.widget.EditText>(viewId)
        edit.setText(
            when (viewId) {
                R.id.editApiKey -> config.apiKey
                R.id.editApiBaseUrl -> config.apiBaseUrl
                else -> config.apiModel
            },
        )
        edit.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = save(s?.toString()?.trim().orEmpty())
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
    }

    private fun updateModelSuggestions() {
        val models = if (config.apiProvider == "gemini") listOf("gemini-2.5-flash", "gemini-2.5-pro") else listOf("gpt-4o-mini", "gpt-4o")
        findViewById<AutoCompleteTextView>(R.id.editApiModel).apply {
            setAdapter(ArrayAdapter(this@MainActivity, R.layout.item_language, models))
            threshold = 0
        }
    }

    private fun updateOnlineHint() {
        val hint = findViewById<TextView>(R.id.tvOnlineHint)
        hint.text = if (config.translationMode == "offline") {
            i18n.get("offline_uses")
        } else if (config.apiProvider == "default") {
            i18n.get("online_uses")
        } else if (config.apiProvider == "gemini") {
            i18n.get("gemini_hint")
        } else {
            i18n.get("openai_hint")
        }
    }

    private fun setupSettingsButton() {
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        val debugItem = toolbar.menu.add(i18n.get("debug_menu"))
        debugItem.setIcon(R.drawable.ic_info)
        debugItem.icon?.setTint(com.google.android.material.color.MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorOnSurface))
        debugItem.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        debugItem.setOnMenuItemClickListener {
            startActivity(Intent(this, DebugActivity::class.java))
            true
        }
        val settingsItem = toolbar.menu.add(i18n.get("menu_settings"))
        settingsItem.setIcon(R.drawable.ic_settings)
        settingsItem.icon?.setTint(com.google.android.material.color.MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorOnSurface))
        settingsItem.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        fun openSettings() {
            val previousLanguage = config.appLanguage
            SettingsDialog(this, config).apply {
                setOnDismissListener { if (previousLanguage != config.appLanguage) recreate() }
            }.show()
        }
        settingsItem.setOnMenuItemClickListener {
            openSettings()
            true
        }
        findViewById<MaterialButton>(R.id.btnOverlaySettings).setOnClickListener { openSettings() }
    }

    // ==================== AI MODELS ====================
    private val modelActions = mutableMapOf<String, MaterialButton>()
    private val installedModels = mutableSetOf<String>()
    private var modelRevision = 0
    private val busyModels = mutableSetOf<String>()
    private val modelManager get() = RemoteModelManager.getInstance()

    private fun setupAIModelsManager() {
        findViewById<LinearLayout>(R.id.layoutModelsContainer).addView(TextView(this).apply { text = i18n.get("package_manager_summary") })
        findViewById<MaterialButton>(R.id.btnDownloadAll).apply {
            text = i18n.get("manage_packages")
            setOnClickListener { showModelManager() }
        }
    }

    private fun showModelManager() {
        statusViews.clear()
        modelActions.clear()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, padding)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(container) }
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(i18n.get("manage_packages"))
            .setView(scroll)
            .setPositiveButton(i18n.get("close"), null)
            .create()
        dialog.setOnDismissListener {
            val client = com.google.android.gms.common.moduleinstall.ModuleInstall.getClient(this)
            moduleListeners.forEach { client.unregisterListener(it) }
            moduleListeners.clear()
        }
        dialog.show()
        fun heading(key: String) {
            container.addView(
                TextView(this).apply {
                    text = i18n.get(key)
                    setPadding(0, 24, 0, 12)
                    textSize = 16f
                },
            )
        }
        heading("ocr_modules")
        container.addView(TextView(this).apply { text = i18n.get("ocr_modules_hint") })
        for ((code, recognizer) in recognizers) {
            val button = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            fun refresh() {
                com.google.android.gms.common.moduleinstall.ModuleInstall.getClient(this)
                    .areModulesAvailable(recognizer).addOnSuccessListener { result ->
                        if (isDestroyed) return@addOnSuccessListener
                        button.text = "${i18n.get("lang_$code", langNames[code]!!)} · ${i18n.get(if (result.areModulesAvailable()) "installed" else "download") }"
                        button.setIconResource(if (result.areModulesAvailable()) R.drawable.ic_check else R.drawable.ic_download)
                        button.isEnabled = !result.areModulesAvailable()
                    }.addOnFailureListener {
                        if (isDestroyed) return@addOnFailureListener
                        button.text = "${i18n.get("lang_$code", langNames[code]!!)} · ${i18n.get("failed")}"
                        button.isEnabled = true
                    }
            }
            button.setOnClickListener {
                button.isEnabled = false
                button.text = "${i18n.get("lang_$code", langNames[code]!!)} · ${i18n.get("downloading")}"
                val client = com.google.android.gms.common.moduleinstall.ModuleInstall.getClient(this)
                lateinit var listener: com.google.android.gms.common.moduleinstall.InstallStatusListener
                listener = com.google.android.gms.common.moduleinstall.InstallStatusListener { update ->
                    if (!isDestroyed) {
                        when (update.installState) {
                            com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED -> refresh()
                            com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState.STATE_FAILED,
                            com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState.STATE_CANCELED,
                            -> {
                                button.text = "${i18n.get("lang_$code", langNames[code]!!)} · ${i18n.get("failed")}"
                                button.isEnabled = true
                            }
                        }
                    }
                    if (update.installState in listOf(
                            com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED,
                            com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState.STATE_FAILED,
                            com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState.STATE_CANCELED,
                        )
                    ) {
                        client.unregisterListener(listener)
                        moduleListeners.remove(listener)
                    }
                }
                moduleListeners.add(listener)
                val request = com.google.android.gms.common.moduleinstall.ModuleInstallRequest.newBuilder().addApi(recognizer).setListener(listener).build()
                client.installModules(request)
                    .addOnSuccessListener { result ->
                        if (isDestroyed) return@addOnSuccessListener
                        if (result.areModulesAlreadyInstalled()) {
                            client.unregisterListener(listener)
                            moduleListeners.remove(listener)
                            refresh()
                        }
                    }
                    .addOnFailureListener {
                        if (isDestroyed) return@addOnFailureListener
                        client.unregisterListener(listener)
                        moduleListeners.remove(listener)
                        button.text = "${i18n.get("lang_$code", langNames[code]!!)} · ${i18n.get("failed")}"
                        button.isEnabled = true
                    }
            }
            container.addView(button)
            refresh()
        }
        heading("translation_packages")
        container.addView(TextView(this).apply { text = i18n.get("translation_packages_hint") })
        val search = TextInputEditText(this).apply {
            hint = i18n.get("search_languages")
            isSingleLine = true
        }
        container.addView(search)
        val rows = mutableMapOf<String, View>()
        val codes = TranslateLanguage.getAllLanguages().sortedBy { java.util.Locale(it).displayLanguage }
        for (code in codes) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 12, 0, 12)
            }
            val title = TextView(this).apply {
                text = java.util.Locale(code).displayLanguage
                textSize = 16f
            }
            val status = TextView(this).apply { text = i18n.get("checking") }
            val action = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = i18n.get("download")
                isEnabled = false
            }
            statusViews[code] = status
            modelActions[code] = action
            if (code in busyModels) status.text = i18n.get("downloading")
            action.setOnClickListener {
                if (code in installedModels) {
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                        .setTitle(i18n.get("delete_package"))
                        .setMessage(String.format(i18n.get("delete_package_confirm"), title.text))
                        .setNegativeButton(i18n.get("cancel"), null)
                        .setPositiveButton(i18n.get("delete")) { _, _ -> changeModel(code, delete = true) }.show()
                } else {
                    changeModel(code, delete = false)
                }
            }
            row.addView(title)
            row.addView(status)
            row.addView(action)
            container.addView(row)
            rows[code] = row
        }
        search.doAfterTextChanged { value ->
            rows.forEach { (code, row) ->
                row.visibility = if (java.util.Locale(code).displayLanguage.contains(value.toString(), true) || code.contains(value.toString(), true)) View.VISIBLE else View.GONE
            }
        }
        container.addView(
            MaterialButton(this).apply {
                text = i18n.get("refresh_packages")
                setOnClickListener { checkModelStatuses() }
            },
        )
        checkModelStatuses()
    }

    private fun checkModelStatuses() {
        val revision = modelRevision
        modelManager.getDownloadedModels(TranslateRemoteModel::class.java).addOnSuccessListener { models ->
            if (isDestroyed) return@addOnSuccessListener
            if (revision != modelRevision) {
                checkModelStatuses()
                return@addOnSuccessListener
            }
            installedModels.clear()
            installedModels.addAll(models.map { it.language })
            statusViews.keys.filter { it !in busyModels }.forEach { updateModelStatusUI(it) }
        }.addOnFailureListener {
            if (isDestroyed || revision != modelRevision) return@addOnFailureListener
            statusViews.keys.filter { it !in busyModels }.forEach { code ->
                statusViews[code]?.text = i18n.get("failed")
                modelActions[code]?.isEnabled = false
            }
        }
    }

    private fun updateModelStatusUI(code: String) {
        statusViews[code]?.text = i18n.get(if (code in installedModels) "installed" else "not_installed")
        modelActions[code]?.apply {
            text = i18n.get(if (code in installedModels) "delete" else "download")
            setIconResource(if (code in installedModels) R.drawable.ic_delete else R.drawable.ic_download)
            isEnabled = code !in busyModels
        }
    }

    private fun changeModel(code: String, delete: Boolean) {
        if (!busyModels.add(code)) return
        modelRevision++
        statusViews[code]?.text = i18n.get(if (delete) "deleting" else "downloading")
        modelActions[code]?.isEnabled = false
        val model = TranslateRemoteModel.Builder(code).build()
        val task = if (delete) modelManager.deleteDownloadedModel(model) else modelManager.download(model, DownloadConditions.Builder().build())
        task.addOnSuccessListener {
            busyModels.remove(code)
            modelRevision++
            if (isDestroyed) return@addOnSuccessListener
            if (delete) installedModels.remove(code) else installedModels.add(code)
            updateModelStatusUI(code)
        }.addOnFailureListener {
            busyModels.remove(code)
            modelRevision++
            if (isDestroyed) return@addOnFailureListener
            updateModelStatusUI(code)
            statusViews[code]?.text = i18n.get("failed")
        }
    }

    override fun onDestroy() {
        val client = com.google.android.gms.common.moduleinstall.ModuleInstall.getClient(this)
        moduleListeners.forEach { client.unregisterListener(it) }
        moduleListeners.clear()
        recognizers.values.forEach { it.close() }
        super.onDestroy()
    }

    private fun localizeViews(view: View) {
        if (view is com.google.android.material.textfield.TextInputLayout && view.tag is String) view.hint = i18n.get(view.tag as String)
        if (view is TextView && view.tag is String) view.text = i18n.get(view.tag as String)
        if (view is android.view.ViewGroup) for (index in 0 until view.childCount) localizeViews(view.getChildAt(index))
    }

    // ==================== PERMISSIONS ====================
    private fun isAccessibilityServiceEnabled(): Boolean {
        // Use Settings.Secure for reliable detection
        val expectedId = "$packageName/${InactivityAccessibilityService::class.java.name}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        return enabledServices.split(':').any { it.equals(expectedId, ignoreCase = true) }
    }

    private fun isNotificationPermissionGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun refreshPermissionStatuses() {
        val overlayOk = Settings.canDrawOverlays(this)
        btnOverlay.text = if (overlayOk) i18n.get("overlay_granted") else i18n.get("overlay_grant")
        btnOverlay.setIconResource(if (overlayOk) R.drawable.ic_check else R.drawable.ic_shield)
        btnOverlay.isEnabled = !overlayOk

        val accessOk = isAccessibilityServiceEnabled()
        btnAccessibility.text = if (accessOk) i18n.get("accessibility_enabled") else i18n.get("accessibility_enable")
        btnAccessibility.setIconResource(
            if (accessOk) R.drawable.ic_check else R.drawable.ic_shield,
        )
        btnAccessibility.isEnabled = !accessOk

        val notifOk = isNotificationPermissionGranted()
        btnNotification.text = if (notifOk) i18n.get("notification_granted") else i18n.get("notification_grant")
        btnNotification.setIconResource(
            if (notifOk) R.drawable.ic_check else R.drawable.ic_shield,
        )
        btnNotification.isEnabled = !notifOk

        // PHASE 7 FIX: Permission changes only affect the button when we are not
        // busy preparing or already running.
        if (startState != StartState.RUNNING && startState != StartState.PREPARING) {
            startState = if (overlayOk && accessOk) StartState.IDLE else StartState.BLOCKED
        }
        renderStartButton()
    }

    private fun renderStartButton() {
        renderCaptureMode()
        when (startState) {
            StartState.BLOCKED -> {
                fabStart.isEnabled = false
                fabStart.text = i18n.get("grant_permissions_first")
                fabStart.setIconResource(R.drawable.ic_shield)
            }
            StartState.IDLE -> {
                fabStart.isEnabled = true
                fabStart.text = i18n.get("start_service")
                fabStart.setIconResource(R.drawable.ic_play)
            }
            StartState.PREPARING -> {
                fabStart.isEnabled = false
                fabStart.text = i18n.get("preparing")
                fabStart.setIconResource(R.drawable.ic_play)
            }
            StartState.RUNNING -> {
                fabStart.isEnabled = true
                fabStart.text = i18n.get("stop_service")
                fabStart.setIconResource(R.drawable.ic_stop)
            }
        }
    }

    private fun setupPermissionsAndStart() {
        btnOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnNotification.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        // PHASE 7 FIX: Registered exactly once; state routing lives in the enum.
        fabStart.setOnClickListener {
            when (startState) {
                StartState.RUNNING -> stopService()
                StartState.IDLE -> startServiceFlow()
                StartState.PREPARING, StartState.BLOCKED -> Unit
            }
        }
        refreshPermissionStatuses()
    }

    private fun startServiceFlow() {
        if (startState != StartState.IDLE) return
        startState = StartState.PREPARING
        renderStartButton()

        // createScreenCaptureIntent() is cheap; build it instantly so the
        // permission dialog can open as soon as the async checks complete.
        val captureIntent = try {
            (getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).createScreenCaptureIntent()
        } catch (e: Exception) {
            null
        }
        if (captureIntent == null) {
            startState = StartState.IDLE
            renderStartButton()
            Snackbar.make(fabStart, i18n.get("failed_request_capture"), Snackbar.LENGTH_SHORT).show()
            return
        }

        // PHASE 7 FIX: Only the permission evaluation runs off-thread; the UI is
        // never locked and the button reacts on the first tap.
        lifecycleScope.launch {
            val allReady = withContext(Dispatchers.IO) {
                Settings.canDrawOverlays(this@MainActivity) && isAccessibilityServiceEnabled()
            }
            if (!allReady) {
                startState = StartState.BLOCKED
                renderStartButton()
                Snackbar.make(fabStart, i18n.get("grant_permissions_first_snack"), Snackbar.LENGTH_SHORT).show()
                return@launch
            }
            screenCaptureLauncher.launch(captureIntent)
        }
    }

    private fun stopService() {
        val stopBroadcast = Intent("com.rocat.translator.SERVICE_STOPPED")
        stopBroadcast.setPackage(packageName)
        sendBroadcast(stopBroadcast)
        val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = "ACTION_STOP"
        }
        startService(stopIntent)
        startState = StartState.IDLE
        renderStartButton()
    }

    private fun syncServiceState() {
        lifecycleScope.launch {
            // getRunningServices is deprecated and slow; always run it off-thread.
            val running = withContext(Dispatchers.IO) { isServiceRunning(ScreenCaptureService::class.java) }
            if (running) {
                startState = StartState.RUNNING
            } else if (startState == StartState.RUNNING) {
                val ready = Settings.canDrawOverlays(this@MainActivity) && isAccessibilityServiceEnabled()
                startState = if (ready) StartState.IDLE else StartState.BLOCKED
            }
            renderStartButton()
        }
    }
}

// Hand-rolled router — sealed Route, no NavCompose. Same shape as still-sms / still-clock.
package dev.chuds.stilldialer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import dev.chuds.stilldialer.data.BlockListRepository
import dev.chuds.stilldialer.data.CallLogEntry
import dev.chuds.stilldialer.data.CallLogRepository
import dev.chuds.stilldialer.data.CallPlacer
import dev.chuds.stilldialer.data.ContactNameResolver
import dev.chuds.stilldialer.data.ContactsRepository
import dev.chuds.stilldialer.data.CsvExporter
import dev.chuds.stilldialer.data.DialerRoleHelper
import dev.chuds.stilldialer.data.DialerSettings
import dev.chuds.stilldialer.data.FontPreset
import dev.chuds.stilldialer.data.PreferencesRepository
import dev.chuds.stilldialer.data.ScreeningRule
import dev.chuds.stilldialer.data.ScreeningRulesRepository
import dev.chuds.stilldialer.data.SimRepository
import dev.chuds.stilldialer.data.VoicemailCountRepository
import dev.chuds.stilldialer.ui.blocklist.BlockListScreen
import dev.chuds.stilldialer.ui.calllog.CallLogScreen
import dev.chuds.stilldialer.ui.components.StillAction
import dev.chuds.stilldialer.ui.components.StillActionSheet
import dev.chuds.stilldialer.ui.components.rememberHapticsPerformer
import dev.chuds.stilldialer.ui.dialpad.DialPadScreen
import dev.chuds.stilldialer.ui.screening.ScreeningRulesScreen
import dev.chuds.stilldialer.ui.settings.SettingsScreen
import dev.chuds.stilldialer.ui.theme.LocalHaptics
import dev.chuds.stilldialer.ui.theme.LocalStillTypography
import dev.chuds.stilldialer.ui.theme.StillColors
import dev.chuds.stilldialer.ui.theme.stillTypographyFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Route {
    data object DialPad : Route
    data object CallLog : Route
    data object Settings : Route
    data object BlockList : Route
    data object Screening : Route
}

@Composable
fun StillDialerApp(
    initialDialNumber: String? = null,
) {
    val context = LocalContext.current.applicationContext
    val activityContext = LocalContext.current

    val contactResolver = remember(context) { ContactNameResolver(context) }
    val callLogRepository = remember(context, contactResolver) {
        CallLogRepository(context, contactResolver)
    }
    val blockListRepository = remember(context) { BlockListRepository(context) }
    val screeningRulesRepository = remember(context) { ScreeningRulesRepository(context) }
    val preferencesRepository = remember(context) { PreferencesRepository(context) }
    val voicemailRepository = remember(context) { VoicemailCountRepository(context) }
    val contactsRepository = remember(context) { ContactsRepository(context) }
    val scope = rememberCoroutineScope()

    val settingsFlow = remember(preferencesRepository) {
        preferencesRepository.settings.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = DialerSettings(),
        )
    }
    val settings by settingsFlow.collectAsState()

    var isDefaultDialer by remember { mutableStateOf(DialerRoleHelper.isDefault(activityContext)) }
    LaunchedEffect(Unit) {
        isDefaultDialer = DialerRoleHelper.isDefault(activityContext)
    }

    // Track READ_CALL_LOG separately so we can re-subscribe the CallLog flow when the
    // grant flips. registerContentObserver against CallLog.Calls is a permission-gated
    // call; the underlying repo guards it defensively, but we still need to re-key the
    // stateIn here so a fresh subscription registers the observer once permission lands.
    var hasReadCallLog by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                activityContext, Manifest.permission.READ_CALL_LOG,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }

    val callLogFlow = remember(callLogRepository, hasReadCallLog) {
        callLogRepository.observe().stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList(),
        )
    }
    val callLog by callLogFlow.collectAsState()
    val blocked by blockListRepository.blocked.collectAsState()
    val screeningRules by screeningRulesRepository.rules.collectAsState()
    val voicemailCount by voicemailRepository.count.collectAsState()

    var route by remember { mutableStateOf<Route>(Route.DialPad) }

    // Re-read MWI when the dial pad surfaces. There's no platform broadcast for the
    // count, so refreshing on each return is the cheapest signal that lines up with
    // when the user would notice an update.
    LaunchedEffect(route) { if (route is Route.DialPad) voicemailRepository.refresh() }

    // Long-press selection on a call-log row.
    var longPressedEntry by remember { mutableStateOf<CallLogEntry?>(null) }
    LaunchedEffect(route) { longPressedEntry = null }

    // Multi-SIM picker: holds the pending number while the user picks a SIM.
    // Cleared after they pick or dismiss. Single-SIM devices skip this entirely.
    var pendingSimNumber by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = route !is Route.DialPad) {
        route = when (route) {
            Route.CallLog, Route.Settings -> Route.DialPad
            Route.BlockList, Route.Screening -> Route.Settings
            Route.DialPad -> Route.DialPad
        }
    }

    val typography = remember(settings.fontPreset) { stillTypographyFor(settings.fontPreset) }
    val hapticsPerformer = rememberHapticsPerformer(settings.hapticsEnabled)

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* If denied, our future ringer notifications are silently dropped. */ }

    val callLogPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) hasReadCallLog = true }

    val contactsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) contactResolver.invalidate() }

    val callPhoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* If denied, CallPlacer falls back to ACTION_DIAL. */ }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        isDefaultDialer = DialerRoleHelper.isDefault(activityContext)
    }

    // SAF picker for the CSV export. CreateDocument lets the user choose any tree
    // (default: Documents/) and overwrites if the file already exists. We pass the
    // "still-dialer-YYYY-MM-DD.csv" name as the default; the user can rename inline.
    // Both fetch() and the SAF write hop to Dispatchers.IO — the write goes through a
    // binder-mediated DocumentsProvider call that can stall on slow storage.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val outcome = runCatching {
                val entries = callLogRepository.fetch()
                val csv = CsvExporter.toCsv(entries)
                withContext(Dispatchers.IO) {
                    activityContext.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                        stream.write(csv.toByteArray(Charsets.UTF_8))
                    } ?: error("openOutputStream returned null for $uri")
                }
                entries.size
            }
            outcome.fold(
                onSuccess = { count ->
                    Toast.makeText(activityContext, "exported $count rows", Toast.LENGTH_SHORT).show()
                },
                onFailure = { t ->
                    Log.w("StillDialer", "csv export failed", t)
                    Toast.makeText(activityContext, "export failed", Toast.LENGTH_SHORT).show()
                },
            )
        }
    }

    // SAF picker for plaintext rule import. Format: one rule per line, optionally
    // "<pattern>  <action>" (whitespace-separated). Lines without an action default to
    // silence — the safer side for an opaque imported list. Comment lines (`#…`) and
    // blanks are skipped.
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val outcome = runCatching {
                val parsed = withContext(Dispatchers.IO) {
                    activityContext.contentResolver.openInputStream(uri)?.use { stream ->
                        val text = stream.bufferedReader().readText()
                        text.lineSequence()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() && !it.startsWith("#") }
                            .mapNotNull { line ->
                                val parts = line.split(Regex("\\s+"), limit = 2)
                                val pattern = parts[0].takeIf { it.isNotBlank() } ?: return@mapNotNull null
                                val action = parts.getOrNull(1)?.lowercase()?.trim()
                                ScreeningRule(
                                    pattern = pattern,
                                    action = if (action == "reject") {
                                        dev.chuds.stilldialer.data.ScreeningAction.Reject
                                    } else dev.chuds.stilldialer.data.ScreeningAction.Silence,
                                )
                            }
                            .toList()
                    } ?: error("openInputStream returned null for $uri")
                }
                if (parsed.isNotEmpty()) {
                    screeningRulesRepository.replaceAll(
                        (screeningRulesRepository.rules.value + parsed)
                            .distinctBy { it.pattern to it.action },
                    )
                }
                parsed.size
            }
            outcome.fold(
                onSuccess = { count ->
                    val msg = if (count == 0) "no rules found in file" else "imported $count rules"
                    Toast.makeText(activityContext, msg, Toast.LENGTH_SHORT).show()
                },
                onFailure = { t ->
                    Log.w("StillDialer", "rule import failed", t)
                    Toast.makeText(activityContext, "import failed", Toast.LENGTH_SHORT).show()
                },
            )
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                activityContext, Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val callLogGranted = ContextCompat.checkSelfPermission(
            activityContext, Manifest.permission.READ_CALL_LOG,
        ) == PackageManager.PERMISSION_GRANTED
        if (!callLogGranted) callLogPermLauncher.launch(Manifest.permission.READ_CALL_LOG)

        val contactsGranted = ContextCompat.checkSelfPermission(
            activityContext, Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!contactsGranted) contactsLauncher.launch(Manifest.permission.READ_CONTACTS)

        val callPhoneGranted = ContextCompat.checkSelfPermission(
            activityContext, Manifest.permission.CALL_PHONE,
        ) == PackageManager.PERMISSION_GRANTED
        if (!callPhoneGranted) callPhoneLauncher.launch(Manifest.permission.CALL_PHONE)
    }

    fun requestRole() {
        val intent = DialerRoleHelper.requestRoleIntent(activityContext) ?: return
        roleLauncher.launch(intent)
    }

    fun placeCall(number: String) {
        // Multi-SIM gate: if the device has more than one SIM-capable account, prompt.
        // Single-SIM (or denied READ_PHONE_STATE) goes the unchanged direct path.
        val sims = SimRepository.callableSims(activityContext)
        if (sims.size > 1) {
            pendingSimNumber = number
        } else {
            CallPlacer.place(activityContext, number)
        }
    }

    fun voicemail() {
        // SPEC: long-press 1 fires the carrier voicemail intent. Telecom routes the
        // standard "voicemail:" Uri to the carrier's saved VM number; if the carrier
        // hasn't published one, the system falls back to the dial chooser.
        runCatching {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("voicemail:"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val canCall = ContextCompat.checkSelfPermission(
                activityContext, Manifest.permission.CALL_PHONE,
            ) == PackageManager.PERMISSION_GRANTED
            if (canCall) activityContext.startActivity(intent)
            else activityContext.startActivity(
                Intent(Intent.ACTION_DIAL, Uri.parse("voicemail:"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    CompositionLocalProvider(
        LocalStillTypography provides typography,
        LocalHaptics provides hapticsPerformer,
    ) {
        Box(modifier = Modifier.fillMaxSize().background(StillColors.OledBlack)) {
            AnimatedContent(
                targetState = route,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                label = "route",
            ) { current ->
                when (current) {
                    Route.DialPad -> DialPadScreen(
                        onPlaceCall = ::placeCall,
                        onVoicemail = ::voicemail,
                        onOpenCallLog = { route = Route.CallLog },
                        onOpenSettings = { route = Route.Settings },
                        isDefaultDialer = isDefaultDialer,
                        onRequestDefault = ::requestRole,
                        initialEntry = initialDialNumber,
                        voicemailCount = voicemailCount,
                        searchByDigits = { digits -> contactsRepository.searchByDigits(digits) },
                    )

                    Route.CallLog -> CallLogScreen(
                        entries = callLog,
                        settings = settings,
                        onEntryClick = { entry ->
                            if (entry.number.isNotBlank()) placeCall(entry.number)
                        },
                        onEntryLongPress = { entry -> longPressedEntry = entry },
                        onClearAll = {
                            scope.launch { callLogRepository.clearAll() }
                        },
                        onBack = { route = Route.DialPad },
                    )

                    Route.Screening -> ScreeningRulesScreen(
                        rules = screeningRules,
                        onAdd = { rule ->
                            scope.launch { screeningRulesRepository.add(rule) }
                        },
                        onRemove = { pattern ->
                            scope.launch { screeningRulesRepository.remove(pattern) }
                        },
                        // "*/*" instead of "text/plain" so the system picker shows
                        // text files saved by file managers that report
                        // application/octet-stream for .txt (most of them).
                        onImport = { importLauncher.launch("*/*") },
                        onBack = { route = Route.Settings },
                    )

                    Route.Settings -> SettingsScreen(
                        settings = settings,
                        isDefaultDialer = isDefaultDialer,
                        onCycleFont = {
                            scope.launch {
                                preferencesRepository.setFontPreset(
                                    when (settings.fontPreset) {
                                        FontPreset.System -> FontPreset.Editorial
                                        FontPreset.Editorial -> FontPreset.Terminal
                                        FontPreset.Terminal -> FontPreset.Grotesk
                                        FontPreset.Grotesk -> FontPreset.System
                                    },
                                )
                            }
                        },
                        onToggle24h = {
                            scope.launch { preferencesRepository.setTwentyFourHour(!settings.twentyFourHour) }
                        },
                        onToggleHaptics = {
                            scope.launch { preferencesRepository.setHapticsEnabled(!settings.hapticsEnabled) }
                        },
                        onOpenBlockList = { route = Route.BlockList },
                        onOpenScreening = { route = Route.Screening },
                        onExportCallLog = {
                            val today = java.time.LocalDate.now().toString()
                            exportLauncher.launch("still-dialer-$today.csv")
                        },
                        onRequestDefault = ::requestRole,
                        onBack = { route = Route.DialPad },
                    )

                    Route.BlockList -> BlockListScreen(
                        blocked = blocked.toList().sorted(),
                        onAdd = { number -> scope.launch { blockListRepository.add(number) } },
                        onRemove = { number -> scope.launch { blockListRepository.remove(number) } },
                        onBack = { route = Route.Settings },
                    )
                }
            }

            // Long-press overflow for the call log. Lives at the StillDialerApp level so
            // the actions can read repositories without prop-drilling.
            longPressedEntry?.let { entry ->
                StillActionSheet(
                    title = entry.displayName ?: entry.number.ifBlank { "unknown" },
                    actions = listOf(
                        StillAction(label = "call") {
                            if (entry.number.isNotBlank()) placeCall(entry.number)
                        },
                        StillAction(label = "text") {
                            if (entry.number.isNotBlank()) {
                                val intent = Intent(Intent.ACTION_SENDTO).apply {
                                    data = Uri.parse("smsto:${entry.number}")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                runCatching { activityContext.startActivity(intent) }
                            }
                        },
                        StillAction(label = "block") {
                            if (entry.number.isNotBlank()) {
                                scope.launch {
                                    blockListRepository.add(entry.number)
                                }
                            }
                        },
                        StillAction(label = "delete entry", destructive = true) {
                            scope.launch { callLogRepository.deleteEntry(entry.id) }
                        },
                    ),
                    onDismiss = { longPressedEntry = null },
                )
            }

            // Multi-SIM picker. SimRepository.callableSims is a binder hop — cache it
            // for the lifetime of the prompt rather than re-running on every recompose.
            // If the count dropped to 0/1 since the dial press (SIM hot-swapped, or
            // we entered this branch from a stale invocation), fall through to the
            // single-SIM path so the call still goes out.
            pendingSimNumber?.let { number ->
                val sims = remember(number) { SimRepository.callableSims(activityContext) }
                if (sims.size <= 1) {
                    LaunchedEffect(number) {
                        val handle = sims.firstOrNull()?.handle
                        CallPlacer.place(activityContext, number, handle)
                        pendingSimNumber = null
                    }
                } else {
                    StillActionSheet(
                        title = number,
                        actions = sims.map { sim ->
                            StillAction(label = sim.label) {
                                CallPlacer.place(activityContext, number, sim.handle)
                            }
                        },
                        onDismiss = { pendingSimNumber = null },
                    )
                }
            }
        }
    }
}

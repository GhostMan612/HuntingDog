// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huntingdog.BuildConfig
import com.huntingdog.R
import com.huntingdog.VerificationRequest
import com.huntingdog.data.atlas.AtlasRepository
import com.huntingdog.data.atlas.SurvivalCategories
import com.huntingdog.data.vault.AppLockMode
import com.huntingdog.data.vault.AppLockUiState
import com.huntingdog.data.vault.JournalEntry
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.ui.theme.HuntingDogTheme
import com.huntingdog.ui.map.ActivityMapDefaults
import com.huntingdog.ui.theme.cyberdeck.BrassFrame
import com.huntingdog.ui.theme.cyberdeck.CyberdeckBannerBackground
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButton
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButtonStyle
import com.huntingdog.ui.theme.cyberdeck.CyberdeckIconButton
import com.huntingdog.ui.theme.cyberdeck.LaunchScreen
import com.huntingdog.ui.theme.cyberdeck.LocalCyberdeckPalette
import com.huntingdog.ui.map.MapScreen
import com.huntingdog.ui.map.PinIconCatalog
import com.huntingdog.ui.ai.HoundMindSoulSettings
import com.huntingdog.ui.billing.BillingUpgradeSection
import com.huntingdog.ui.mesh.MeshSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal fun sensorsActiveForTab(
    tab: String,
    meshSheetOpen: Boolean,
    settingsDrawerOpen: Boolean = false
): Boolean =
    // Plan A (P1#1): sensors also start when the Vault tab opens, so a cold
    // fix has time to arrive before the user opens the Mesh sheet and makes an SOS.
    // WO-013B (M2): the Settings drawer also activates sensors so opening it
    // from Atlas/Survival shows live telemetry instead of stale values.
    tab == "Map" || tab == "Vault" || meshSheetOpen || settingsDrawerOpen

@Composable
@OptIn(
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)
fun HuntingDogApp(model: FieldViewModel = viewModel(), verification: VerificationRequest? = null) {
    val state by model.state.collectAsStateWithLifecycle()
    val lockState by model.appLockState.collectAsStateWithLifecycle()
    val telemetry by model.telemetry.collectAsStateWithLifecycle()
    val mind by model.mind.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf("Map") }
    // P6 layer 3: the animated launch screen shows once per process start,
    // about 1.4s, then the app replaces it. Never indefinite.
    var launching by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(1400); launching = false }
    var meshSheet by remember { mutableStateOf(false) }
    var settingsDrawerOpen by remember { mutableStateOf(false) }
    var showGlobalSettings by remember { mutableStateOf(false) }
    BackHandler(enabled = settingsDrawerOpen) { settingsDrawerOpen = false }
    BackHandler(enabled = showGlobalSettings) { showGlobalSettings = false }
    var dnrUrl by remember { mutableStateOf<String?>(null) }
    var survivalCategory by remember { mutableStateOf(SurvivalCategories.ALL) }
    var survivalMenuExpanded by remember { mutableStateOf(false) }
    var expandedGuideIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    // HD-13: deletion asks first, naming the exact record. Cancel keeps the
    // surrounding list/edit context; nothing is removed on a failed write.
    var pendingJournalDelete by remember { mutableStateOf<JournalEntry?>(null) }
    var pendingPinDelete by remember { mutableStateOf<VaultPin?>(null) }
    val uiContext = LocalContext.current
    val initialUiSettings = remember { UiPreferences.load(uiContext.applicationContext.noBackupFilesDir) }
    var dark by rememberSaveable { mutableStateOf(initialUiSettings.darkTheme) }
    var redLight by rememberSaveable { mutableStateOf(initialUiSettings.redLight) }
    var meshDisplayName by rememberSaveable { mutableStateOf(initialUiSettings.meshDisplayName) }
    // REA 7G: the picked activity. It selects the map's default layer mode
    // (see ActivityMapDefaults); null means no activity picked.
    var activityId by rememberSaveable { mutableStateOf(initialUiSettings.activityId) }
    LaunchedEffect(dark, redLight, meshDisplayName, activityId) {
        withContext(Dispatchers.IO) {
            runCatching {
                UiPreferences.save(uiContext.applicationContext.noBackupFilesDir, UiSettings(dark, redLight, meshDisplayName, activityId))
            }.onFailure { failure ->
                model.reportUiPreferencesSaveFailure(failure.message?.take(160) ?: "unknown error")
            }
        }
    }
    LaunchedEffect(verification) {
        verification?.let { tab = it.tab; redLight = it.night }
    }
    val owner = LocalLifecycleOwner.current
    // Plan A (A-P2-12): mesh + Hound foreground follow the app lifecycle ONLY.
    // The old effect was keyed on tab/meshSheet, so every tab hop disposed it,
    // called setMeshForeground(false), and silently killed active discovery
    // (and TTS). Discovery now ends only on real backgrounding or when the
    // Mesh sheet is dismissed (MeshSheet's own onDispose still stops it).
    DisposableEffect(owner, model) {
        fun sync() {
            model.setHoundForeground(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            model.setMeshForeground(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
        // REA wave 2, item 09 — app lock: re-lock on backgrounding (ON_STOP).
        // The observer still syncs hound/mesh foreground on every event.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) model.onAppBackgrounded()
            sync()
        }
        owner.lifecycle.addObserver(observer)
        sync()
        onDispose {
            owner.lifecycle.removeObserver(observer)
            model.setHoundForeground(false)
            model.setMeshForeground(false)
        }
    }
    // Sensors stay tab-gated in their own effect: they run on Map / Settings /
    // Vault and while the Mesh sheet is open, and stop on other tabs.
    // Merge note: main's K4 LaunchedEffect re-applied all three flags on tab
    // change; it is subsumed here — this effect re-applies sensors on tab
    // change, and hound/mesh need no re-application (lifecycle-only per
    // A-P2-12 above; re-applying the same lifecycle value would be a no-op).
    // K4's cost note stands: keeping discovery alive across tab hops costs
    // radio/battery; whether keep-vs-kill is right is a Moto G device
    // decision for Glenn.
    DisposableEffect(owner, model, tab, meshSheet, settingsDrawerOpen) {
        fun sync() {
            model.sensors.setForeground(
                owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                    sensorsActiveForTab(tab, meshSheet, settingsDrawerOpen)
            )
        }
        val observer = LifecycleEventObserver { _, _ -> sync() }
        owner.lifecycle.addObserver(observer)
        sync()
        onDispose {
            owner.lifecycle.removeObserver(observer)
            model.sensors.setForeground(false)
        }
    }
    var search by rememberSaveable { mutableStateOf("") }
    // Private drafts must not enter Android's unencrypted saved-instance-state Bundle.
    var entryTitle by remember { mutableStateOf("") }
    var entryBody by remember { mutableStateOf("") }
    var pinTitle by remember { mutableStateOf("") }
    var lat by remember { mutableStateOf("") }
    var lon by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf(false) }
    val bannerTopPadding = androidx.compose.foundation.layout.WindowInsets
        .statusBars.asPaddingValues().calculateTopPadding()
    val tabs = listOf(
        "Map" to (Icons.Rounded.Map to Icons.Outlined.Map),
        "Atlas" to (Icons.Rounded.MenuBook to Icons.Outlined.MenuBook),
        "Survival" to (Icons.Rounded.LocalFireDepartment to Icons.Outlined.LocalFireDepartment),
        "Vault" to (Icons.Rounded.Lock to Icons.Outlined.Lock)
    )

    HuntingDogTheme(nightVisionMode = redLight, darkTheme = dark) {
      // REA wave 2, item 09 — app lock: while locked or obscured, the lock /
      // decoy screen replaces the whole app. Nothing behind it is composed,
      // so no vault-derived content can render in either state.
      when (lockState.mode) {
        AppLockMode.LOCKED -> AppLockScreen(
            lockState = lockState,
            onSubmit = { model.submitAppLockCode(it) },
            onBiometric = { model.unlockAppLockWithBiometric() }
        )
        AppLockMode.OBSCURED -> DecoyScreen(onLock = { model.relockFromDecoy() })
        else -> Crossfade(targetState = launching, animationSpec = tween(400), label = "launch-fade") { isLaunching ->
        if (isLaunching) {
          LaunchScreen(Modifier.fillMaxSize())
        } else if (showGlobalSettings) {
        GlobalSettingsScreen(
            model = model,
            mind = mind,
            telemetry = telemetry,
            dark = dark,
            onDarkChange = { dark = it },
            redLight = redLight,
            onRedLightChange = { redLight = it },
            meshDisplayName = meshDisplayName,
            onMeshDisplayNameChange = { meshDisplayName = it },
            activityId = activityId,
            onActivityChange = { activityId = it },
            uiPreferencesError = state.uiPreferencesError,
            lockState = lockState,
            onBack = { showGlobalSettings = false }
        )
      } else {
      Box(Modifier.fillMaxSize()) {
        Scaffold(modifier = Modifier.semantics {
            if (BuildConfig.DEBUG) contentDescription = "HuntingDog verify tab=${tab.lowercase()} night=${if (redLight) 1 else 0}"
        }, topBar = {
            // Unified banner lives in the topBar slot so Scaffold applies the
            // status-bar inset correctly (content-drawn banners sit under the
            // status bar and their tap targets miss). No separate strip.
            AppBanner(
                tab = tab,
                night = redLight,
                onOpenGlobalSettings = { showGlobalSettings = true },
                onOpenDrawer = { settingsDrawerOpen = true },
                topPadding = bannerTopPadding
            )
        }, bottomBar = {
            ShortNavigationBar {
                tabs.forEach { (label, icons) ->
                    val selected = tab == label
                    ShortNavigationBarItem(
                        selected = selected, onClick = { tab = label },
                        icon = {
                            Icon(
                                if (selected) icons.first else icons.second,
                                contentDescription = null
                            )
                        }, label = { Text(label) }
                    )
                }
            }
        }) { padding ->
            if (tab == "Map") MapScreen(
                state, model, redLight, telemetry, Modifier.padding(padding),
                activityId = activityId
            )
            else Column(Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                state.actionError?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                when (tab) {
                    "Atlas" -> {
                        item { Text("Minnesota reference seed — not harvest clearance. Applicability dates below are unverified seed metadata.") }
                        if (state.referenceLoading) item { LoadingRadar() }
                        state.referenceError?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                        if (!state.referenceLoading && state.referenceError == null && state.regulations.isEmpty()) {
                            item { Text("No regulations in this pack. Verify with MN DNR.") }
                        }
                        items(state.regulations, key = { it.id }) { regulation ->
                            FieldCard {
                                Text(regulation.title, style = MaterialTheme.typography.titleMedium)
                                Text(regulation.statusLabel, color = MaterialTheme.colorScheme.error)
                                Text("Scope: ${regulation.scope}")
                                Text("Effective range (unverified): ${regulation.effectiveFrom} – ${regulation.effectiveTo}")
                                Text("Review status: ${regulation.verificationStatus}")
                                Text(regulation.limits)
                                Text(regulation.notes)
                                Text("Source: ${regulation.sourceUrl}", style = MaterialTheme.typography.bodySmall)
                                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { dnrUrl = regulation.sourceUrl }) { Text("View official source") }
                            }
                        }
                        item { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { dnrUrl = AtlasRepository.LAKEFINDER_URL }) { Text("MN DNR LakeFinder (online)") } }
                        item { Text("Public lands • verify access and closures", style = MaterialTheme.typography.titleLarge) }
                        items(state.lands, key = { it.id }) { land ->
                            FieldCard { Text(land.name); Text(land.agency); Text(land.notes) }
                        }
                    }
                    "Survival" -> {
                        item { Text("Offline reference only. Seek emergency help when available; this seed is not medical advice.") }
                        item { OutlinedTextField(
                            value = search, onValueChange = { search = it; model.searchSurvival(it) },
                            label = { Text("Search survival guides") }, modifier = Modifier.fillMaxWidth(),
                            enabled = !state.referenceLoading && state.referenceError == null
                        ) }
                        item {
                            Box {
                                OutlinedTextField(
                                    value = survivalCategory,
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("Category") },
                                    trailingIcon = {
                                        IconButton(onClick = { survivalMenuExpanded = true }) {
                                            Icon(
                                                Icons.Default.KeyboardArrowDown,
                                                contentDescription = "Choose survival category"
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                DropdownMenu(
                                    expanded = survivalMenuExpanded,
                                    onDismissRequest = { survivalMenuExpanded = false }
                                ) {
                                    SurvivalCategories.options(state.guides).forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(option) },
                                            onClick = {
                                                survivalCategory = option
                                                survivalMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        if (state.referenceLoading) item { CircularProgressIndicator() }
                        state.referenceError?.let { item { Text(it) } }
                        val visibleGuides = SurvivalCategories.filter(state.guides, survivalCategory)
                        if (!state.referenceLoading && state.referenceError == null && visibleGuides.isEmpty()) {
                            item { Text("No matching guides.") }
                        }
                        items(visibleGuides, key = { it.id }) { guide ->
                            val expanded = guide.id in expandedGuideIds
                            FieldCard {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(guide.title, style = MaterialTheme.typography.titleMedium)
                                        Text(guide.category, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = MaterialTheme.colorScheme.surfaceVariant
                                    ) {
                                        Text(
                                            "Priority ${guide.priorityLevel}",
                                            style = MaterialTheme.typography.labelMedium,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                    CyberdeckIconButton(
                                        onClick = {
                                            expandedGuideIds = if (expanded) {
                                                expandedGuideIds - guide.id
                                            } else {
                                                expandedGuideIds + guide.id
                                            }
                                        },
                                        icon = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        contentDescription = if (expanded) "Collapse guide" else "Expand guide"
                                    )
                                }
                                if (expanded) {
                                    guide.steps.split("\n").filter { it.isNotBlank() }.forEach { step ->
                                        Text(step, style = MaterialTheme.typography.bodyMedium)
                                    }
                                    Text(guide.warnings, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    "Vault" -> {
                        item { Text("Private encrypted vault. Secret fishing spots are never mesh-exportable.") }
                        item { VaultTransferSection(model) }
                        item {
                            CyberdeckButton(onClick = { meshSheet = true }) { Text("Open Sovereign Mantle Mesh") }
                        }
                        if (state.vaultLoading) item { LoadingRadar() }
                        state.vaultError?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                        if (!state.vaultLoading && state.vaultError == null) {
                            item {
                                FieldCard {
                                    Text("New journal entry", style = MaterialTheme.typography.titleMedium)
                                    OutlinedTextField(entryTitle, { entryTitle = it }, label = { Text("Journal title") })
                                    OutlinedTextField(entryBody, { entryBody = it }, label = { Text("Journal notes") })
                                    CyberdeckButton(
                                        enabled = entryTitle.isNotBlank() && entryBody.isNotBlank(),
                                        onClick = { model.addJournal(entryTitle, entryBody) { entryTitle = ""; entryBody = "" } }
                                    ) { Text("Save journal entry") }
                                }
                            }
                            if (state.journal.isEmpty()) item { Text("No journal entries yet.") }
                            items(state.journal, key = { "journal-${it.id}" }) { entry ->
                                FieldCard {
                                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                                    Text(entry.body)
                                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { pendingJournalDelete = entry }) { Text("Delete entry") }
                                }
                            }
                            item {
                                FieldCard {
                                    Text("New private pin", style = MaterialTheme.typography.titleMedium)
                                    OutlinedTextField(pinTitle, { pinTitle = it }, label = { Text("Pin title") })
                                    OutlinedTextField(lat, { lat = it }, label = { Text("Latitude") })
                                    OutlinedTextField(lon, { lon = it }, label = { Text("Longitude") })
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Secret fishing spot")
                                        Switch(secret, { secret = it })
                                    }
                                    CyberdeckButton(
                                        enabled = pinTitle.isNotBlank() && lat.isNotBlank() && lon.isNotBlank(),
                                        onClick = { model.addPin(pinTitle, lat, lon, secret) { pinTitle = ""; lat = ""; lon = ""; secret = false } }
                                    ) { Text("Save private pin") }
                                }
                            }
                            if (state.pins.isEmpty()) item { Text("No private pins yet.") }
                            items(state.pins, key = { "pin-${it.id}" }) { pin ->
                                FieldCard {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Image(
                                            painter = painterResource(PinIconCatalog.drawableFor(pin.type)),
                                            contentDescription = pin.type.name,
                                            modifier = Modifier.size(28.dp)
                                        )
                                        Column {
                                            Text(pin.title, style = MaterialTheme.typography.titleMedium)
                                            Text("${pin.type} • ${pin.visibility}")
                                            Text("${pin.lat}, ${pin.lon}")
                                        }
                                    }
                                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { pendingPinDelete = pin }) { Text("Delete pin") }
                                }
                            }
                        }
                    }
                }
                item { Text("", modifier = Modifier.padding(bottom = 8.dp)) }
                }
            }
        }
        pendingJournalDelete?.let { entry ->
            // Close only after the entry actually leaves the vault; a failed
            // write keeps the dialog and shows the error in it (HD-13).
            LaunchedEffect(state.journal) {
                if (state.journal.none { it.id == entry.id }) pendingJournalDelete = null
            }
            AlertDialog(
                onDismissRequest = { pendingJournalDelete = null },
                title = { Text("Delete journal entry?") },
                text = {
                    Column {
                        Text("\"${entry.title}\" will be permanently deleted. This cannot be undone.")
                        state.actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = {
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.deleteJournal(entry.id) }) { Text("Delete") }
                },
                dismissButton = {
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { pendingJournalDelete = null }) {
                        Text("Cancel")
                    }
                }
            )
        }
        pendingPinDelete?.let { pin ->
            LaunchedEffect(state.pins) {
                if (state.pins.none { it.id == pin.id }) pendingPinDelete = null
            }
            AlertDialog(
                onDismissRequest = { pendingPinDelete = null },
                title = { Text("Delete pin?") },
                text = {
                    Column {
                        Text("\"${pin.title}\" will be removed from the vault. A deletion record is kept for mesh merge.")
                        state.actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = {
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.deletePin(pin.id) }) { Text("Delete") }
                },
                dismissButton = {
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { pendingPinDelete = null }) {
                        Text("Cancel")
                    }
                }
            )
        }
        if (meshSheet) MeshSheet(model) { meshSheet = false }
        dnrUrl?.let { url -> DnrMiniBrowserScreen(url) { dnrUrl = null } }
        if (tab != "Map" && !settingsDrawerOpen) {
            // Swipe-zone fix (P4, carried over from #35's logo case): the
            // zone is on the RIGHT edge now (WO-014's drawer slides in
            // from the right), and it used to run the full height — which
            // put it over the Tune button's right 14dp at the top of the
            // 52dp banner. The zone starts 96dp below the top instead:
            // 96dp clears the status bar + the 52dp banner with margin,
            // so the Tune button is the tap target up there and the swipe
            // is for the content area below it. (The Map tab has no swipe
            // zone under WO-014 — its drawer opens via Tune only — so
            // there is nothing to offset there.)
            Box(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(24.dp)
                    .offset(y = 96.dp)
                    .pointerInput(tab) {
                        detectHorizontalDragGestures { _, amount ->
                            if (amount < -40f) settingsDrawerOpen = true
                        }
                    }
            )
        }
        AnimatedVisibility(
            visible = settingsDrawerOpen,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut()
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier.fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { settingsDrawerOpen = false }
                )
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(320.dp)
                        .pointerInput(settingsDrawerOpen) {
                            detectHorizontalDragGestures { _, amount ->
                                if (amount > 60f) settingsDrawerOpen = false
                            }
                        }
                ) {
                    TuneDrawer(
                        tab = tab,
                        model = model,
                        mind = mind,
                        telemetry = telemetry,
                        lockState = lockState,
                        dark = dark,
                        onDarkChange = { dark = it },
                        redLight = redLight,
                        onRedLightChange = { redLight = it },
                        activityId = activityId,
                        onActivityChange = { activityId = it },
                        guideIds = state.guides.map { it.id },
                        expandedGuideIds = expandedGuideIds,
                        onExpandedGuidesChange = { expandedGuideIds = it },
                        onOpenAtlasSource = {
                            settingsDrawerOpen = false
                            dnrUrl = AtlasRepository.LAKEFINDER_URL
                        },
                        onOpenGlobalSettings = {
                            settingsDrawerOpen = false
                            showGlobalSettings = true
                        },
                        onClose = { settingsDrawerOpen = false }
                    )
                }
            }
        }
      }
      }
      }
      }
    }
}

internal enum class TuneSectionId {
    RED_LIGHT, MAP_DISPLAY, ATLAS_SOURCE, SURVIVAL_GUIDES, VAULT_LOCK,
    ALL_SETTINGS, HOUND_AI, DIAGNOSTICS, APP_LOCK
}

/**
 * HD-20: Tune used to show the same technical Hound panel on every tab, with
 * global settings hidden behind the banner logo. The drawer is now ordered
 * per screen: the current tab's control comes right after the red-light
 * toggle (which stays near the top), then a named path to all settings, then
 * the heavy AI, diagnostics and lock editors as collapsed folds.
 */
internal fun tuneSectionOrder(tab: String): List<TuneSectionId> {
    val tabSection = when (tab) {
        "Map" -> TuneSectionId.MAP_DISPLAY
        "Atlas" -> TuneSectionId.ATLAS_SOURCE
        "Survival" -> TuneSectionId.SURVIVAL_GUIDES
        "Vault" -> TuneSectionId.VAULT_LOCK
        else -> null
    }
    return listOfNotNull(
        TuneSectionId.RED_LIGHT,
        tabSection,
        TuneSectionId.ALL_SETTINGS,
        TuneSectionId.HOUND_AI,
        TuneSectionId.DIAGNOSTICS,
        TuneSectionId.APP_LOCK
    )
}

@Composable
private fun TuneDrawer(
    tab: String,
    model: FieldViewModel,
    mind: HoundMindState,
    telemetry: com.huntingdog.core.sensors.FieldTelemetry,
    lockState: AppLockUiState,
    dark: Boolean,
    onDarkChange: (Boolean) -> Unit,
    redLight: Boolean,
    onRedLightChange: (Boolean) -> Unit,
    activityId: String?,
    onActivityChange: (String?) -> Unit,
    guideIds: List<String>,
    expandedGuideIds: Set<String>,
    onExpandedGuidesChange: (Set<String>) -> Unit,
    onOpenAtlasSource: () -> Unit,
    onOpenGlobalSettings: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        Modifier.fillMaxHeight().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Branding only: global settings are reachable by name below (and
        // from the banner logo). Kept compact so the display toggle and the
        // current screen's control stay at the top.
        Image(
            painter = painterResource(
                if (redLight) R.drawable.bg_splash_title_night else R.drawable.bg_splash_title
            ),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = if (redLight) 0.55f else 0.32f,
            modifier = Modifier.fillMaxWidth().height(56.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Settings • $tab", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            CyberdeckIconButton(
                onClick = onClose,
                icon = Icons.Default.Close,
                contentDescription = "Close Settings"
            )
        }
        tuneSectionOrder(tab).forEach { section ->
            when (section) {
                TuneSectionId.RED_LIGHT -> {
                    Text("Display", style = MaterialTheme.typography.titleMedium)
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = redLight, role = Role.Switch) {
                            onRedLightChange(it)
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Red-light mode")
                        Spacer(Modifier.weight(1f))
                        Switch(checked = redLight, onCheckedChange = null)
                    }
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = dark, role = Role.Switch) {
                            onDarkChange(it)
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Dark theme")
                        Spacer(Modifier.weight(1f))
                        Switch(checked = dark, onCheckedChange = null)
                    }
                }
                TuneSectionId.MAP_DISPLAY -> TuneCard("Map display", "Applies to the Map screen") {
                    ActivityPicker(activityId, onActivityChange)
                }
                TuneSectionId.ATLAS_SOURCE -> TuneCard("Atlas reference", "Minnesota seed pack • applicability is unverified") {
                    Text("Regulations are an offline seed. Verify harvest clearance with MN DNR.")
                    CyberdeckButton(
                        style = CyberdeckButtonStyle.Ghost,
                        onClick = onOpenAtlasSource
                    ) { Text("Open MN DNR LakeFinder") }
                }
                TuneSectionId.SURVIVAL_GUIDES -> TuneCard("Survival guides", "Guide list on the Survival screen") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CyberdeckButton(
                            style = CyberdeckButtonStyle.Ghost,
                            onClick = { onExpandedGuidesChange(guideIds.toSet()) }
                        ) { Text("Expand all") }
                        CyberdeckButton(
                            style = CyberdeckButtonStyle.Ghost,
                            onClick = { onExpandedGuidesChange(emptySet()) }
                        ) { Text("Collapse all") }
                    }
                    Text("${expandedGuideIds.size} guide(s) expanded.")
                }
                TuneSectionId.VAULT_LOCK -> TuneCard("Vault", "App lock and encrypted transfer") {
                    if (lockState.mode == AppLockMode.DISABLED) {
                        Text("No app lock is set. Set one under App lock below.")
                    } else {
                        CyberdeckButton(
                            style = CyberdeckButtonStyle.Ghost,
                            onClick = { model.lockApp(); onClose() }
                        ) { Text("Lock now") }
                        Row(
                            Modifier.fillMaxWidth().toggleable(
                                value = lockState.lockOnBackground,
                                role = Role.Switch
                            ) { model.setAppLockLockOnBackground(it) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Re-lock in background")
                            Spacer(Modifier.weight(1f))
                            Switch(checked = lockState.lockOnBackground, onCheckedChange = null)
                        }
                    }
                    Text("Encrypted vault transfer is on the Vault screen. A lock interrupts it and requires the passphrase again.")
                }
                TuneSectionId.ALL_SETTINGS -> CyberdeckButton(onClick = onOpenGlobalSettings) {
                    Text("All settings")
                }
                TuneSectionId.HOUND_AI -> SettingsFold(
                    "Hound AI configuration",
                    "Models, persona and imports • persona drafts require Apply"
                ) {
                    HoundMindSoulSettings(model, mind)
                }
                TuneSectionId.DIAGNOSTICS -> SettingsFold("Diagnostics", "GNSS, compass, pressure and moon") {
                    Text("GNSS: ${telemetry.gnssState} • satellites used: ${telemetry.satellitesUsed}. No background tracking or network location.")
                    Text("Compass: ${telemetry.headingAccuracy}. Pressure: ${telemetry.pressure.reason}. These are field estimates, not a weather forecast.")
                    telemetry.solunar?.let { solar ->
                        Text("Moon: ${solar.moonPhaseName}, ${kotlin.math.round(solar.illuminationPct * 100).toInt()}% illuminated (approximate). Sunrise/light estimates are not legal harvest clearance. Verify with MN DNR.")
                    }
                    Text("Vault backup is disabled. Uninstalling can permanently remove your data and key. Encrypted Free-to-Pro transfer (.hdvault) is available in the Vault tab for migration to Pro.")
                    Text("Maps load live HTTPS tiles or imported local PMTiles/MBTiles offline packs. Wind direction is manually entered, not a forecast. Sovereign Mantle mesh is in the Vault tab; media imports and aircraft workflows remain unavailable.")
                    Text("Pack revision: 0.3.0-seed. Pack build metadata is not a regulation verification date.")
                }
                TuneSectionId.APP_LOCK -> SettingsFold("App lock", "Set, change or remove the lock") {
                    AppLockSettingsSection(model, lockState)
                }
            }
        }
    }
}

@Composable
private fun TuneCard(title: String, subtitle: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
            content()
        }
    }
}

@Composable
private fun SettingsFold(title: String, subtitle: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall)
                }
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title"
                )
            }
            if (expanded) {
                Column(
                    Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun ActivityPicker(activityId: String?, onActivityChange: (String?) -> Unit) {
    val appContext = LocalContext.current
    val taxonomy = remember(appContext) { ActivityMapDefaults.loadTaxonomy(appContext) }
    if (taxonomy == null) {
        Text("Activity options could not be loaded.")
        return
    }
    Text("Your activity picks the map's default layers. You can still switch layers on the map at any time.")
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(selected = activityId == null, onClick = { onActivityChange(null) }, label = { Text("None") })
        taxonomy.onboardingActivities().forEach { activity ->
            FilterChip(
                selected = activityId == activity.id,
                onClick = { onActivityChange(activity.id) },
                label = { Text(activity.name) }
            )
        }
    }
    taxonomy.resolve(activityId ?: "")?.let { selected ->
        Text("Default map layers for ${selected.name}: ${ActivityMapDefaults.defaultLayerMode(taxonomy, selected.id).label}.")
    }
}

@Composable
internal fun AppBanner(
    tab: String,
    night: Boolean,
    onOpenGlobalSettings: () -> Unit,
    onOpenDrawer: () -> Unit,
    modifier: Modifier = Modifier,
    topPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    val drawableRes = when (tab) {
        "Atlas" -> R.drawable.bg_fishing_bathymetry
        "Survival" -> R.drawable.bg_survival_journal
        else -> R.drawable.bg_menu_topo
    }
    // Cyberdeck theme (P4, rebased onto WO-014 — Glenn's call, 8 Dec 2026):
    // the STRUCTURE is WO-014's — unified 52dp banner, 34dp logo to the
    // full-screen GlobalSettingsScreen, Tune to the per-tab drawer — and
    // the VISUALS are the theme's: the procedural brushed-gunmetal +
    // topo texture is the base, WO-014's per-tab photo stays as a faint
    // overlay on top (same alphas as WO-014, so the tab stays
    // identifiable and the per-tab drawables stay referenced — the
    // asset-manifest check fails on dead media), and the brass bottom
    // rule sits above the overlay so it stays crisp. The short banner
    // from #35's map-tab feedback (2dp padding, 32dp logo) is GONE —
    // Glenn chose the 52dp structure knowing it stands against that
    // earlier feedback.
    Box(modifier.fillMaxWidth().padding(top = topPadding).height(52.dp)) {
        CyberdeckBannerBackground()
        Image(
            painter = painterResource(drawableRes),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = if (night) 0.55f else 0.32f,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp)
                .background(Color(LocalCyberdeckPalette.current.brass))
        )
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onOpenGlobalSettings) {
                Image(
                    painter = painterResource(R.drawable.ic_splash_hound),
                    contentDescription = "Open global settings",
                    modifier = Modifier.size(34.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                "Hunting Dog • $tab",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            CyberdeckIconButton(
                onClick = onOpenDrawer,
                icon = Icons.Rounded.Tune,
                contentDescription = "Open Settings"
            )
        }
    }
}

@Composable
private fun GlobalSettingsScreen(
    model: FieldViewModel,
    mind: com.huntingdog.ui.HoundMindState,
    telemetry: com.huntingdog.core.sensors.FieldTelemetry,
    dark: Boolean,
    onDarkChange: (Boolean) -> Unit,
    redLight: Boolean,
    onRedLightChange: (Boolean) -> Unit,
    // G4: own mesh display name, shown to mesh peers.
    meshDisplayName: String,
    onMeshDisplayNameChange: (String) -> Unit,
    // REA 7G: the picked activity (dotted id from assets/map/activities.json).
    activityId: String?,
    onActivityChange: (String?) -> Unit,
    uiPreferencesError: String?,
    // REA wave 2, item 09 — app lock state for the settings section below.
    lockState: AppLockUiState,
    onBack: () -> Unit
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CyberdeckIconButton(
                    onClick = onBack,
                    icon = Icons.Default.ArrowBack,
                    contentDescription = "Back to app"
                )
                Text("All settings", style = MaterialTheme.typography.titleLarge)
            }
            Column(
                Modifier.fillMaxWidth().weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // HD-20: the red-light toggle stays near the top of the named
                // all-settings destination too, not below billing/model info.
                Row(
                    Modifier.toggleable(value = redLight, role = Role.Switch) { onRedLightChange(it) }
                ) {
                    Text("Red-light mode")
                    Spacer(Modifier.weight(1f))
                    Switch(checked = redLight, onCheckedChange = null)
                }
                Row(
                    Modifier.toggleable(value = dark, role = Role.Switch) { onDarkChange(it) }
                ) {
                    Text("Dark theme")
                    Spacer(Modifier.weight(1f))
                    Switch(checked = dark, onCheckedChange = null)
                }
                // REA 7G: activity taxonomy — the single onboarding decision.
                // The picked activity selects the map's default layers (see
                // ActivityMapDefaults); the user can still switch layers on
                // the map at any time. The section hides itself if the
                // shipped taxonomy fails to load, instead of crashing.
                Text("Activity", style = MaterialTheme.typography.titleMedium)
                ActivityPicker(activityId, onActivityChange)
                OutlinedTextField(
                    value = meshDisplayName,
                    onValueChange = { onMeshDisplayNameChange(it.take(UiPreferences.MAX_DISPLAY_NAME_LENGTH)) },
                    label = { Text("Mesh display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Shown to mesh peers for this device. Applies when the mesh identity is first created; an existing identity keeps its name.")
                // REA wave 2, item 09 — app lock (CoMapeo 4E, ideas-only).
                AppLockSettingsSection(model, lockState)
                if (BuildConfig.IS_PRO_EDITION) {
                    Text("Pro edition • no billing SDK")
                } else {
                    BillingUpgradeSection(model, mind.billingUi)
                }
                Text("Diagnostics", style = MaterialTheme.typography.titleMedium)
                Text("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                Text("Shared GGUF folder: ${mind.sharedGgufDir.ifBlank { "not resolved yet" }}")
                Text("Vault wrapping key: ${telemetry.keySecurity.level} (KeyInfo level ${telemetry.keySecurity.rawSecurityLevel ?: "not available"}). StrongBox advertised: ${telemetry.keySecurity.strongBoxAdvertised}")
                uiPreferencesError?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
                Text("Vault backup is disabled. Uninstalling can permanently remove your data and key. Encrypted Free-to-Pro transfer (.hdvault) is available in the Vault tab for migration to Pro.")
                Text("Pack revision: 0.3.0-seed. Pack build metadata is not a regulation verification date.")
            }
        }
    }
}

@Composable
private fun LoadingRadar() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(
            painter = painterResource(R.drawable.bg_loading_radar),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = 0.7f,
            modifier = Modifier.size(72.dp)
        )
        CircularProgressIndicator()
    }
}

@Composable
private fun FieldCard(content: @Composable () -> Unit) {
    // P3: section frames share the cyberdeck shape + chrome.
    BrassFrame(modifier = Modifier.fillMaxWidth()) {
        content()
    }
}

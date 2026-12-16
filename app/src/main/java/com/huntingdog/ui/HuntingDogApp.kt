// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Window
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
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huntingdog.BuildConfig
import com.huntingdog.R
import com.huntingdog.VerificationRequest
import com.huntingdog.core.sensors.RecordingAutomationConsentStore
import com.huntingdog.core.sensors.TrackRecordingService
import com.huntingdog.data.atlas.AtlasRepository
import com.huntingdog.data.atlas.PublicLand
import com.huntingdog.data.atlas.ReferenceRegulation
import com.huntingdog.data.atlas.ReferenceSearch
import com.huntingdog.data.atlas.SurvivalCategories
import com.huntingdog.data.atlas.SurvivalGuide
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

// HD-40: the two Vault collections, shown as segmented views.
private const val VAULT_VIEW_PINS = "Saved pins"
private const val VAULT_VIEW_JOURNAL = "Journal"

/**
 * HD-43: the branded launch screen holds for a short, fixed beat. The beat is
 * skipped when the platform animation scale is off (reduced motion) and never
 * repeats after an activity recreation because the completed flag is saved.
 */
internal fun launchHoldMillis(reduceMotion: Boolean): Long = if (reduceMotion) 0L else 1400L

/** HD-43: crossfade length for the launch screen, honoring reduced motion. */
internal fun launchFadeMillis(reduceMotion: Boolean): Int = if (reduceMotion) 0 else 400

/** HD-43: only an incomplete launch waits, and never when motion is reduced. */
internal fun shouldHoldLaunch(completed: Boolean, reduceMotion: Boolean): Boolean =
    !completed && !reduceMotion

/**
 * HD-43: reduced motion follows the system animator duration scale. A missing
 * or unreadable setting keeps the normal animation instead of failing.
 */
internal fun reduceMotionEnabled(context: android.content.Context): Boolean =
    runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    }.getOrDefault(false)

/**
 * HD-37: memory-only UI state that survives rotation but is never written to
 * Android's saved-instance-state bundle. The private Vault drafts live here
 * only until they are saved, explicitly discarded, or the app locks; per-tab
 * list positions are not sensitive and simply keep each field screen where the
 * user left it.
 */
class FieldMemory : ViewModel() {
    var journalTitle by mutableStateOf("")
    var journalBody by mutableStateOf("")
    var pinTitle by mutableStateOf("")
    var pinLat by mutableStateOf("")
    var pinLon by mutableStateOf("")
    var pinSecret by mutableStateOf(false)
    var vaultSearch by mutableStateOf("")
    var draftNotice by mutableStateOf<String?>(null)
    // HD-39: categories seen this session. Memory only and never saved, but
    // it keeps the Survival menu stable while search results change.
    var survivalCategories by mutableStateOf<List<String>>(emptyList())

    private val tabLists = mutableMapOf<String, LazyListState>()

    val journalHasDraft: Boolean get() = journalTitle.isNotBlank() || journalBody.isNotBlank()
    val pinHasDraft: Boolean get() = pinTitle.isNotBlank() || pinLat.isNotBlank() || pinLon.isNotBlank()
    val hasDraft: Boolean get() = journalHasDraft || pinHasDraft

    /** Non-sensitive scroll position, independent per tab. */
    fun scrollState(tab: String): LazyListState = tabLists.getOrPut(tab) { LazyListState() }

    fun noteSurvivalCategories(guides: List<SurvivalGuide>) {
        val merged = (survivalCategories + guides.map { it.category }).distinct().sorted()
        if (merged != survivalCategories) survivalCategories = merged
    }

    fun clearJournal() {
        journalTitle = ""
        journalBody = ""
    }

    fun clearPin() {
        pinTitle = ""
        pinLat = ""
        pinLon = ""
        pinSecret = false
    }

    /** Lock or decoy policy: private text must not linger in memory. */
    fun purgeOnLock() {
        if (hasDraft) draftNotice = "Unsaved Vault drafts were discarded when the app locked."
        clearJournal()
        clearPin()
    }

    fun discardJournal() {
        clearJournal()
        draftNotice = "Journal draft discarded."
    }

    fun discardPin() {
        clearPin()
        draftNotice = "Pin draft discarded."
    }

    fun dismissNotice() {
        draftNotice = null
    }
}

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
    // HD-07: full-screen map hides the app bars; leaving the map restores them.
    var mapFullScreen by rememberSaveable { mutableStateOf(false) }
    // HD-27: the real recorder state, visible on every tab.
    val trackRecording by TrackRecordingService.isRecording.collectAsStateWithLifecycle()
    val trackRecordingPaused by TrackRecordingService.isPaused.collectAsStateWithLifecycle()
    val trackDroppedFixes by TrackRecordingService.droppedFixes.collectAsStateWithLifecycle()
    LaunchedEffect(tab) { if (tab != "Map") mapFullScreen = false }
    val uiContext = LocalContext.current
    // HD-43: the launch hold runs once and the completed flag is saved across
    // activity recreation, so a rotation does not replay the branded delay.
    // Reduced motion (the system animation scale is off) skips it entirely;
    // otherwise the hold ends as soon as the offline reference is ready, and
    // never lasts longer than the brand beat.
    var launching by rememberSaveable { mutableStateOf(true) }
    val reduceMotion = remember { reduceMotionEnabled(uiContext) }
    val launchStartedAt = remember { SystemClock.elapsedRealtime() }
    val waitedForLaunch = remember { launching }
    LaunchedEffect(Unit) {
        if (shouldHoldLaunch(launching, reduceMotion)) {
            withTimeoutOrNull(launchHoldMillis(reduceMotion)) {
                snapshotFlow { !state.referenceLoading }.first { it }
            }
        }
        launching = false
        if (BuildConfig.DEBUG && waitedForLaunch) {
            Log.d(
                "HuntingDogLaunch",
                "launch screen ended after ${SystemClock.elapsedRealtime() - launchStartedAt} ms " +
                    "(reduceMotion=$reduceMotion)"
            )
        }
    }
    var meshSheet by rememberSaveable { mutableStateOf(false) }
    var settingsDrawerOpen by rememberSaveable { mutableStateOf(false) }
    var showGlobalSettings by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = mapFullScreen && !settingsDrawerOpen && !showGlobalSettings) { mapFullScreen = false }
    BackHandler(enabled = settingsDrawerOpen) { settingsDrawerOpen = false }
    BackHandler(enabled = showGlobalSettings) { showGlobalSettings = false }
    // HD-37: the browser URL is public reference text, not private draft
    // state, so rotation can reopen the same page. Empty means closed.
    var dnrUrl by rememberSaveable { mutableStateOf("") }
    // HD-39: the category and expanded guides are non-sensitive and are
    // restored after rotation, together with the search text.
    var survivalCategory by rememberSaveable { mutableStateOf(SurvivalCategories.ALL) }
    var survivalMenuExpanded by remember { mutableStateOf(false) }
    val guideExpansionSaver = listSaver<Set<String>, String>(
        save = { it.toList() },
        restore = { it.toSet() }
    )
    var expandedGuideIds by rememberSaveable(stateSaver = guideExpansionSaver) {
        mutableStateOf(emptySet<String>())
    }
    // HD-38: the Atlas search is ordinary (non-private) UI state.
    var atlasSearch by rememberSaveable { mutableStateOf("") }
    // HD-40: one segmented collection view instead of two long stacked lists.
    var vaultView by rememberSaveable { mutableStateOf(VAULT_VIEW_PINS) }
    var vaultAddOpen by rememberSaveable { mutableStateOf(false) }
    var discardConfirm by rememberSaveable { mutableStateOf(false) }
    // HD-13: deletion asks first, naming the exact record. Cancel keeps the
    // surrounding list/edit context; nothing is removed on a failed write.
    var pendingJournalDelete by remember { mutableStateOf<JournalEntry?>(null) }
    var pendingPinDelete by remember { mutableStateOf<VaultPin?>(null) }
    // HD-37: private drafts and per-tab scroll live in a ViewModel, so they
    // survive rotation while staying out of saved-instance state. Locking the
    // app purges the drafts.
    val memory: FieldMemory = viewModel()
    LaunchedEffect(lockState.mode) {
        if (lockState.mode == AppLockMode.LOCKED || lockState.mode == AppLockMode.OBSCURED) {
            memory.purgeOnLock()
        }
    }
    // HD-36: focus returns to the Tune trigger when the drawer closes and
    // moves into the drawer when it opens. No request is made on first
    // composition, and none while the lock screen replaces the content.
    val tuneFocus = remember { FocusRequester() }
    val drawerFocus = remember { FocusRequester() }
    var drawerWasOpen by remember { mutableStateOf(false) }
    val contentVisible = lockState.mode == AppLockMode.DISABLED || lockState.mode == AppLockMode.UNLOCKED
    LaunchedEffect(settingsDrawerOpen, showGlobalSettings, contentVisible) {
        if (!contentVisible) return@LaunchedEffect
        if (settingsDrawerOpen) {
            drawerWasOpen = true
            drawerFocus.requestFocus()
        } else if (drawerWasOpen) {
            drawerWasOpen = false
            if (!showGlobalSettings) tuneFocus.requestFocus()
        }
    }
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
        verification?.let {
            redLight = it.night
            if (it.tab == "Settings") {
                // HD-26: /settings must open the real global settings
                // hierarchy, not just switch the banner string.
                showGlobalSettings = true
            } else {
                showGlobalSettings = false
                tab = it.tab
            }
        }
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
    // HD-39: the query is restored after process death while the model's guide
    // list is not, so re-apply it once to keep text and results in sync. This is
    // a no-op when the ViewModel already holds the filtered list.
    LaunchedEffect(Unit) {
        if (search.isNotBlank()) model.searchSurvival(search)
    }
    // HD-39: keep every category seen this session so the menu cannot shrink
    // under an active search.
    LaunchedEffect(state.guides) { memory.noteSurvivalCategories(state.guides) }
    val bannerTopPadding = androidx.compose.foundation.layout.WindowInsets
        .statusBars.asPaddingValues().calculateTopPadding()
    val tabs = listOf(
        "Map" to (Icons.Rounded.Map to Icons.Outlined.Map),
        "Atlas" to (Icons.Rounded.MenuBook to Icons.Outlined.MenuBook),
        "Survival" to (Icons.Rounded.LocalFireDepartment to Icons.Outlined.LocalFireDepartment),
        "Vault" to (Icons.Rounded.Lock to Icons.Outlined.Lock)
    )

    HuntingDogTheme(nightVisionMode = redLight, darkTheme = dark) {
      // HD-34: system bars and the window background follow the same mode as
      // the theme, including after a style change or a permission return.
      SystemBars(redLight = redLight, darkTheme = dark)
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
        else -> Crossfade(
            targetState = launching,
            animationSpec = tween(launchFadeMillis(reduceMotion)),
            label = "launch-fade"
        ) { isLaunching ->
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
            Column {
                // Unified banner lives in the topBar slot so Scaffold applies the
                // status-bar inset correctly (content-drawn banners sit under the
                // status bar and their tap targets miss). No separate strip.
                if (!mapFullScreen) AppBanner(
                    tab = tab,
                    night = redLight,
                    onOpenGlobalSettings = { showGlobalSettings = true },
                    onOpenDrawer = { settingsDrawerOpen = true },
                    topPadding = bannerTopPadding,
                    tuneModifier = Modifier.focusRequester(tuneFocus)
                )
                // HD-27: recorder state and Stop stay reachable without the
                // dashboard, on every tab.
                RecordingBanner(
                    recording = trackRecording,
                    paused = trackRecordingPaused,
                    droppedFixes = trackDroppedFixes,
                    onStop = { TrackRecordingService.stopRecording(uiContext) }
                )
            }
        }, bottomBar = {
            if (!mapFullScreen) ShortNavigationBar {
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
                activityId = activityId,
                fullScreen = mapFullScreen,
                onToggleFullScreen = { mapFullScreen = !mapFullScreen }
            )
            else Column(Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(
                    state = memory.scrollState(tab),
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                state.actionError?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                when (tab) {
                    "Atlas" -> {
                        item { Text("Minnesota reference seed — not harvest clearance. Applicability dates are unverified seed metadata.") }
                        item {
                            OutlinedTextField(
                                value = atlasSearch,
                                onValueChange = { atlasSearch = it },
                                label = { Text("Search regulations and public lands") },
                                singleLine = true,
                                trailingIcon = {
                                    if (atlasSearch.isNotEmpty()) {
                                        IconButton(onClick = { atlasSearch = "" }) {
                                            Icon(Icons.Default.Close, contentDescription = "Clear Atlas search")
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (state.referenceLoading) item { LoadingRadar() }
                        state.referenceError?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                        if (!state.referenceLoading && state.referenceError == null) {
                            val visibleRegulations = ReferenceSearch.regulations(state.regulations, atlasSearch)
                            val visibleLands = ReferenceSearch.lands(state.lands, atlasSearch)
                            if (visibleRegulations.isEmpty() && visibleLands.isEmpty()) {
                                item {
                                    Text(
                                        if (atlasSearch.isBlank()) "No regulations in this pack. Verify with MN DNR."
                                        else "No matches for \"$atlasSearch\" in this offline pack."
                                    )
                                }
                            }
                            if (visibleRegulations.isNotEmpty()) {
                                item { ReferenceSectionHeader("Regulations", visibleRegulations.size) }
                                items(visibleRegulations, key = { it.id }) { regulation ->
                                    AtlasRegulationCard(regulation) { dnrUrl = regulation.sourceUrl }
                                }
                            }
                            item {
                                CyberdeckButton(
                                    style = CyberdeckButtonStyle.Ghost,
                                    onClick = { dnrUrl = AtlasRepository.LAKEFINDER_URL }
                                ) { Text("MN DNR LakeFinder (online)") }
                            }
                            if (visibleLands.isNotEmpty()) {
                                item { ReferenceSectionHeader("Public lands", visibleLands.size) }
                                items(visibleLands, key = { it.id }) { land -> AtlasLandCard(land) }
                            }
                        }
                    }
                    "Survival" -> {
                        item { Text("Offline reference only. Seek emergency help when available; this seed is not medical advice.") }
                        item { OutlinedTextField(
                            value = search, onValueChange = { search = it; model.searchSurvival(it) },
                            label = { Text("Search survival guides") },
                            singleLine = true,
                            trailingIcon = {
                                if (search.isNotEmpty()) {
                                    IconButton(onClick = { search = ""; model.searchSurvival("") }) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear survival search")
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.referenceLoading && state.referenceError == null
                        ) }
                        item {
                            Box {
                                // HD-39: the whole row opens the menu, not only
                                // the arrow, and a retained category can always
                                // be cleared from here.
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.fillMaxWidth().clickable(
                                        role = Role.Button,
                                        onClickLabel = "Choose survival category"
                                    ) { survivalMenuExpanded = true }
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text("Category", style = MaterialTheme.typography.labelMedium)
                                            Text(survivalCategory, style = MaterialTheme.typography.bodyLarge)
                                        }
                                        if (survivalCategory != SurvivalCategories.ALL) {
                                            IconButton(onClick = { survivalCategory = SurvivalCategories.ALL }) {
                                                Icon(Icons.Default.Close, contentDescription = "Clear survival category")
                                            }
                                        }
                                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
                                    }
                                }
                                DropdownMenu(
                                    expanded = survivalMenuExpanded,
                                    onDismissRequest = { survivalMenuExpanded = false }
                                ) {
                                    // HD-39: the retained category stays in the
                                    // menu even when the current results no
                                    // longer contain it; categories seen this
                                    // session stay listed too.
                                    SurvivalCategories.menu(
                                        memory.survivalCategories + state.guides.map { it.category },
                                        survivalCategory
                                    ).forEach { option ->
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
                        if (search.isNotBlank() || survivalCategory != SurvivalCategories.ALL) {
                            item {
                                // HD-39: one tap clears both filters and returns
                                // the full 14-guide list.
                                CyberdeckButton(
                                    style = CyberdeckButtonStyle.Ghost,
                                    onClick = {
                                        search = ""
                                        survivalCategory = SurvivalCategories.ALL
                                        model.searchSurvival("")
                                    }
                                ) { Text("Clear search and category") }
                            }
                        }
                        if (state.referenceLoading) item { CircularProgressIndicator() }
                        state.referenceError?.let { item { Text(it) } }
                        val visibleGuides = SurvivalCategories.filter(state.guides, survivalCategory)
                        if (!state.referenceLoading && state.referenceError == null && visibleGuides.isEmpty()) {
                            item { Text("No matching guides.") }
                        }
                        items(visibleGuides, key = { it.id }) { guide ->
                            SurvivalGuideCard(
                                guide = guide,
                                expanded = guide.id in expandedGuideIds,
                                onToggle = {
                                    expandedGuideIds = if (guide.id in expandedGuideIds) {
                                        expandedGuideIds - guide.id
                                    } else {
                                        expandedGuideIds + guide.id
                                    }
                                }
                            )
                        }
                    }
                    "Vault" -> {
                        item { Text("Private encrypted vault. Secret fishing spots are never mesh-exportable.") }
                        item {
                            // HD-40: the Mesh entry stays visible and says
                            // what travels over it.
                            CyberdeckButton(onClick = { meshSheet = true }) {
                                Text("Sovereign Mantle Mesh • encrypted peer sync")
                            }
                        }
                        item {
                            // HD-40: transfer is a migration job, not the
                            // first thing every visit needs; it starts folded.
                            SettingsFold(
                                "Encrypted transfer",
                                "Back up or move the vault (.hdvault) • collapsed by default"
                            ) {
                                VaultTransferSection(model)
                            }
                        }
                        if (state.vaultLoading) item { LoadingRadar() }
                        state.vaultError?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                        if (!state.vaultLoading && state.vaultError == null) {
                            memory.draftNotice?.let { notice ->
                                item {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            notice,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f)
                                        )
                                        CyberdeckButton(
                                            style = CyberdeckButtonStyle.Ghost,
                                            onClick = { memory.dismissNotice() }
                                        ) { Text("Dismiss") }
                                    }
                                }
                            }
                            item {
                                // HD-40: two collections as segmented views
                                // with counts instead of one long stack.
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = vaultView == VAULT_VIEW_PINS,
                                        onClick = { vaultView = VAULT_VIEW_PINS },
                                        label = { Text("Saved pins (${state.pins.size})") }
                                    )
                                    FilterChip(
                                        selected = vaultView == VAULT_VIEW_JOURNAL,
                                        onClick = { vaultView = VAULT_VIEW_JOURNAL },
                                        label = { Text("Journal (${state.journal.size})") }
                                    )
                                }
                            }
                            item {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = memory.vaultSearch,
                                        onValueChange = { memory.vaultSearch = it },
                                        label = { Text(if (vaultView == VAULT_VIEW_PINS) "Search saved pins" else "Search journal") },
                                        singleLine = true,
                                        trailingIcon = {
                                            if (memory.vaultSearch.isNotEmpty()) {
                                                IconButton(onClick = { memory.vaultSearch = "" }) {
                                                    Icon(Icons.Default.Close, contentDescription = "Clear Vault search")
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    // HD-40: exactly one Add action, scoped to
                                    // the collection currently in view.
                                    CyberdeckButton(onClick = {
                                        memory.dismissNotice()
                                        vaultAddOpen = true
                                    }) { Text("Add") }
                                }
                            }
                            if (vaultView == VAULT_VIEW_PINS) {
                                val visiblePins = state.pins.filter {
                                    ReferenceSearch.matches(memory.vaultSearch, it.title, it.type.name, it.visibility.name)
                                }
                                if (visiblePins.isEmpty()) {
                                    item {
                                        Text(
                                            if (state.pins.isEmpty()) "No private pins yet."
                                            else "No saved pins match \"${memory.vaultSearch}\"."
                                        )
                                    }
                                }
                                items(visiblePins, key = { "pin-${it.id}" }) { pin ->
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
                            } else {
                                val visibleJournal = state.journal.filter {
                                    ReferenceSearch.matches(memory.vaultSearch, it.title, it.body)
                                }
                                if (visibleJournal.isEmpty()) {
                                    item {
                                        Text(
                                            if (state.journal.isEmpty()) "No journal entries yet."
                                            else "No journal entries match \"${memory.vaultSearch}\"."
                                        )
                                    }
                                }
                                items(visibleJournal, key = { "journal-${it.id}" }) { entry ->
                                    FieldCard {
                                        Text(entry.title, style = MaterialTheme.typography.titleMedium)
                                        Text(entry.body)
                                        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { pendingJournalDelete = entry }) { Text("Delete entry") }
                                    }
                                }
                            }
                        }
                    }
                }
                item { Text("", modifier = Modifier.padding(bottom = 8.dp)) }
                }
            }
        }
        if (vaultAddOpen && discardConfirm) {
            // HD-37: destructive discard is named before it happens.
            val pinDraft = vaultView == VAULT_VIEW_PINS
            val draftName = (if (pinDraft) memory.pinTitle else memory.journalTitle).ifBlank { "Untitled" }
            AlertDialog(
                onDismissRequest = { discardConfirm = false },
                title = { Text("Discard draft?") },
                text = {
                    Text("\"$draftName\" and the rest of this draft will be lost. Saved Vault records are not affected.")
                },
                confirmButton = {
                    CyberdeckButton(
                        style = CyberdeckButtonStyle.Ghost,
                        onClick = {
                            if (pinDraft) memory.discardPin() else memory.discardJournal()
                            discardConfirm = false
                            vaultAddOpen = false
                        }
                    ) { Text("Discard") }
                },
                dismissButton = {
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { discardConfirm = false }) {
                        Text("Keep editing")
                    }
                }
            )
        } else if (vaultAddOpen) {
            // HD-37/HD-40: one Add action, scoped to the visible collection.
            // The text lives in FieldMemory, so rotation keeps it but a lock or
            // an explicit Discard clears it.
            val addingPin = vaultView == VAULT_VIEW_PINS
            AlertDialog(
                onDismissRequest = { vaultAddOpen = false },
                title = { Text(if (addingPin) "New private pin" else "New journal entry") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (addingPin) {
                            OutlinedTextField(
                                value = memory.pinTitle,
                                onValueChange = { memory.pinTitle = it },
                                label = { Text("Pin title") }
                            )
                            OutlinedTextField(
                                value = memory.pinLat,
                                onValueChange = { memory.pinLat = it },
                                label = { Text("Latitude") }
                            )
                            OutlinedTextField(
                                value = memory.pinLon,
                                onValueChange = { memory.pinLon = it },
                                label = { Text("Longitude") }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Secret fishing spot")
                                Switch(memory.pinSecret, { memory.pinSecret = it })
                            }
                        } else {
                            OutlinedTextField(
                                value = memory.journalTitle,
                                onValueChange = { memory.journalTitle = it },
                                label = { Text("Journal title") }
                            )
                            OutlinedTextField(
                                value = memory.journalBody,
                                onValueChange = { memory.journalBody = it },
                                label = { Text("Journal notes") }
                            )
                        }
                        Text(
                            "Drafts stay in memory only: they survive rotation, but a lock discards them.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        state.actionError?.let { error ->
                            Text(error, color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
                confirmButton = {
                    CyberdeckButton(
                        enabled = if (addingPin) {
                            memory.pinTitle.isNotBlank() && memory.pinLat.isNotBlank() && memory.pinLon.isNotBlank()
                        } else {
                            memory.journalTitle.isNotBlank() && memory.journalBody.isNotBlank()
                        },
                        onClick = {
                            if (addingPin) {
                                model.addPin(memory.pinTitle, memory.pinLat, memory.pinLon, memory.pinSecret) {
                                    memory.clearPin()
                                    vaultAddOpen = false
                                }
                            } else {
                                model.addJournal(memory.journalTitle, memory.journalBody) {
                                    memory.clearJournal()
                                    vaultAddOpen = false
                                }
                            }
                        }
                    ) { Text("Save") }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CyberdeckButton(
                            style = CyberdeckButtonStyle.Ghost,
                            onClick = { discardConfirm = true }
                        ) { Text("Discard") }
                        CyberdeckButton(
                            style = CyberdeckButtonStyle.Ghost,
                            onClick = { vaultAddOpen = false }
                        ) { Text("Keep draft") }
                    }
                }
            )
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
        if (dnrUrl.isNotEmpty()) DnrMiniBrowserScreen(dnrUrl, nightVisionMode = redLight) { dnrUrl = "" }
        // HD-36: no edge-swipe strip. The drawer opens from the visible Tune
        // action and closes with its Close button, the scrim, or Back, so it
        // cannot compete with the system gesture edges or list scrolling.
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
                        onClose = { settingsDrawerOpen = false },
                        closeModifier = Modifier.focusRequester(drawerFocus)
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

/**
 * HD-34: one resolved appearance for the window and both system bars.
 * [windowBackground], [statusBar] and [navigationBar] are ARGB ints;
 * [darkIcons] means dark status/navigation icons for a light surface.
 */
internal data class SystemBarStyle(
    val windowBackground: Int,
    val statusBar: Int,
    val navigationBar: Int,
    val darkIcons: Boolean
)

/**
 * HD-34: red-light wins over the light/dark preference. Its bars stay
 * near-black with light icons even when the light theme is selected - a
 * white bar with dark icons is exactly the bright exception red-light mode
 * must not have. The normal light theme keeps dark icons on its light
 * surface, and the dark theme keeps light icons on the field background.
 * The colors mirror the theme's background roles (RedLightNightColors,
 * FieldDarkColors, FieldLightColors in HuntingDogTheme.kt).
 */
internal fun systemBarStyle(redLight: Boolean, darkTheme: Boolean): SystemBarStyle = when {
    redLight -> SystemBarStyle(
        windowBackground = 0xFF050000.toInt(),
        statusBar = 0xFF050000.toInt(),
        navigationBar = 0xFF050000.toInt(),
        darkIcons = false
    )
    darkTheme -> SystemBarStyle(
        windowBackground = 0xFF0E1410.toInt(),
        statusBar = 0xFF0E1410.toInt(),
        navigationBar = 0xFF0E1410.toInt(),
        darkIcons = false
    )
    else -> SystemBarStyle(
        windowBackground = 0xFFF4F8F3.toInt(),
        statusBar = 0xFFF4F8F3.toInt(),
        navigationBar = 0xFFF4F8F3.toInt(),
        darkIcons = true
    )
}

/**
 * HD-34: the last appearance the app applied. MainActivity re-asserts it when
 * a permission dialog or the splash handoff returns focus.
 */
internal object SystemBarAppearance {
    @Volatile
    var current: SystemBarStyle = systemBarStyle(redLight = false, darkTheme = true)
}

/**
 * HD-34: paints the window background and both system bars and sets the icon
 * polarity. Bar colors are legacy on API 35+ (edge-to-edge ignores them), but
 * the icon appearance and the window background still decide what is seen
 * behind the bars, so the same call stays correct on every API level. The
 * platform's own contrast scrim is turned off because the colors are already
 * theme-owned.
 */
@Suppress("DEPRECATION")
internal fun applySystemBarStyle(window: Window, style: SystemBarStyle) {
    SystemBarAppearance.current = style
    window.setBackgroundDrawable(ColorDrawable(style.windowBackground))
    window.statusBarColor = style.statusBar
    window.navigationBarColor = style.navigationBar
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        // Red-light and dark own their dark surface, so no platform scrim can
        // come back bright there. The light theme keeps the platform contrast
        // so its dark icons stay readable over arbitrary content.
        window.isStatusBarContrastEnforced = style.darkIcons
        window.isNavigationBarContrastEnforced = style.darkIcons
    }
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = style.darkIcons
        isAppearanceLightNavigationBars = style.darkIcons
    }
}

/** HD-34: finds the hosting Activity through the themed context wrappers. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * HD-34: applies the system-bar appearance and re-applies it whenever the
 * app resumes, so returning from a permission dialog cannot leave the
 * platform default (bright) bars behind.
 */
@Composable
private fun SystemBars(redLight: Boolean, darkTheme: Boolean) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(activity, owner, redLight, darkTheme) {
        val window = activity?.window
        if (window == null) {
            onDispose { }
        } else {
            applySystemBarStyle(window, systemBarStyle(redLight, darkTheme))
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    applySystemBarStyle(window, SystemBarAppearance.current)
                }
            }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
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
    onClose: () -> Unit,
    closeModifier: Modifier = Modifier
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
                modifier = closeModifier,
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
                    Text("GNSS: ${telemetry.gnssState} • satellites used: ${telemetry.satellitesUsed}. The track recorder keeps the location listener while recording in the background (foreground service); coarse network fixes are used only when fine location is not granted.")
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
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
    // HD-36: the Tune trigger owns the FocusRequester that gets focus back
    // when the drawer closes.
    tuneModifier: Modifier = Modifier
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
                modifier = tuneModifier,
                icon = Icons.Rounded.Tune,
                contentDescription = "Open Settings"
            )
        }
    }
}

/**
 * HD-27: the recording-automation opt-in/opt-out surface. Automation is off
 * until the user turns it on here; while off, the exported
 * `com.huntingdog.api.ACTION_TRACK_RECORD_*` intents are refused by the
 * service. Turning it off also stops a live recording that an outside app
 * started (an in-app recording is left alone). In-app recording controls
 * never depend on this switch.
 */
@Composable
private fun RecordingAutomationSettings() {
    val context = LocalContext.current
    val directory = remember(context) { context.applicationContext.noBackupFilesDir }
    var granted by remember(directory) {
        mutableStateOf(RecordingAutomationConsentStore.load(directory))
    }
    var saveError by remember { mutableStateOf<String?>(null) }
    val recording by TrackRecordingService.isRecording.collectAsStateWithLifecycle()
    val automationStarted by TrackRecordingService.automationStarted.collectAsStateWithLifecycle()
    Text("Recording automation", style = MaterialTheme.typography.titleMedium)
    Row(
        Modifier.fillMaxWidth().toggleable(value = granted, role = Role.Switch) { next ->
            val saved = runCatching {
                RecordingAutomationConsentStore.save(directory, next)
            }.isSuccess
            if (saved) {
                granted = next
                saveError = null
                // Opting out ends an automation-started recording now, not
                // just future automation commands.
                if (!next && recording && automationStarted) {
                    TrackRecordingService.stopRecording(context)
                }
            } else {
                saveError = "Could not save the recording automation setting."
            }
        },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Allow other apps to control track recording")
        Spacer(Modifier.weight(1f))
        Switch(checked = granted, onCheckedChange = null)
    }
    Text(
        if (granted) {
            "On: other apps (for example Tasker) can start, pause, resume, stop, " +
                "or partially save a track recording. Any installed app can send " +
                "these commands; there is no per-app approval."
        } else {
            "Off (default): other apps cannot start, pause, resume, stop, or " +
                "partially save a track recording. Commands from automation apps " +
                "are refused until you turn this on."
        }
    )
    Text(
        "Recording in the app is unaffected either way. While recording, the " +
            "recorder runs as a foreground service and keeps using GPS in the " +
            "background until you stop it; the recording banner and its Stop " +
            "control stay visible on every tab. Coarse network location is used " +
            "only for the live position when fine location is not granted — the " +
            "track recorder itself records GPS fixes. If notifications are " +
            "denied, the recording notification may not appear, but the in-app " +
            "banner still shows the real recording state."
    )
    saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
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
    Surface(
        Modifier.fillMaxSize().semantics {
            // HD-26: the /settings verification deep link lands on this real
            // hierarchy, and the physical QA harness reads the same state
            // string here that it reads on the tab screens.
            if (BuildConfig.DEBUG) {
                contentDescription = "HuntingDog verify tab=settings night=${if (redLight) 1 else 0}"
            }
        },
        color = MaterialTheme.colorScheme.background
    ) {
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
                // HD-27: recording automation consent. Off by default; the
                // exported recording intents are refused until the user opts
                // in here. Scope and the corrected location explanation are
                // stated where the decision is made, not buried in diagnostics.
                RecordingAutomationSettings()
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

// HD-38: the Atlas is a browsable reference, not a wall of raw metadata.
// Every card leads with what it covers and how far it can be trusted; source
// links stay one tap away; dates, notes and URLs move behind Details.

@Composable
private fun ReferenceSectionHeader(title: String, count: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$title ($count)",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun AtlasRegulationCard(regulation: ReferenceRegulation, onOpenSource: () -> Unit) {
    var details by rememberSaveable(regulation.id) { mutableStateOf(false) }
    FieldCard {
        Text(regulation.title, style = MaterialTheme.typography.titleMedium)
        Text(regulation.statusLabel, color = MaterialTheme.colorScheme.error)
        Text("Jurisdiction: ${regulation.scope}")
        Text(regulation.limits)
        Text(
            "Review status: ${regulation.verificationStatus} • Limitations apply",
            style = MaterialTheme.typography.bodySmall
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onOpenSource) {
                Text("Official source")
            }
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { details = !details }) {
                Text(if (details) "Hide details" else "Details")
            }
        }
        if (details) {
            Text("Effective range (unverified): ${regulation.effectiveFrom} – ${regulation.effectiveTo}")
            Text("Notes: ${regulation.notes}")
            Text(
                "Raw source: ${regulation.sourceUrl}",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun AtlasLandCard(land: PublicLand) {
    var details by rememberSaveable(land.id) { mutableStateOf(false) }
    FieldCard {
        Text(land.name, style = MaterialTheme.typography.titleMedium)
        Text("Agency: ${land.agency}")
        Text("Verify access and closures before you go.", style = MaterialTheme.typography.bodySmall)
        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { details = !details }) {
            Text(if (details) "Hide details" else "Details")
        }
        if (details) {
            Text(land.notes)
            Text(
                "Center: ${land.centerLat}, ${land.centerLon}",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun SurvivalGuideCard(guide: SurvivalGuide, expanded: Boolean, onToggle: () -> Unit) {
    FieldCard {
        // HD-39: the whole row is the expander; the icon repeats the same
        // action with a guide-specific label for TalkBack and switch access.
        Column(
            Modifier.fillMaxWidth().clickable(
                role = Role.Button,
                onClickLabel = if (expanded) "Collapse ${guide.title}" else "Expand ${guide.title}"
            ) { onToggle() }
        ) {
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
                    onClick = onToggle,
                    icon = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse guide: ${guide.title}" else "Expand guide: ${guide.title}"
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
/** HD-27: recorder state and stop control, independent of any tab's dashboard. */
@Composable
private fun RecordingBanner(recording: Boolean, paused: Boolean, droppedFixes: Int, onStop: () -> Unit) {
    if (!recording) return
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (paused) "Track recording paused" else "Recording track",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        // HD-04: a fix accepted in memory but not written durably is counted,
        // never silently lost.
        if (droppedFixes > 0) {
            Text(
                "$droppedFixes fix(es) not saved",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onStop) { Text("Stop") }
    }
}

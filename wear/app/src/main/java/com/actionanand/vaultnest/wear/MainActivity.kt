package com.actionanand.vaultnest.wear

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.wear.compose.foundation.BasicSwipeToDismissBox
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var repository: WatchVaultRepository
    private var locked by mutableStateOf(true)
    private var repositoryRevision by mutableStateOf(0)
    private var revealSession by mutableStateOf<Int?>(null)
    private var nextRevealSession = 0
    private val repositoryListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        repositoryRevision++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        repository = WatchVaultRepository.getInstance(applicationContext)
        setContent {
            val currentRevision = repositoryRevision
            val entryRevision by repository.entryRevision.collectAsState()
            var accessState by remember { mutableStateOf<WatchAccessState?>(null) }
            var localSetupStarted by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(currentRevision, entryRevision) {
                accessState = withContext(Dispatchers.IO) { repository.accessState() }
            }
            val access = accessState
            VaultNestWearTheme {
                when {
                    access == null -> WearScrollableScaffold { item { Text("Opening Vault Nest…") } }
                    !access.configured && !localSetupStarted -> StandaloneOnboardingScreen(
                        onSetUpOnWatch = { localSetupStarted = true },
                    )
                    !access.hasPin && (localSetupStarted || access.requiresPin) -> PinSetupScreen(
                        repository,
                        settingUpLocalVault = localSetupStarted,
                    ) {
                        accessState = WatchAccessState(configured = true, hasPin = true, requiresPin = true)
                        locked = false
                        localSetupStarted = false
                    }
                    access.requiresPin && locked -> PinUnlockScreen(repository) {
                        locked = false
                    }
                    else -> VaultScreen(
                        repository = repository,
                        repositoryRevision = currentRevision,
                        hasPin = access.hasPin,
                        unlocked = !locked,
                        revealSession = revealSession,
                        onSetUpPin = { localSetupStarted = true },
                        onLock = { locked = true },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        revealSession = ++nextRevealSession
        repositoryRevision++
    }

    override fun onPause() {
        revealSession = null
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        repository.registerChangeListener(repositoryListener)
    }

    override fun onStop() {
        repository.unregisterChangeListener(repositoryListener)
        locked = true
        super.onStop()
    }
}

@Composable
private fun StandaloneOnboardingScreen(onSetUpOnWatch: () -> Unit) {
    val scrollState = rememberScrollState()
    Scaffold(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scrollState = scrollState) },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val smallRound = maxWidth < 210.dp
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(scrollState)
                    .heightIn(min = maxHeight)
                    .padding(top = if (smallRound) 19.dp else 30.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(
                    if (smallRound) 2.dp else 4.dp,
                    Alignment.CenterVertically,
                ),
            ) {
                Image(
                    painter = painterResource(R.drawable.vault_nest_brand),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                )
                Text("Vault Nest", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Save passwords here.\nNo phone needed.",
                    modifier = Modifier.widthIn(max = 152.dp),
                    textAlign = TextAlign.Center,
                    fontSize = 12.sp,
                )
                Chip(
                    modifier = Modifier.widthIn(max = if (smallRound) 126.dp else 136.dp).fillMaxWidth(),
                    onClick = onSetUpOnWatch,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    label = {
                        Text(
                            "Set up on this watch",
                            modifier = Modifier.fillMaxWidth(),
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun VaultNestWearTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colors = MaterialTheme.colors.copy(
            primary = Color(0xFFBFEA78),
            onPrimary = Color(0xFF102107),
            background = Color.Black,
            surface = Color(0xFF171717),
            onSurface = Color(0xFFF4F4F4),
        ),
        content = content,
    )
}

@Composable
private fun WearScrollableScaffold(
    initialCenterItemIndex: Int = 0,
    content: ScalingLazyListScope.() -> Unit,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = initialCenterItemIndex)
    Scaffold(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        timeText = { TimeText() },
        positionIndicator = {
            PositionIndicator(scalingLazyListState = listState)
        },
    ) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
private fun PinSetupScreen(
    repository: WatchVaultRepository,
    settingUpLocalVault: Boolean,
    onComplete: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var firstPin by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var message by remember {
        mutableStateOf(
            if (settingUpLocalVault) "Create a 4–6 digit Watch PIN to save passwords on this watch."
            else "Create a 4–6 digit Watch PIN",
        )
    }
    var busy by remember { mutableStateOf(false) }
    PinPad(
        title = "Set Watch PIN",
        message = message,
        pinLength = pin.length,
        busy = busy,
        onDigit = { digit -> if (!busy && pin.length < 6) pin += digit },
        onDelete = { if (!busy && pin.isNotEmpty()) pin = pin.dropLast(1) },
        onSubmit = {
            if (busy) {
                Unit
            } else if (pin.length !in 4..6) {
                message = "Use 4 to 6 digits"
            } else if (firstPin.isEmpty()) {
                firstPin = pin
                pin = ""
                message = "Enter the same PIN again"
            } else if (pin != firstPin) {
                firstPin = ""
                pin = ""
                message = "PINs did not match. Start again."
            } else {
                val confirmedPin = pin
                busy = true
                message = "Saving Watch PIN…"
                scope.launch {
                    val saved = runCatching {
                        withContext(Dispatchers.Default) { repository.setupPin(confirmedPin) }
                    }
                    busy = false
                    saved.fold(
                        onSuccess = { onComplete() },
                        onFailure = {
                            firstPin = ""
                            pin = ""
                            message = "PIN setup failed. Try again."
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun PinUnlockScreen(repository: WatchVaultRepository, onUnlocked: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("Enter Watch PIN") }
    var busy by remember { mutableStateOf(false) }
    PinPad(
        title = "Vault Nest",
        message = message,
        pinLength = pin.length,
        busy = busy,
        onDigit = { digit -> if (!busy && pin.length < 6) pin += digit },
        onDelete = { if (!busy && pin.isNotEmpty()) pin = pin.dropLast(1) },
        onSubmit = {
            if (!busy) {
                val submittedPin = pin
                pin = ""
                busy = true
                message = "Checking PIN…"
                scope.launch {
                    val verification = runCatching {
                        withContext(Dispatchers.Default) { repository.verifyPin(submittedPin) }
                    }
                    busy = false
                    verification.fold(
                        onSuccess = { result ->
                            when {
                                result.success -> onUnlocked()
                                result.waitMillis > 0 -> {
                                    message = "Try again in ${maxOf(1, result.waitMillis / 1000)} seconds"
                                }
                                else -> message = "Incorrect PIN"
                            }
                        },
                        onFailure = { message = "PIN could not be checked. Try again." },
                    )
                }
            }
        },
    )
}

@Composable
private fun PinPad(
    title: String,
    message: String,
    pinLength: Int,
    busy: Boolean,
    onDigit: (String) -> Unit,
    onDelete: () -> Unit,
    onSubmit: () -> Unit,
) {
    WearScrollableScaffold {
        item { Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        item { Text(message, textAlign = TextAlign.Center, fontSize = 12.sp) }
        item { Text("• ".repeat(pinLength), fontSize = 22.sp, color = MaterialTheme.colors.primary) }
        items(listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { digit -> NumericButton(digit, enabled = !busy) { onDigit(digit) } }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumericButton("⌫", enabled = !busy, onClick = onDelete)
                NumericButton("0", enabled = !busy) { onDigit("0") }
                NumericButton("✓", enabled = !busy, onClick = onSubmit)
            }
        }
    }
}

@Composable
private fun NumericButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val actionLabel = when (label) {
        "⌫" -> "Delete last digit"
        "✓" -> "Confirm PIN"
        else -> label
    }
    Button(
        modifier = Modifier.size(48.dp).semantics { contentDescription = actionLabel },
        enabled = enabled,
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(backgroundColor = MaterialTheme.colors.surface),
    ) { Text(label, fontWeight = FontWeight.Bold) }
}

@Composable
private fun VaultScreen(
    repository: WatchVaultRepository,
    repositoryRevision: Int,
    hasPin: Boolean,
    unlocked: Boolean,
    revealSession: Int?,
    onSetUpPin: () -> Unit,
    onLock: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<WatchEntry>()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var generatorOpen by rememberSaveable { mutableStateOf(false) }
    var storageInfoOpen by rememberSaveable { mutableStateOf(false) }
    var saveBusy by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var resetBusy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val entryRevision by repository.entryRevision.collectAsState()

    LaunchedEffect(repositoryRevision, entryRevision, unlocked) {
        val loadedEntries = withContext(Dispatchers.IO) {
            runCatching { repository.visibleEntries(unlocked) }
        }
        entries = loadedEntries.getOrElse {
            message = "Stored credentials could not be opened. Reopen Vault Nest and try again."
            emptyList()
        }
    }

    val selected = entries.firstOrNull { it.id == selectedId }
    if (storageInfoOpen) {
        LocalStorageNotice(onClose = { storageInfoOpen = false })
        return
    }
    if (selected != null) {
        PasswordDetail(
            entry = selected,
            repository = repository,
            revealSession = revealSession,
            onBack = { selectedId = null },
            onDelete = if (selected.origin == WatchEntryOrigin.WATCH) {
                {
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.IO) { repository.deleteWatchEntry(selected.id) }
                        }
                        result.fold(
                            onSuccess = {
                                entries = entries.filterNot { it.id == selected.id }
                                selectedId = null
                                message = "Watch-only password deleted."
                            },
                            onFailure = { message = "Password could not be deleted." },
                        )
                    }
                }
            } else null,
        )
        return
    }

    if (generatorOpen) {
        PasswordGeneratorScreen(
            revealSession = revealSession,
            saving = saveBusy,
            saveError = saveError,
            needsStorageNotice = !repository.localStorageNoticeAcknowledged(),
            onCancel = { generatorOpen = false },
            onSave = { label, password, acceptedNotice ->
                saveBusy = true
                saveError = false
                scope.launch {
                    val entry = WatchEntry(
                        id = "watch-${UUID.randomUUID()}",
                        title = label,
                        username = "",
                        password = password,
                        updatedAt = Instant.now().toString(),
                        origin = WatchEntryOrigin.WATCH,
                    )
                    val result = runCatching {
                        withContext(Dispatchers.IO) { repository.addWatchEntry(entry, acceptedNotice) }
                    }
                    saveBusy = false
                    result.fold(
                        onSuccess = {
                            entries = entries.filterNot { it.id == entry.id } + entry
                            generatorOpen = false
                            message = "Password saved on this watch."
                        },
                        onFailure = { saveError = true },
                    )
                }
            },
        )
        return
    }

    WearScrollableScaffold {
        item { Text("Vault Nest", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        val localCount = entries.count { it.origin == WatchEntryOrigin.WATCH }
        val syncedCount = entries.size - localCount
        item {
            Text("$localCount / ${BuildConfig.WATCH_VAULT_MAX_LOCAL_ENTRIES} watch only", fontSize = 11.sp)
        }
        item {
            Text("$syncedCount / ${BuildConfig.WATCH_VAULT_MAX_ENTRIES} synced", fontSize = 11.sp)
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                enabled = localCount < BuildConfig.WATCH_VAULT_MAX_LOCAL_ENTRIES,
                onClick = {
                    saveError = false
                    if (hasPin) generatorOpen = true else onSetUpPin()
                },
                label = { Text("Generate password") },
                secondaryLabel = {
                    Text(
                        when {
                            localCount >= BuildConfig.WATCH_VAULT_MAX_LOCAL_ENTRIES -> "Watch-only limit reached"
                            hasPin -> "Saved only on this watch"
                            else -> "Create a Watch PIN first"
                        },
                    )
                },
            )
        }
        message?.let { currentMessage ->
            item { Text(currentMessage, fontSize = 12.sp, textAlign = TextAlign.Center) }
        }
        if (entries.isEmpty()) {
            item {
                Text(
                    "No passwords yet. Generate one securely on this watch.",
                    textAlign = TextAlign.Center,
                    fontSize = 12.sp,
                )
            }
        } else {
            items(entries, key = { it.id }) { entry ->
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { selectedId = entry.id },
                    label = { Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = {
                        Text(
                            if (entry.origin == WatchEntryOrigin.WATCH) "Watch only" else "Synced from phone",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
        item {
            Chip(modifier = Modifier.fillMaxWidth(), onClick = { storageInfoOpen = true }, label = { Text("Watch-only storage") })
        }
        if (entries.any { it.origin == WatchEntryOrigin.PHONE }) {
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            entries = withContext(Dispatchers.IO) {
                                runCatching { repository.visibleEntries(unlocked) }.getOrDefault(emptyList())
                            }
                            message = "Synced items refreshed."
                        }
                    },
                    label = { Text("Refresh synced items") },
                )
            }
        }
        if (hasPin) {
            item {
                Chip(modifier = Modifier.fillMaxWidth(), onClick = onLock, label = { Text("Lock") })
            }
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    when {
                        resetBusy -> Unit
                        !confirmReset -> {
                            confirmReset = true
                            message = "Tap erase again to confirm."
                        }
                        else -> {
                            resetBusy = true
                            message = "Erasing Watch Vault…"
                            scope.launch {
                                val reset = runCatching {
                                    withContext(Dispatchers.IO) { repository.resetAll() }
                                }
                                resetBusy = false
                                reset.fold(
                                    onSuccess = { onLock() },
                                    onFailure = {
                                        confirmReset = false
                                        message = "Watch Vault could not be erased. Try again."
                                    },
                                )
                            }
                        }
                    }
                },
                label = {
                    Text(
                        when {
                            resetBusy -> "Erasing…"
                            confirmReset -> "Tap again: erase and reset"
                            else -> "Erase Watch Vault"
                        },
                    )
                },
                colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF4A2024)),
            )
        }
    }
}

@Composable
private fun PasswordGeneratorScreen(
    revealSession: Int?,
    saving: Boolean,
    saveError: Boolean,
    needsStorageNotice: Boolean,
    onCancel: () -> Unit,
    onSave: (String, String, Boolean) -> Unit,
) {
    var password by remember { mutableStateOf(WatchPasswordGenerator.generate()) }
    var pendingLabel by rememberSaveable { mutableStateOf<String?>(null) }
    var customOpen by rememberSaveable { mutableStateOf(false) }
    var showPreview by remember(revealSession) { mutableStateOf(false) }

    fun saveAs(label: String) {
        if (saving) return
        if (needsStorageNotice) pendingLabel = label else onSave(label, password, false)
    }

    val labelToSave = pendingLabel
    if (labelToSave != null) {
        LocalStorageNotice(
            onClose = { pendingLabel = null },
            onConfirm = {
                pendingLabel = null
                onSave(labelToSave, password, true)
            },
        )
        return
    }
    if (customOpen) {
        PasswordLabelEditor(
            title = "Custom label",
            saveLabel = "Save on watch",
            initialLabel = "",
            onSave = ::saveAs,
            onBack = { customOpen = false },
            saving = saving,
            saveError = saveError,
        )
        return
    }
    WearScrollableScaffold(initialCenterItemIndex = 1) {
        item { Text("Generate password", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        item { Text(if (saving) "Saving…" else "Tap a label to save", fontSize = 12.sp) }
        if (saveError) {
            item {
                Text(
                    "Password could not be saved. Try again.",
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    textAlign = TextAlign.Center,
                )
            }
        }
        items(listOf("Email", "Wi-Fi", "Work")) { label ->
            Chip(
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Save as $label" },
                enabled = !saving,
                onClick = { saveAs(label) },
                label = { Text(label) },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                enabled = !saving,
                onClick = { customOpen = true; showPreview = false },
                label = { Text("Custom label") },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                enabled = !saving && revealSession != null,
                onClick = { showPreview = !showPreview },
                label = { Text(if (showPreview) "Hide preview" else "Preview password") },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
        if (revealSession != null && showPreview) {
            item { DetailValue("Generated password", password) }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                    onClick = { password = WatchPasswordGenerator.generate() },
                    label = { Text("Regenerate") },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                enabled = !saving,
                onClick = onCancel,
                label = { Text("Cancel") },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
    }
}

@Composable
private fun PasswordLabelEditor(
    title: String,
    saveLabel: String,
    initialLabel: String,
    onSave: (String) -> Unit,
    onBack: () -> Unit,
    saving: Boolean,
    saveError: Boolean,
) {
    val maximum = WATCH_PASSWORD_LABEL_MAX_LENGTH
    var fieldValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initialLabel, TextRange(0, initialLabel.length)))
    }
    val label = fieldValue.text
    val canSave = label.isNotBlank() && label.length <= maximum && !saving
    val focusRequester = remember { FocusRequester() }
    WearScrollableScaffold(initialCenterItemIndex = 1) {
        item { Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
        item {
            BasicTextField(
                value = fieldValue,
                onValueChange = { fieldValue = it.copy(text = it.text.take(maximum)) },
                enabled = !saving,
                singleLine = true,
                textStyle = MaterialTheme.typography.body1.copy(color = MaterialTheme.colors.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colors.primary),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                    .semantics { contentDescription = "Password label" }
                    .background(MaterialTheme.colors.surface, MaterialTheme.shapes.small)
                    .padding(12.dp),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { if (canSave) onSave(label.trim()) }),
                decorationBox = { field ->
                    Box {
                        if (label.isEmpty()) Text("Enter a label", color = Color(0xFFAAB8B0))
                        field()
                    }
                },
            )
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
        }
        item { Text("${label.length} / $maximum characters", fontSize = 11.sp) }
        if (saveError) {
            item { Text("Password could not be saved. Try again.") }
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                enabled = canSave,
                onClick = { onSave(label.trim()) },
                label = { Text(if (saving) "Saving…" else saveLabel) },
            )
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                enabled = !saving,
                onClick = onBack,
                label = { Text("Back") },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
    }
}

@Composable
private fun LocalStorageNotice(onClose: () -> Unit, onConfirm: (() -> Unit)? = null) {
    WearScrollableScaffold {
        item { Text("Watch-only storage", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
        item {
            Text(
                "Watch-only passwords are stored only on this watch. Uninstalling Vault Nest, clearing app data, or factory resetting the watch permanently deletes them.",
                textAlign = TextAlign.Center,
                fontSize = 12.sp,
            )
        }
        if (onConfirm != null) {
            item {
                Chip(modifier = Modifier.fillMaxWidth(), onClick = onConfirm, label = { Text("Save this password") })
            }
        } else {
            item {
                Text(
                    "${BuildConfig.WATCH_VAULT_MAX_TOTAL_ENTRIES} total entries: ${BuildConfig.WATCH_VAULT_MAX_LOCAL_ENTRIES} watch only and ${BuildConfig.WATCH_VAULT_MAX_ENTRIES} synced.",
                    textAlign = TextAlign.Center,
                    fontSize = 12.sp,
                )
            }
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                onClick = onClose,
                label = { Text("Back") },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
    }
}

@Composable
private fun PasswordDetail(
    entry: WatchEntry,
    repository: WatchVaultRepository,
    revealSession: Int?,
    onBack: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    BasicSwipeToDismissBox(onDismissed = onBack) { isBackground ->
        if (isBackground) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black))
        } else {
            PasswordDetailContent(entry, repository, revealSession, onBack, onDelete)
        }
    }
}

@Composable
private fun PasswordDetailContent(
    entry: WatchEntry,
    repository: WatchVaultRepository,
    revealSession: Int?,
    onBack: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    var revealed by remember(entry.id, entry.password, revealSession) { mutableStateOf(false) }
    var confirmDelete by remember(entry.id) { mutableStateOf(false) }
    var confirmReplacement by remember(entry.id) { mutableStateOf(false) }
    var renaming by remember(entry.id) { mutableStateOf(false) }
    var saving by remember(entry.id) { mutableStateOf(false) }
    var saveError by remember(entry.id) { mutableStateOf(false) }
    var message by remember(entry.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(revealed) {
        if (revealed) {
            delay(10_000)
            revealed = false
        }
    }

    fun editPassword(successMessage: String, edit: () -> Unit) {
        if (saving || entry.origin != WatchEntryOrigin.WATCH) return
        saving = true
        revealed = false
        saveError = false
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(edit) }
            saving = false
            result.onSuccess {
                confirmReplacement = false
                renaming = false
                message = successMessage
            }.onFailure { saveError = true }
        }
    }

    if (renaming) {
        PasswordLabelEditor(
            title = "Rename password",
            saveLabel = "Save label",
            initialLabel = entry.title,
            onSave = { label -> editPassword("Label saved.") { repository.renameWatchEntry(entry.id, label) } },
            onBack = { renaming = false; saveError = false },
            saving = saving,
            saveError = saveError,
        )
        return
    }
    if (confirmReplacement) {
        WearScrollableScaffold(initialCenterItemIndex = 1) {
            item { Text("Replace password?", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            item {
                Text(
                    "This replaces the saved password on this watch. The old copy is lost. Your online account password stays the same.",
                    textAlign = TextAlign.Center,
                    fontSize = 12.sp,
                )
            }
            if (saveError) item { Text("Replacement failed. Try again.") }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                    onClick = {
                        editPassword("New password saved.") { repository.regenerateWatchPassword(entry.id) }
                    },
                    label = { Text(if (saving) "Saving…" else "Replace password") },
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                    onClick = { confirmReplacement = false; saveError = false },
                    label = { Text("Cancel") },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
        return
    }

    WearScrollableScaffold {
        item {
            Text(
                entry.title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
        if (entry.username.isNotBlank()) {
            item { DetailValue("Username", entry.username) }
        }
        item {
            Text(
                if (entry.origin == WatchEntryOrigin.WATCH) "Watch only" else "Synced from phone",
                fontSize = 11.sp,
                color = Color(0xFFAAB8B0),
            )
        }
        item { DetailValue("Password", if (revealSession != null && revealed) entry.password else "••••••••") }
        message?.let { status ->
            item {
                Text(
                    status,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 12.sp,
                )
            }
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                enabled = revealSession != null,
                onClick = { revealed = !revealed },
                label = { Text(if (revealed) "Hide password" else "Show for 10 seconds") },
            )
        }
        item {
            val context = LocalContext.current
            Chip(
                modifier = Modifier.fillMaxWidth(),
                onClick = { copySensitive(context, entry.password) },
                label = { Text("Copy password") },
            )
        }
        if (onDelete != null) {
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { renaming = true; revealed = false },
                    label = { Text("Rename") },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { confirmReplacement = true; revealed = false },
                    label = { Text("Regenerate password") },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (confirmDelete) onDelete() else confirmDelete = true
                    },
                    label = { Text(if (confirmDelete) "Tap again to delete" else "Delete from watch") },
                    colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF4A2024)),
                )
            }
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                onClick = onBack,
                label = { Text("Back") },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
    }
}

@Composable
private fun DetailValue(label: String, value: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, fontSize = 10.sp, color = Color(0xFFAAB8B0))
        Text(value, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

private fun copySensitive(context: Context, value: String) {
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText("Vault Nest password", value)
        val extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        clip.description.extras = extras
        clipboard.setPrimaryClip(clip)
        Handler(Looper.getMainLooper()).postDelayed(
            {
                runCatching {
                    val current = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                    if (current == value) clipboard.clearPrimaryClip()
                }
            },
            60_000,
        )
    }
}

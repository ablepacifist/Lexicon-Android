package com.alexdyakin.lexicon.ui.profile

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.alexdyakin.lexicon.data.ApiResult
import com.alexdyakin.lexicon.data.AppVersionInfo
import com.alexdyakin.lexicon.data.LexiconStats
import com.alexdyakin.lexicon.data.Loadable
import com.alexdyakin.lexicon.data.NotificationPrefs
import com.alexdyakin.lexicon.data.PlayerProfile
import com.alexdyakin.lexicon.data.PokemonPlayerStats
import com.alexdyakin.lexicon.data.ProfileRepository
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.data.fileNameFor
import com.alexdyakin.lexicon.data.parseTimestampMillis
import com.alexdyakin.lexicon.push.PhonePush
import com.alexdyakin.lexicon.push.PhonePushState
import com.alexdyakin.lexicon.push.PhonePushStatus
import com.alexdyakin.lexicon.ui.components.ActionRow
import com.alexdyakin.lexicon.ui.components.ConfirmDialog
import com.alexdyakin.lexicon.ui.components.LexButton
import com.alexdyakin.lexicon.ui.components.LexTone
import com.alexdyakin.lexicon.ui.components.ScreenScaffold
import com.alexdyakin.lexicon.ui.components.SectionHeader
import com.alexdyakin.lexicon.ui.components.SwitchRow
import com.alexdyakin.lexicon.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import javax.inject.Inject

/** A line for the player, and whether it reports a problem (so it is never guessed from the words). */
data class Notice(val text: String, val isError: Boolean = false)

data class AppUpdateUiState(
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val progress: Int? = null,
    val available: AppVersionInfo? = null,
    val downloadedApkPath: String? = null,
    val notice: Notice? = null,
    val currentVersionName: String = "",
    val currentVersionCode: Long = 0,
)

data class ProfileUiState(
    val account: Loadable<PlayerProfile> = Loadable.Loading,
    val lexicon: Loadable<LexiconStats> = Loadable.Loading,
    val pokemon: Loadable<PokemonPlayerStats> = Loadable.Loading,
    val alchemy: Loadable<PlayerProfile> = Loadable.Loading,
    val preferences: Loadable<NotificationPrefs> = Loadable.Loading,
    val avatarUrl: String? = null,
    val hasCustomAvatar: Boolean = false,
    val avatarBusy: Boolean = false,
    val savingPrefs: Boolean = false,
    val notice: Notice? = null,
    val update: AppUpdateUiState = AppUpdateUiState(),
)

/** The parts of the profile that load, and can be retried, on their own. */
enum class ProfileSection { Account, Lexicon, PokemonWorld, Alchemy, Notifications }

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val repository: ProfileRepository,
    private val appUpdateManager: AppUpdateManager,
    private val tokenStore: TokenStore,
    private val phonePush: PhonePush,
) : ViewModel() {
    private val _state = MutableStateFlow(ProfileUiState())
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    /** "Push to this phone": notifications while the app is closed, through a UnifiedPush app. */
    val phonePushState: StateFlow<PhonePushState> = phonePush.state

    fun turnOnPhonePush(activity: Activity) = phonePush.turnOn(activity)

    fun turnOffPhonePush() = phonePush.turnOff()

    /** Who is signed in, for the header while the account details are still loading. */
    val signedInUsername: String get() = tokenStore.username.orEmpty()

    init { refresh() }

    fun refresh() {
        _state.update {
            it.copy(
                update = it.update.copy(
                    currentVersionCode = appUpdateManager.currentVersionCode(),
                    currentVersionName = appUpdateManager.currentVersionName(),
                ),
            )
        }
        // Five independent loads against three servers, in parallel; each card fills in as its
        // answer arrives instead of the whole screen waiting on the slowest one.
        ProfileSection.entries.forEach(::retry)
    }

    fun retry(section: ProfileSection) {
        viewModelScope.launch {
            val id = tokenStore.userId
            when (section) {
                ProfileSection.Account -> {
                    _state.update { it.copy(account = Loadable.Loading) }
                    val account = repository.account(id)
                    _state.update { it.copy(account = account) }
                    // The avatar needs the username, so it follows the account.
                    account.dataOrNull?.username?.takeIf { it.isNotBlank() }?.let { name ->
                        repository.avatar(name)?.let { avatar ->
                            _state.update { it.copy(avatarUrl = avatar.url, hasCustomAvatar = avatar.isCustom) }
                        }
                    }
                }
                ProfileSection.Lexicon -> {
                    _state.update { it.copy(lexicon = Loadable.Loading) }
                    val lexicon = repository.lexicon(id)
                    _state.update { it.copy(lexicon = lexicon) }
                }
                ProfileSection.PokemonWorld -> {
                    _state.update { it.copy(pokemon = Loadable.Loading) }
                    val pokemon = repository.pokemon()
                    _state.update { it.copy(pokemon = pokemon) }
                }
                ProfileSection.Alchemy -> {
                    _state.update { it.copy(alchemy = Loadable.Loading) }
                    val alchemy = repository.alchemy(id)
                    _state.update { it.copy(alchemy = alchemy) }
                }
                ProfileSection.Notifications -> {
                    _state.update { it.copy(preferences = Loadable.Loading) }
                    val prefs = repository.notificationPrefs(id)
                    _state.update { it.copy(preferences = prefs) }
                }
            }
        }
    }

    fun showNotice(text: String, isError: Boolean) = _state.update { it.copy(notice = Notice(text, isError)) }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    fun updatePrefs(next: NotificationPrefs) {
        val previous = _state.value.preferences.dataOrNull ?: return
        // Shown at once, put back if the save fails, so a switch never shows a setting the
        // server did not keep.
        _state.update { it.copy(preferences = Loadable.Ready(next), savingPrefs = true) }
        viewModelScope.launch {
            val saved = repository.saveNotificationPrefs(tokenStore.userId, next) is ApiResult.Success
            _state.update {
                if (saved) {
                    it.copy(savingPrefs = false)
                } else {
                    it.copy(
                        savingPrefs = false,
                        preferences = Loadable.Ready(previous),
                        notice = Notice("Couldn't save that setting. Check your connection and try again.", isError = true),
                    )
                }
            }
        }
    }

    fun uploadAvatar(bytes: ByteArray, filename: String, contentType: String?) {
        val user = _state.value.account.dataOrNull ?: return
        _state.update { it.copy(avatarBusy = true) }
        viewModelScope.launch {
            val result = repository.uploadAvatar(user, bytes, filename, contentType)
            _state.update {
                when (result) {
                    is ApiResult.Success -> it.copy(
                        avatarBusy = false,
                        avatarUrl = result.data.url,
                        hasCustomAvatar = result.data.isCustom,
                        notice = Notice("Photo updated."),
                    )
                    is ApiResult.Failure -> it.copy(avatarBusy = false, notice = Notice(result.message, isError = true))
                    ApiResult.Unauthorized -> it.copy(avatarBusy = false, notice = SIGN_IN_AGAIN)
                }
            }
        }
    }

    fun removeAvatar() {
        val user = _state.value.account.dataOrNull ?: return
        _state.update { it.copy(avatarBusy = true) }
        viewModelScope.launch {
            val result = repository.removeAvatar(user)
            _state.update {
                when (result) {
                    is ApiResult.Success -> it.copy(
                        avatarBusy = false,
                        avatarUrl = result.data.url,
                        hasCustomAvatar = false,
                        notice = Notice("Photo removed."),
                    )
                    is ApiResult.Failure -> it.copy(avatarBusy = false, notice = Notice(result.message, isError = true))
                    ApiResult.Unauthorized -> it.copy(avatarBusy = false, notice = SIGN_IN_AGAIN)
                }
            }
        }
    }

    // ── App update ───────────────────────────────────────────

    fun canInstallPackages(): Boolean = appUpdateManager.canRequestPackageInstalls()

    fun clearUpdateNotice() = setUpdate { it.copy(notice = null) }

    fun checkForUpdates() = viewModelScope.launch {
        setUpdate { it.copy(checking = true, notice = null) }
        when (val result = appUpdateManager.fetchLatestVersion()) {
            is ApiResult.Success -> {
                val latest = result.data
                if (latest.versionCode > appUpdateManager.currentVersionCode()) {
                    setUpdate {
                        it.copy(
                            checking = false, available = latest, downloadedApkPath = null, progress = null,
                            notice = Notice("Update ${latest.versionName} is available."),
                        )
                    }
                } else {
                    setUpdate {
                        it.copy(
                            checking = false, available = null, downloadedApkPath = null, progress = null,
                            notice = Notice("You already have the latest version."),
                        )
                    }
                }
            }
            is ApiResult.Failure -> setUpdate { it.copy(checking = false, notice = Notice(result.message, isError = true)) }
            ApiResult.Unauthorized -> setUpdate { it.copy(checking = false, notice = SIGN_IN_AGAIN) }
        }
    }

    fun downloadUpdate() = viewModelScope.launch {
        val next = _state.value.update.available ?: run {
            setUpdate { it.copy(notice = Notice("No update is available right now.", isError = true)) }
            return@launch
        }
        setUpdate { it.copy(downloading = true, progress = 0, notice = null) }

        val result = appUpdateManager.downloadApk(next.downloadUrl, next.sha256) { progress ->
            setUpdate { it.copy(progress = progress) }
        }
        result.onSuccess { apk ->
            setUpdate {
                it.copy(
                    downloading = false, progress = 100, downloadedApkPath = apk.absolutePath,
                    notice = Notice("Update downloaded. Tap Install to continue."),
                )
            }
        }.onFailure { error ->
            setUpdate {
                it.copy(
                    downloading = false, progress = null, downloadedApkPath = null,
                    notice = Notice(error.message ?: "Couldn't download the update.", isError = true),
                )
            }
        }
    }

    fun installDownloadedUpdate() {
        val path = _state.value.update.downloadedApkPath ?: run {
            setUpdate { it.copy(notice = Notice("Download the update first.", isError = true)) }
            return
        }
        val apkFile = File(path)
        if (!apkFile.exists()) {
            setUpdate {
                it.copy(downloadedApkPath = null, notice = Notice("The downloaded update is missing. Download it again.", isError = true))
            }
            return
        }
        appUpdateManager.launchInstaller(apkFile)
            .onSuccess { setUpdate { it.copy(notice = Notice("Installer opened.")) } }
            .onFailure { error ->
                setUpdate { it.copy(notice = Notice(error.message ?: "Couldn't open the installer.", isError = true)) }
            }
    }

    fun onInstallPermissionStillMissing() =
        setUpdate { it.copy(notice = Notice("Allow installs from this app to continue.", isError = true)) }

    private fun setUpdate(change: (AppUpdateUiState) -> AppUpdateUiState) =
        _state.update { it.copy(update = change(it.update)) }

    private companion object {
        val SIGN_IN_AGAIN = Notice("Your session has expired. Sign in again.", isError = true)
    }
}

/** "1.4 GB", "820 MB": storage as people read it. */
internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    // NumberFormat follows the phone's locale and drops a trailing zero: "4 MB", "1.5 MB".
    val number = NumberFormat.getNumberInstance().apply {
        maximumFractionDigits = if (value >= 10 || unit == 0) 0 else 1
    }.format(value)
    return "$number ${units[unit]}"
}

/** A server date as a local date, or null when it is missing or unreadable. */
private fun readableDate(raw: String, style: Int = DateFormat.MEDIUM): String? =
    parseTimestampMillis(raw).takeIf { it > 0 }?.let { DateFormat.getDateInstance(style).format(Date(it)) }

private const val MAX_AVATAR_BYTES = 2L * 1024 * 1024

@Composable
fun ProfileScreen(onBack: () -> Unit, viewModel: ProfileViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val phonePushState by viewModel.phonePushState.collectAsState()
    var confirmRemoveAvatar by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = remember { SnackbarHostState() }
    var shownNotice by remember { mutableStateOf<Notice?>(null) }

    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        shownNotice = notice
        snackbarHost.showSnackbar(notice.text)
        viewModel.clearNotice()
    }

    if (confirmRemoveAvatar) {
        ConfirmDialog(
            title = "Remove your photo?",
            message = "Your profile goes back to the default picture everywhere, including the website.",
            confirmLabel = "Remove photo",
            onConfirm = viewModel::removeAvatar,
            onDismiss = { confirmRemoveAvatar = false },
        )
    }
    val installPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (viewModel.canInstallPackages()) viewModel.installDownloadedUpdate()
        else viewModel.onInstallPermissionStillMissing()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        // Read off the main thread: a photo from a cloud provider can take seconds to arrive.
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                    if (size > MAX_AVATAR_BYTES) null else resolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
            }
            when {
                bytes == null -> viewModel.showNotice("Couldn't read that photo, or it's over 2 MB.", isError = true)
                bytes.size > MAX_AVATAR_BYTES -> viewModel.showNotice("That photo is over 2 MB. Pick a smaller one.", isError = true)
                else -> viewModel.uploadAvatar(bytes, resolver.fileNameFor(uri, "avatar.jpg"), resolver.getType(uri))
            }
        }
    }

    ScreenScaffold(
        title = "Profile",
        onBack = onBack,
        gutter = Spacing.gutter,
        snackbarHost = {
            SnackbarHost(snackbarHost) { data ->
                val error = shownNotice?.isError == true
                Snackbar(
                    data,
                    containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.inverseSurface,
                    contentColor = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            item(key = "header") {
                HeaderCard(
                    state = state,
                    fallbackName = viewModel.signedInUsername,
                    onChangePhoto = { picker.launch("image/*") },
                    onRemovePhoto = { confirmRemoveAvatar = true },
                )
            }

            item(key = "apps-title") { SectionHeader("Your apps") }
            item(key = "lexicon") {
                SectionCard("Lexicon", state.lexicon, onRetry = { viewModel.retry(ProfileSection.Lexicon) }) { stats ->
                    Stats(
                        "Uploads" to stats.uploads.toString(),
                        "Storage used" to formatBytes(stats.bytes),
                        "Playlists" to stats.playlists.toString(),
                    )
                }
            }
            item(key = "pokemon") {
                SectionCard("PokéWorld", state.pokemon, onRetry = { viewModel.retry(ProfileSection.PokemonWorld) }) { poke ->
                    PokemonProgress(poke)
                }
            }
            item(key = "alchemy") {
                SectionCard("Alchemy", state.alchemy, onRetry = { viewModel.retry(ProfileSection.Alchemy) }) { alchemy ->
                    Text("Level ${alchemy.level}", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                }
            }

            item(key = "account-title") { SectionHeader("Account") }
            item(key = "account") {
                SectionCard(null, state.account, onRetry = { viewModel.retry(ProfileSection.Account) }) { account ->
                    Stats(
                        *listOfNotNull(
                            "Username" to account.username,
                            account.displayName.takeIf { it.isNotBlank() && it != account.username }?.let { "Display name" to it },
                            account.email.takeIf { it.isNotBlank() }?.let { "Email" to it },
                            readableDate(account.registrationDate)?.let { "Member since" to it },
                            readableDate(account.lastLoginDate)?.let { "Last sign-in" to it },
                        ).toTypedArray(),
                    )
                }
            }

            item(key = "notifications-title") { SectionHeader("Notifications") }
            item(key = "notifications") {
                SectionCard(null, state.preferences, onRetry = { viewModel.retry(ProfileSection.Notifications) }) { prefs ->
                    Column {
                        SwitchRow("Text messages", prefs.enableMessage, { viewModel.updatePrefs(prefs.copy(enableMessage = it)) }, enabled = !state.savingPrefs)
                        SwitchRow("Voice joins", prefs.enableVoiceJoin, { viewModel.updatePrefs(prefs.copy(enableVoiceJoin = it)) }, enabled = !state.savingPrefs)
                        SwitchRow("Mentions of me", prefs.enableMention, { viewModel.updatePrefs(prefs.copy(enableMention = it)) }, enabled = !state.savingPrefs)
                        SwitchRow("Now playing (music)", prefs.enableMusic, { viewModel.updatePrefs(prefs.copy(enableMusic = it)) }, enabled = !state.savingPrefs)
                        SwitchRow("Weather alerts for my weather place", prefs.enableWeatherAlert, { viewModel.updatePrefs(prefs.copy(enableWeatherAlert = it)) }, enabled = !state.savingPrefs)
                        PhonePushRow(
                            pushState = phonePushState,
                            onTurnOn = { context.findActivity()?.let(viewModel::turnOnPhonePush) },
                            onTurnOff = viewModel::turnOffPhonePush,
                        )
                    }
                }
            }

            item(key = "update-title") { SectionHeader("App") }
            item(key = "update") {
                UpdateCard(
                    update = state.update,
                    onCheck = viewModel::checkForUpdates,
                    onDownload = viewModel::downloadUpdate,
                    onInstall = {
                        if (viewModel.canInstallPackages()) {
                            viewModel.installDownloadedUpdate()
                        } else {
                            installPermissionLauncher.launch(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                            )
                        }
                    },
                    onDismissNotice = viewModel::clearUpdateNotice,
                )
            }
        }
    }
}

@Composable
private fun HeaderCard(
    state: ProfileUiState,
    fallbackName: String,
    onChangePhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
) = Card(Modifier.fillMaxWidth()) {
    val account = state.account.dataOrNull
    val username = account?.username?.ifBlank { null } ?: fallbackName
    val name = account?.displayName?.ifBlank { null } ?: username
    val memberSince = account?.let { readableDate(it.registrationDate, DateFormat.LONG) }
    val canChange = account != null && !state.avatarBusy
    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            AsyncImage(
                model = state.avatarUrl,
                contentDescription = "Your photo. Tap to change it.",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(80.dp)
                    .clip(CircleShape)
                    .clickable(enabled = canChange, role = Role.Button, onClick = onChangePhoto),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    name.ifBlank { "Your profile" },
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (username.isNotBlank()) {
                    Text("@$username", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                memberSince?.let {
                    Text("Member since $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        ActionRow {
            LexButton("Change photo", onClick = onChangePhoto, enabled = canChange, loading = state.avatarBusy)
            if (state.hasCustomAvatar) {
                LexButton("Remove photo", onClick = onRemovePhoto, tone = LexTone.Destructive, enabled = canChange)
            }
        }
    }
}

/** A card that shows its section loading, failed with a retry, or ready. */
@Composable
private fun <T> SectionCard(
    title: String?,
    section: Loadable<T>,
    onRetry: () -> Unit,
    content: @Composable (T) -> Unit,
) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        title?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface) }
        when (section) {
            Loadable.Loading -> Text("Loading…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            is Loadable.Failed -> {
                Text(section.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                LexButton("Try again", onClick = onRetry)
            }
            is Loadable.Ready -> content(section.data)
        }
    }
}

@Composable
private fun Stats(vararg rows: Pair<String, String>) = Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
    rows.forEach { (label, value) ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1.4f),
            )
        }
    }
}

@Composable
private fun PokemonProgress(poke: PokemonPlayerStats) = Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
    Text("Level ${poke.level}", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
    if (poke.xpRequired > 0) {
        val progress = poke.xpProgress.coerceIn(0, poke.xpRequired)
        LinearProgressIndicator(progress = { progress / poke.xpRequired.toFloat() }, modifier = Modifier.fillMaxWidth())
        Text(
            "$progress / ${poke.xpRequired} XP to level ${poke.level + 1}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Stats(
        "Caught" to poke.totalCaught.toString(),
        "Coins" to poke.coins.toString(),
        "Walked" to "${poke.totalKm} km",
        "Team" to (poke.team?.ifBlank { null } ?: "None yet"),
    )
}

@Composable
private fun UpdateCard(
    update: AppUpdateUiState,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismissNotice: () -> Unit,
) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text("App update", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text("Current: ${update.currentVersionName} (${update.currentVersionCode})", style = MaterialTheme.typography.bodySmall)
        update.available?.let {
            Text(
                "Latest: ${it.versionName} (${it.versionCode})${if (it.critical) " - required" else ""}",
                style = MaterialTheme.typography.bodySmall,
            )
            if (it.changelog.isNotBlank()) {
                Text(it.changelog, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (update.downloading) {
            LinearProgressIndicator(
                progress = { (update.progress ?: 0).coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(update.progress?.let { "Downloading: $it%" } ?: "Downloading update…", style = MaterialTheme.typography.bodySmall)
        }
        ActionRow {
            LexButton(
                if (update.checking) "Checking…" else "Check for updates",
                onClick = onCheck,
                enabled = !update.checking && !update.downloading,
            )
            if (update.available != null && update.downloadedApkPath == null) {
                LexButton("Download", onClick = onDownload, tone = LexTone.Primary, enabled = !update.downloading)
            }
            if (update.downloadedApkPath != null) {
                LexButton("Install", onClick = onInstall, tone = LexTone.Primary, enabled = !update.downloading)
            }
        }
        update.notice?.let {
            Text(it.text, color = if (it.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            LexButton("Dismiss", onClick = onDismissNotice, tone = LexTone.Quiet)
        }
    }
}

/**
 * Push without Google: a UnifiedPush app such as ntfy delivers Lexicon's notifications while the
 * app is closed. Which kinds arrive is still set by the switches above.
 */
@Composable
private fun PhonePushRow(pushState: PhonePushState, onTurnOn: () -> Unit, onTurnOff: () -> Unit) {
    val connecting = pushState.status == PhonePushStatus.Connecting
    SwitchRow(
        "Push to this phone",
        checked = pushState.status == PhonePushStatus.On || connecting,
        onCheckedChange = { turnOn -> if (turnOn) onTurnOn() else onTurnOff() },
        enabled = !connecting,
    )
    val hint = when {
        pushState.message != null -> pushState.message
        connecting -> "Connecting to your push app..."
        pushState.status == PhonePushStatus.On -> "These also arrive while the app is closed."
        else -> "These arrive while the app is open. Turn on push to get them while it's closed too; it needs a UnifiedPush app such as ntfy."
    }
    val isProblem = pushState.status == PhonePushStatus.Failed || pushState.status == PhonePushStatus.NoPushApp
    Text(
        hint,
        style = MaterialTheme.typography.bodySmall,
        color = if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The screen's Activity; picking a push app opens it from there. */
private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

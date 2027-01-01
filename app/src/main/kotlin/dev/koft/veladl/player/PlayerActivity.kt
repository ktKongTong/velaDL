package dev.koft.veladl.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import dev.koft.veladl.R
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.cast.CastDevice
import dev.koft.veladl.cast.CastSessionManager
import dev.koft.veladl.server.LocalStreamServer
import dev.koft.veladl.service.TorrentForegroundService
import dev.koft.veladl.ui.theme.VelaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private val downloadTaskManager: DownloadTaskManager by inject()
    private val localStreamServer: LocalStreamServer by inject()
    private val taskRepository: TaskRepository by inject()
    private val settingsRepository: SettingsRepository by inject()
    private val xunleiSubtitleClient: XunleiSubtitleClient by inject()
    private val openSubtitlesClient: OpenSubtitlesClient by inject()
    private val assrtSubtitleClient: AssrtSubtitleClient by inject()
    private val xunleiHeatmapClient: XunleiHeatmapClient by inject()
    private val playbackHistoryStore: PlaybackHistoryStore by inject()
    private val castSessionManager: CastSessionManager by inject()

    private lateinit var positionStore: PlayerPositionStore
    private lateinit var player: ExoPlayer
    private var playerViewRef: PlayerView? = null

    private var request: PlayerRequest? = null
    private var loadedPlayerMediaKey: String? = null
    private var uiState by mutableStateOf(PlayerUiState())
    private var externalSubtitles: MutableList<PlayerSubtitleItem> = mutableListOf()
    private var lastSelectedSubtitleId: String? = null

    private var progressJob: Job? = null
    private var telemetryJob: Job? = null
    private var loadMediaJob: Job? = null
    private var prepareRequestJob: Job? = null
    private var switchEpisodeJob: Job? = null
    private var loadedHistoryRecord: PlaybackHistoryRecord? = null
    private var onlineSubtitleSearchJob: Job? = null
    private var onlineSubtitleDownloadJob: Job? = null
    private var autoSubtitleJob: Job? = null
    private var savedSubtitleSelection: SavedSubtitleSelection? = null
    private var pendingEmbeddedSubtitleId: String? = null
    private var hasEvaluatedAutoSubtitle = false
    private var userChangedSubtitleThisItem = false
    private var hasAutoMountedOnlineFallback = false
    private var lastCompanionBoostAtMs = 0L
    private var boostedCompanionSourceKey: String? = null
    private var pendingCompanionSubtitleIndices: Set<Int> = emptySet()
    private var pendingTaskSubtitleOptions: List<PlayerTrackOption> = emptyList()
    private var fetchingCompanionIndices: MutableSet<Int> = mutableSetOf()
    private var fetchCompanionJob: Job? = null
    private var onlineSubtitleMetaById: MutableMap<String, OnlineSubtitleCandidate> = mutableMapOf()
    private var heatmapJob: Job? = null
    private var activeHeatmapSourceKey: String? = null
    private var hasAppliedResumePosition = false
    private var handedOffToExternal = false
    private var isOrientationInitialized = false
    private var pipReceiverRegistered = false
    @Volatile private var isBufferingSessionActive = false
    private var hasEverReachedReady = false
    private var lastSeekInitiatedAtMs = 0L
    private var currentBufferTargetMs = PlayerGestures.BUFFER_TARGET_INITIAL_OR_SEEK_MS
    private var activeFileSizeBytes = 0L
    private val bufferingBytesTransferred = AtomicLong(0L)
    private val readSpeedWindowBytes = AtomicLong(0L)
    private val readSpeedWindowStartMs = AtomicLong(0L)
    @Volatile private var latestPlayerReadSpeedBytes = 0L
    private var lastPersistedSubtitleStyle: SubtitleStyleConfig? = null

    private val streamTransferListener = object : TransferListener {
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}

        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            readSpeedWindowStartMs.compareAndSet(0L, System.currentTimeMillis())
        }

        override fun onBytesTransferred(
            source: DataSource,
            dataSpec: DataSpec,
            isNetwork: Boolean,
            bytesTransferred: Int,
        ) {
            if (bytesTransferred <= 0) return
            val delta = bytesTransferred.toLong()
            if (isBufferingSessionActive) {
                bufferingBytesTransferred.addAndGet(delta)
            }
            val now = System.currentTimeMillis()
            val windowStart = readSpeedWindowStartMs.get()
            val accum = readSpeedWindowBytes.addAndGet(delta)
            if (windowStart <= 0L) {
                readSpeedWindowStartMs.set(now)
            } else {
                val elapsed = now - windowStart
                if (elapsed >= 500L) {
                    latestPlayerReadSpeedBytes = (accum * 1000L) / elapsed
                    readSpeedWindowBytes.set(0L)
                    readSpeedWindowStartMs.set(now)
                }
            }
        }

        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
    }

    private val openSubtitleLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            importLocalSubtitleUri(uri)
        }
    }

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.getStringExtra(EXTRA_PIP_ACTION)) {
                PIP_ACTION_TOGGLE_PLAY -> togglePlayPause()
                PIP_ACTION_REWIND -> seekBy(-10_000L)
                PIP_ACTION_FORWARD -> seekBy(10_000L)
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            uiState = uiState.copy(isPlaying = isPlaying)
            updateKeepScreenOn(isPlaying)
            updatePipParams()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val isBuffering = playbackState == Player.STATE_BUFFERING
            val isEnded = playbackState == Player.STATE_ENDED
            val posMs = player.currentPosition.coerceAtLeast(0L)
            val bufMs = player.bufferedPosition.coerceAtLeast(0L)
            val nextBufferingPercent = when {
                playbackState == Player.STATE_READY -> {
                    hasEverReachedReady = true
                    isBufferingSessionActive = false
                    bufferingBytesTransferred.set(0L)
                    0
                }
                isBuffering -> {
                    if (!isBufferingSessionActive) {
                        isBufferingSessionActive = true
                        bufferingBytesTransferred.set(0L)
                        val isInitialOrSeek = !hasEverReachedReady ||
                            (System.currentTimeMillis() - lastSeekInitiatedAtMs) <= 2_000L
                        currentBufferTargetMs = if (isInitialOrSeek) {
                            PlayerGestures.BUFFER_TARGET_INITIAL_OR_SEEK_MS
                        } else {
                            PlayerGestures.BUFFER_TARGET_REBUFFER_MS
                        }
                        computeCurrentBufferingPercent(bufMs, posMs, durMs = player.duration.coerceAtLeast(0L), previous = 0)
                    } else {
                        computeCurrentBufferingPercent(bufMs, posMs, durMs = player.duration.coerceAtLeast(0L), previous = uiState.bufferingPercent)
                    }
                }
                else -> {
                    isBufferingSessionActive = false
                    bufferingBytesTransferred.set(0L)
                    0
                }
            }
            if (playbackState == Player.STATE_READY) {
                applyResumePositionIfNeeded()
                refreshTracks()
                evaluateAutoSubtitleIfNeeded()
            }
            uiState = uiState.copy(
                isBuffering = isBuffering,
                bufferingPercent = nextBufferingPercent,
                isEnded = isEnded,
                durationMs = player.duration.coerceAtLeast(0L),
                positionMs = posMs,
                bufferedPositionMs = bufMs,
                errorMessage = if (playbackState == Player.STATE_READY) null else uiState.errorMessage,
            )
            updatePipParams()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width <= 0 || videoSize.height <= 0) return
            uiState = uiState.copy(
                videoWidth = videoSize.width,
                videoHeight = videoSize.height,
            )
            if (!isOrientationInitialized) {
                isOrientationInitialized = true
                val targetOrientation = if (videoSize.width >= videoSize.height) {
                    PlayerOrientationMode.LANDSCAPE
                } else {
                    PlayerOrientationMode.PORTRAIT
                }
                applyOrientationMode(targetOrientation)
            }
            updatePipParams()
        }

        override fun onTracksChanged(tracks: Tracks) {
            applySelectedExternalSubtitleOverrideIfNeeded(tracks)
            refreshTracks()
        }

        override fun onPlayerError(error: PlaybackException) {
            val msg = buildFriendlyErrorMessage(error)
            uiState = uiState.copy(
                isBuffering = false,
                errorMessage = msg,
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        positionStore = PlayerPositionStore(this)

        val initialRequest = PlayerRequest.fromIntent(intent)
        if (initialRequest == null) {
            finish()
            return
        }
        request = initialRequest
        externalSubtitles = initialRequest.subtitles.toMutableList()

        // Allow video to extend into display cutout on modern devices.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()

        val pipSupported = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        player = createPlayer()
        player.addListener(playerListener)

        val currentOrientationMode = when (resources.configuration.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> PlayerOrientationMode.LANDSCAPE
            else -> PlayerOrientationMode.PORTRAIT
        }

        val initialSubtitleStyle = positionStore.loadSubtitleStyle()
        lastPersistedSubtitleStyle = initialSubtitleStyle
        activeFileSizeBytes = initialRequest.episodes
            .firstOrNull { it.fileIndex == initialRequest.fileIndex }?.sizeBytes ?: 0L

        uiState = PlayerUiState(
            title = initialRequest.title,
            fileName = initialRequest.fileName,
            longPressDefaultSpeed = positionStore.loadLongPressSpeed(),
            orientationMode = currentOrientationMode,
            isPipSupported = pipSupported,
            subtitleStyle = initialSubtitleStyle,
            onlineSubtitles = OnlineSubtitleUiState(
                query = XunleiSubtitleClient.buildDefaultQuery(
                    fileName = initialRequest.fileName,
                    title = initialRequest.title,
                ),
            ),
            episodes = initialRequest.episodes,
            currentFileIndex = initialRequest.fileIndex,
            telemetry = PlayerStreamTelemetry(isStreaming = !initialRequest.isLocalFile),
        )

        registerPipReceiver()
        prepareAndLoadMedia(initialRequest)
        startProgressPolling()
        startTelemetryPolling()
        lifecycleScope.launch {
            settingsRepository.settings
                .map { s ->
                    buildSet {
                        add(OnlineSubtitleProviderId.XUNLEI)
                        if (s.openSubtitlesApiKey.isNotBlank()) add(OnlineSubtitleProviderId.OPENSUBTITLES)
                        if (s.assrtApiToken.isNotBlank()) add(OnlineSubtitleProviderId.ASSRT)
                    }
                }
                .distinctUntilChanged()
                .collect { configured ->
                    uiState = uiState.copy(
                        onlineSubtitles = uiState.onlineSubtitles.copy(
                            configuredProviders = configured,
                        ),
                    )
                }
        }
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                castSessionManager.state,
                castSessionManager.devices,
                castSessionManager.isScanning,
                castSessionManager.scanError,
            ) { session, devices, isScanning, scanError ->
                CastUiState(
                    session = session,
                    devices = devices,
                    isScanning = isScanning,
                    scanError = scanError,
                )
            }.collect { castState ->
                if (castState.isConnected && ::player.isInitialized && player.isPlaying) {
                    player.pause()
                    updateKeepScreenOn(false)
                }
                uiState = uiState.copy(cast = castState)
            }
        }

        setContent {
            VelaTheme(darkTheme = true, dynamicColor = false) {
                PlayerScreen(
                    player = player,
                    state = uiState,
                    onBack = { finish() },
                    onTogglePlayPause = ::togglePlayPause,
                    onSeekTo = ::seekTo,
                    onSeekBy = ::seekBy,
                    onSetSpeed = { speed ->
                        setPlaybackSpeed(speed)
                    },
                    onSetTemporarySpeed = { speed ->
                        player.playbackParameters = PlaybackParameters(speed.coerceIn(0.25f, 4.0f))
                    },
                    onSetLongPressDefaultSpeed = { speed ->
                        positionStore.saveLongPressSpeed(speed)
                        uiState = uiState.copy(
                            longPressDefaultSpeed = speed,
                            noticeMessage = "长按默认倍速：${PlayerGestures.formatSpeedLabel(speed)}",
                        )
                    },
                    onSetAspectMode = { mode ->
                        uiState = uiState.copy(
                            aspectMode = mode,
                            noticeMessage = "画面比例：${mode.label}",
                        )
                    },
                    onToggleOrientation = ::toggleOrientationMode,
                    onSetOrientationMode = { mode ->
                        isOrientationInitialized = true
                        applyOrientationMode(mode)
                    },
                    onToggleLock = {
                        val next = !uiState.isLocked
                        uiState = uiState.copy(isLocked = next)
                        updatePipParams()
                    },
                    onEnterPip = ::enterPipMode,
                    onOpenCast = ::onOpenCastPanel,
                    onRefreshCastDevices = { castSessionManager.startDiscovery() },
                    onSelectCastDevice = ::castToDevice,
                    onStopCast = ::stopCasting,
                    onCastTogglePlayPause = { castSessionManager.togglePlayPause() },
                    onCastSeekTo = { pos -> castSessionManager.seekTo(pos) },
                    onCastSeekBy = { delta -> castSessionManager.seekBy(delta) },
                    onCastSetVolume = { vol -> castSessionManager.setVolume(vol) },
                    onCastToggleIncludeSubtitle = { include -> castSessionManager.setIncludeSubtitle(include) },
                    onCopyLanLink = ::copyLanShareLink,
                    onShareLanLink = ::shareLanShareLink,
                    onCloseLanShare = {
                        castSessionManager.closeLanShare()
                        uiState = uiState.copy(noticeMessage = "已关闭局域网链接")
                    },
                    onOpenExternal = ::handoffToExternalPlayer,
                    onRetry = {
                        request?.let { req ->
                            loadMedia(req, preservePositionMs = player.currentPosition.coerceAtLeast(0L))
                        }
                    },
                    onSelectAudioTrack = ::selectAudioTrack,
                    onSelectSubtitleTrack = ::selectSubtitleTrack,
                    onSetSubtitlesEnabled = ::setSubtitlesEnabled,
                    onUpdateSubtitleStyle = { style, persist ->
                        val safe = style.sanitized()
                        if (safe != uiState.subtitleStyle) {
                            uiState = uiState.copy(subtitleStyle = safe)
                        }
                        if (persist && safe != lastPersistedSubtitleStyle) {
                            lastPersistedSubtitleStyle = safe
                            positionStore.saveSubtitleStyle(safe)
                        }
                    },
                    onImportLocalSubtitle = {
                        runCatching {
                            openSubtitleLauncher.launch(arrayOf("*/*"))
                        }.onFailure {
                            uiState = uiState.copy(noticeMessage = "无法打开文件选择器")
                        }
                    },
                    onSearchOnlineSubtitles = ::searchOnlineSubtitles,
                    onSelectOnlineSubtitleProvider = ::selectOnlineSubtitleProvider,
                    onSelectOnlineSubtitle = ::selectOnlineSubtitle,
                    onSelectEpisode = ::switchEpisode,
                    onPreviousEpisode = { shiftEpisode(-1) },
                    onNextEpisode = { shiftEpisode(1) },
                    onPlayerViewReady = { view ->
                        playerViewRef = view
                        updatePipParams()
                    },
                    onClearNotice = { uiState = uiState.copy(noticeMessage = null) },
                    getCurrentBrightness = ::getCurrentBrightness,
                    setCurrentBrightness = ::setCurrentBrightness,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val nextReq = PlayerRequest.fromIntent(intent) ?: return
        setIntent(intent)
        if (!::player.isInitialized) return
        val previousReq = request
        saveCurrentPosition()
        if (castSessionManager.isActiveForService) {
            castSessionManager.stopCast(closeLanServer = true)
        }
        switchEpisodeJob?.cancel()
        onlineSubtitleSearchJob?.cancel()
        onlineSubtitleDownloadJob?.cancel()
        cancelHeatmapLoad(clearUi = false)
        releaseStreamingSessionIfNeeded(previousReq, nextReq)
        request = nextReq
        externalSubtitles = nextReq.subtitles.toMutableList()
        lastSelectedSubtitleId = null
        hasAppliedResumePosition = false
        hasEverReachedReady = false
        isBufferingSessionActive = false
        bufferingBytesTransferred.set(0L)
        latestPlayerReadSpeedBytes = 0L
        readSpeedWindowBytes.set(0L)
        readSpeedWindowStartMs.set(0L)
        activeFileSizeBytes = nextReq.episodes
            .firstOrNull { it.fileIndex == nextReq.fileIndex }?.sizeBytes ?: 0L
        isOrientationInitialized = false
        loadedHistoryRecord = null
        uiState = uiState.copy(
            title = nextReq.title,
            fileName = nextReq.fileName,
            episodes = nextReq.episodes,
            currentFileIndex = nextReq.fileIndex,
            errorMessage = null,
            selectedExternalSubtitleId = null,
            subtitlesDisabled = false,
            onlineSubtitles = OnlineSubtitleUiState(
                query = XunleiSubtitleClient.buildDefaultQuery(
                    fileName = nextReq.fileName,
                    title = nextReq.title,
                ),
                activeProviderId = uiState.onlineSubtitles.activeProviderId,
                configuredProviders = uiState.onlineSubtitles.configuredProviders,
            ),
            telemetry = PlayerStreamTelemetry(isStreaming = !nextReq.isLocalFile),
            heatmapPoints = emptyList(),
        )
        prepareAndLoadMedia(nextReq)
    }

    override fun onResume() {
        super.onResume()
        if (!isInPictureInPictureMode) {
            hideSystemBars()
        }
    }

    override fun onPause() {
        super.onPause()
        if (!::player.isInitialized) return
        saveCurrentPosition()
        if (!isInPictureInPictureMode && !isChangingConfigurations && isFinishing) {
            player.pause()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!::player.isInitialized) return
        saveCurrentPosition()
        // In Android PiP, the visible mini-window stays in STARTED; onStop() fires when the user
        // closes PiP or locks the screen, so playback must always pause here to stop background audio.
        player.pause()
        updateKeepScreenOn(false)
        updatePipParams()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!::player.isInitialized) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            uiState.isPipSupported &&
            player.isPlaying &&
            !uiState.isLocked &&
            !handedOffToExternal
        ) {
            enterPipMode()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        uiState = uiState.copy(isInPipMode = isInPictureInPictureMode)
        if (!isInPictureInPictureMode) {
            hideSystemBars()
        }
    }

    override fun onDestroy() {
        progressJob?.cancel()
        telemetryJob?.cancel()
        loadMediaJob?.cancel()
        prepareRequestJob?.cancel()
        switchEpisodeJob?.cancel()
        onlineSubtitleSearchJob?.cancel()
        onlineSubtitleDownloadJob?.cancel()
        autoSubtitleJob?.cancel()
        fetchCompanionJob?.cancel()
        cancelHeatmapLoad(clearUi = false)
        saveCurrentPosition()
        if (isFinishing) {
            val appCtx = applicationContext
            val store = playbackHistoryStore
            val legacy = positionStore
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                runCatching { store.pruneExpired(appCtx, legacyStore = legacy) }
            }
        }
        unregisterPipReceiver()
        if (::player.isInitialized) {
            player.removeListener(playerListener)
            player.release()
        }

        if (isFinishing && castSessionManager.isActiveForService) {
            castSessionManager.stopCast(closeLanServer = true)
        }
        val activeReq = request
        if (isFinishing && !handedOffToExternal && activeReq != null) {
            ActivePlaybackState.clear(activeReq.taskId, activeReq.fileIndex)
            localStreamServer.clearBannerOnly()
            if (!activeReq.isLocalFile && activeReq.taskId.isNotBlank()) {
                val manager = downloadTaskManager
                // Launch detached IO cleanup so activity teardown never cancels priority release.
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    manager.clearPlaybackPriority()
                }
            }
        }
        super.onDestroy()
    }

    private fun releaseStreamingSessionIfNeeded(
        previousReq: PlayerRequest?,
        nextReq: PlayerRequest?,
    ) {
        if (previousReq == null) return
        val wasStreaming = !previousReq.isLocalFile && previousReq.taskId.isNotBlank()
        if (!wasStreaming) return
        val switchingToLocal = nextReq == null || nextReq.isLocalFile
        val switchingTask = nextReq != null && !nextReq.taskId.equals(previousReq.taskId, ignoreCase = true)
        val switchingFile = nextReq != null && nextReq.fileIndex != previousReq.fileIndex
        if (switchingToLocal || switchingTask || switchingFile) {
            ActivePlaybackState.clear(previousReq.taskId, previousReq.fileIndex)
            localStreamServer.clearBannerOnly()
        }
        if (switchingToLocal || switchingTask) {
            val manager = downloadTaskManager
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                manager.clearPlaybackPriority()
            }
        }
    }

    private fun createPlayer(): ExoPlayer {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(30_000)
            .setUserAgent("velaDL/1.0 (Android)")
            .setTransferListener(streamTransferListener)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(BufferingRetryPolicy())

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
    }

    private fun loadMedia(req: PlayerRequest, preservePositionMs: Long?) {
        if (req.taskId.isNotBlank()) {
            ActivePlaybackState.markActive(req.taskId, req.fileIndex)
        }
        if (!req.isLocalFile && req.taskId.isNotBlank()) {
            localStreamServer.setHandoffBanner(
                infoHash = req.taskId,
                fileIndex = req.fileIndex,
                fileName = req.fileName,
                streamUrl = req.sourceUri,
                title = "正在播放",
                subtitle = req.fileName,
                isError = false,
            )
        }

        val mediaUri = Uri.parse(req.sourceUri)
        val mediaItemBuilder = MediaItem.Builder().setUri(mediaUri)
        // Snapshot mutable subtitle list on the main thread before hopping to Dispatchers.IO.
        val subsSnapshot = externalSubtitles.toList()
        val selectedId = uiState.selectedExternalSubtitleId
        val subsDisabled = uiState.subtitlesDisabled

        // Build Media3 subtitle configurations (UTF-8 normalized for local companion files).
        loadHeatmapForRequest(req)
        loadMediaJob?.cancel()
        loadMediaJob = lifecycleScope.launch {
            val normalizedSubs = withContext(Dispatchers.IO) {
                subsSnapshot.map { sub ->
                    if (sub.isLocalFile) {
                        val file = runCatching { File(Uri.parse(sub.uri).path ?: "") }.getOrNull()
                        if (file != null && file.isFile) {
                            val utf8File = SubtitleSupport.normalizeLocalFileToUtf8(
                                context = this@PlayerActivity,
                                sourceFile = file,
                                cacheKey = req.positionKey,
                            )
                            sub.copy(uri = Uri.fromFile(utf8File).toString())
                        } else {
                            sub
                        }
                    } else {
                        sub
                    }
                }
            }
            if (isDestroyed || request?.positionKey != req.positionKey) return@launch
            externalSubtitles = normalizedSubs.toMutableList()
            val configs = normalizedSubs.map { sub ->
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.uri))
                    .setId(sub.id)
                    .setMimeType(sub.mimeType)
                    .setLanguage(sub.language)
                    .setLabel(sub.label)
                    .setSelectionFlags(
                        if (!subsDisabled && sub.id == selectedId) {
                            C.SELECTION_FLAG_DEFAULT
                        } else {
                            0
                        },
                    )
                    .build()
            }
            mediaItemBuilder.setSubtitleConfigurations(configs)
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subsDisabled)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
            player.setMediaItem(mediaItemBuilder.build())
            loadedPlayerMediaKey = req.positionKey
            player.playbackParameters = PlaybackParameters(uiState.playbackSpeed)
            if (preservePositionMs != null && preservePositionMs > 0L) {
                hasAppliedResumePosition = true
                player.seekTo(preservePositionMs)
            }
            player.prepare()
            player.playWhenReady = true
            applySelectedExternalSubtitleOverrideIfNeeded(player.currentTracks)
            refreshTracks()
        }
    }

    private fun prepareAndLoadMedia(req: PlayerRequest) {
        prepareRequestJob?.cancel()
        loadedHistoryRecord = null
        prepareRequestJob = lifecycleScope.launch {
            val record = runCatching {
                playbackHistoryStore.loadRecord(req.positionKey, legacyStore = positionStore)
            }.getOrNull()
            if (isDestroyed || request?.positionKey != req.positionKey) return@launch
            loadedHistoryRecord = record
            val restored = prepareSubtitleSelectionForRequest(req, record?.subtitleSelection)
            uiState = uiState.copy(
                selectedExternalSubtitleId = restored.first,
                subtitlesDisabled = restored.second,
            )
            loadMedia(req, preservePositionMs = null)
            redownloadSavedOnlineSubtitleIfNeeded(req)
        }
    }

    private fun applyResumePositionIfNeeded() {
        if (hasAppliedResumePosition) return
        val req = request ?: return
        val duration = player.duration.coerceAtLeast(0L)
        val rawSaved = loadedHistoryRecord?.positionMs ?: return
        hasAppliedResumePosition = true
        val saved = PlaybackHistoryStore.sanitizeResumePosition(rawSaved, duration)
        if (saved > 0L) {
            player.seekTo(saved)
            uiState = uiState.copy(
                noticeMessage = "已恢复至 ${PlayerGestures.formatPlayerTime(saved)}",
            )
        }
    }

    private fun saveCurrentPosition() {
        val req = request ?: return
        val castSession = castSessionManager.state.value
        val (pos, dur) = if (castSession.isConnected) {
            castSession.positionMs.coerceAtLeast(0L) to castSession.durationMs.coerceAtLeast(0L)
        } else {
            if (!::player.isInitialized) return
            player.currentPosition.coerceAtLeast(0L) to player.duration.coerceAtLeast(0L)
        }
        if (pos > 0L) {
            val store = playbackHistoryStore
            val posKey = req.positionKey
            val taskId = req.taskId
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                runCatching { store.savePosition(posKey, taskId, pos, dur) }
            }
        }
    }

    private fun computeCurrentBufferingPercent(
        bufMs: Long,
        posMs: Long,
        durMs: Long,
        previous: Int,
    ): Int {
        val targetBytes = PlayerGestures.estimateTargetBufferBytes(
            targetBufferMs = currentBufferTargetMs,
            videoBitrateBps = player.videoFormat?.bitrate ?: -1,
            audioBitrateBps = player.audioFormat?.bitrate ?: -1,
            fileSizeBytes = activeFileSizeBytes,
            durationMs = durMs,
        )
        return PlayerGestures.computeBufferingPercent(
            bufferedPositionMs = bufMs,
            positionMs = posMs,
            targetBufferMs = currentBufferTargetMs,
            previousPercent = previous,
            bytesTransferred = bufferingBytesTransferred.get(),
            targetBufferBytes = targetBytes,
        )
    }

    private fun startProgressPolling() {
        progressJob?.cancel()
        progressJob = lifecycleScope.launch {
            while (isActive) {
                if (::player.isInitialized && !isInPictureInPictureMode) {
                    val posMs = player.currentPosition.coerceAtLeast(0L)
                    val bufMs = player.bufferedPosition.coerceAtLeast(0L)
                    val durMs = player.duration.coerceAtLeast(0L)
                    val nextBufPercent = if (uiState.isBuffering) {
                        computeCurrentBufferingPercent(bufMs, posMs, durMs, uiState.bufferingPercent)
                    } else {
                        uiState.bufferingPercent
                    }
                    uiState = uiState.copy(
                        positionMs = posMs,
                        bufferedPositionMs = bufMs,
                        durationMs = durMs,
                        bufferingPercent = nextBufPercent,
                        playerReadSpeedBytes = latestPlayerReadSpeedBytes,
                    )
                }
                delay(if (uiState.isBuffering) 200L else 400L)
            }
        }
    }

    private fun startTelemetryPolling() {
        telemetryJob?.cancel()
        telemetryJob = lifecycleScope.launch {
            while (isActive) {
                val req = request
                if (req != null && req.taskId.isNotBlank()) {
                    val task = withContext(Dispatchers.IO) {
                        runCatching { taskRepository.getTask(req.taskId.lowercase()) }.getOrNull()
                    }
                    if (task != null) {
                        val fileEntry = task.files.firstOrNull { it.index == req.fileIndex }
                        if (fileEntry != null && fileEntry.sizeBytes > 0L) {
                            activeFileSizeBytes = fileEntry.sizeBytes
                        }
                        if (!req.isLocalFile) {
                            val progress = fileEntry?.progress ?: task.progress
                            val completed = task.status == TaskStatus.COMPLETED ||
                                (fileEntry != null && fileEntry.sizeBytes > 0L && fileEntry.downloadedBytes >= fileEntry.sizeBytes)
                            uiState = uiState.copy(
                                telemetry = PlayerStreamTelemetry(
                                    isStreaming = true,
                                    downloadSpeedBytes = task.downloadSpeedBytes,
                                    downloadProgress = progress,
                                    isCompleted = completed,
                                ),
                            )
                        }
                        if (fileEntry != null) {
                            checkAndMountReadyCompanionSubtitles(req, task, fileEntry)
                        }
                    }
                }
                delay(750L)
            }
        }
    }

    private suspend fun checkAndMountReadyCompanionSubtitles(
        req: PlayerRequest,
        task: dev.koft.veladl.domain.model.DownloadTask,
        videoEntry: dev.koft.veladl.domain.model.TorrentFileEntry,
    ) {
        val sourceKey = "${req.positionKey}|${req.sourceUri}"
        val existingIds = externalSubtitles.mapTo(HashSet()) { it.id }
        val allowStreamFallback = !XunleiHeatmapClient.isRemoteHttpUrl(req.sourceUri)
        val supportsFetch = downloadTaskManager.supportsCompanionFileFetch(task)

        // Surface all unmounted text subtitles inside the same torrent/magnet task in the panel
        // (even while downloading or unselected) so the user can see progress or tap to fetch.
        val allTaskSubs = SubtitleSupport.findAllTaskTextSubtitles(task, videoEntry)
        val nextPendingOptions = allTaskSubs.asSequence()
            .filter { "task_sub:${task.infoHash}:${it.index}" !in existingIds }
            .map { sub ->
                val langHint = SubtitleSupport.guessSubtitleLanguage(sub.name)
                val langDisplay = SubtitleSupport.formatLanguageDisplayName(langHint)
                val formatLabel = SubtitleSupport.formatSubtitleFormatLabel(
                    mimeType = SubtitleSupport.guessSubtitleMimeType(sub.name),
                    fileName = sub.name,
                )
                val isFetching = sub.index in fetchingCompanionIndices
                val pct = (sub.progress * 100f).toInt().coerceIn(0, 100)
                val statusLabel = when {
                    isFetching -> "拉取中…"
                    sub.sizeBytes > 0L && sub.downloadedBytes >= sub.sizeBytes -> "待加载"
                    pct > 0 -> "下载中 $pct%"
                    else -> "未下载"
                }
                val detailParts = buildList {
                    if (!langDisplay.isNullOrBlank()) add(langDisplay)
                    if (!formatLabel.isNullOrBlank()) add(formatLabel)
                    add(statusLabel)
                }
                PlayerTrackOption(
                    id = "task_sub:${task.infoHash}:${sub.index}",
                    label = SubtitleSupport.buildSubtitleLabel(sub.name),
                    detail = detailParts.joinToString(" · "),
                    sourceTag = "磁力",
                    selected = false,
                    isExternal = true,
                    taskFileIndex = sub.index,
                    isPendingDownload = true,
                    isFetching = isFetching,
                    downloadProgress = sub.progress,
                    canFetchNow = supportsFetch,
                )
            }
            .toList()
        if (nextPendingOptions != pendingTaskSubtitleOptions) {
            pendingTaskSubtitleOptions = nextPendingOptions
            refreshTracks()
        }

        val matchedEntries = SubtitleSupport.findMatchingTaskCompanionEntries(task, videoEntry)
        if (matchedEntries.isEmpty()) {
            pendingCompanionSubtitleIndices = emptySet()
            return
        }

        // Boost missing pieces for companion subtitles immediately and periodically re-assert
        // priority every 3s while incomplete so late torrent handles or seeks never starve them.
        val incompleteIndices = matchedEntries.asSequence()
            .filter { sub ->
                val subId = "task_sub:${task.infoHash}:${sub.index}"
                subId !in existingIds &&
                    (sub.sizeBytes <= 0L || sub.downloadedBytes < sub.sizeBytes)
            }
            .map { it.index }
            .toList()
        pendingCompanionSubtitleIndices = incompleteIndices.toSet()
        val nowMs = System.currentTimeMillis()
        if (incompleteIndices.isNotEmpty() &&
            (boostedCompanionSourceKey != sourceKey || nowMs - lastCompanionBoostAtMs >= 3_000L)
        ) {
            boostedCompanionSourceKey = sourceKey
            lastCompanionBoostAtMs = nowMs
            downloadTaskManager.boostCompanionSubtitles(task.infoHash, incompleteIndices)
        }

        // Fast-exit when all matching companion subtitles are already mounted.
        val unmounted = matchedEntries.filter { "task_sub:${task.infoHash}:${it.index}" !in existingIds }
        if (unmounted.isEmpty()) {
            pendingCompanionSubtitleIndices = emptySet()
            return
        }

        val newlyReady = withContext(Dispatchers.IO) {
            SubtitleSupport.discoverTaskCompanionSubtitles(
                task = task,
                targetVideo = videoEntry,
                allowStreamFallback = allowStreamFallback,
                resolveLocalFile = { subEntry ->
                    downloadTaskManager.resolveCompletedLocalFile(task, subEntry)
                },
                buildStreamUrl = { subEntry ->
                    localStreamServer.buildStreamUrl(
                        infoHash = task.infoHash,
                        fileIndex = subEntry.index,
                        fileName = subEntry.name,
                    )
                },
            ).filter { it.id !in existingIds }
        }
        if (isDestroyed || request?.positionKey != req.positionKey) return

        // Update remaining pending indices after checking completion.
        val readyIds = newlyReady.mapTo(HashSet()) { it.id }
        pendingCompanionSubtitleIndices = unmounted.asSequence()
            .filter { "task_sub:${task.infoHash}:${it.index}" !in readyIds }
            .map { it.index }
            .toSet()

        if (newlyReady.isEmpty()) return

        val shouldAutoSwitch = !userChangedSubtitleThisItem &&
            (savedSubtitleSelection == null || hasAutoMountedOnlineFallback)
        if (shouldAutoSwitch) {
            val preferred = SubtitleAutoSelectPolicy.pickPreferredLocalCompanion(newlyReady)!!
            newlyReady.filter { it.id != preferred.id }.forEach { extra ->
                externalSubtitles.removeAll { it.id == extra.id }
                externalSubtitles.add(extra)
            }
            hasAutoMountedOnlineFallback = false
            autoSubtitleJob?.cancel()
            mountExternalSubtitle(
                req = req,
                item = preferred,
                onlineCandidate = null,
                showNotice = "已加载同目录字幕：${preferred.label}",
                persist = true,
            )
        } else {
            // Surface newly finished companion subtitles in the track list without hijacking user choice.
            newlyReady.forEach { extra ->
                externalSubtitles.removeAll { it.id == extra.id }
                externalSubtitles.add(extra)
            }
            refreshTracks()
        }
    }

    private fun togglePlayPause() {
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
            player.playWhenReady = true
        } else {
            player.playWhenReady = !player.playWhenReady
        }
        updatePipParams()
    }

    private fun seekTo(positionMs: Long) {
        val duration = player.duration.coerceAtLeast(0L)
        val clamped = if (duration > 0L) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        lastSeekInitiatedAtMs = System.currentTimeMillis()
        player.seekTo(clamped)
        uiState = uiState.copy(positionMs = clamped)
    }

    private fun seekBy(deltaMs: Long) {
        seekTo(player.currentPosition + deltaMs)
    }

    private fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 4.0f)
        player.playbackParameters = PlaybackParameters(clamped)
        uiState = uiState.copy(playbackSpeed = clamped)
    }

    private fun toggleOrientationMode() {
        isOrientationInitialized = true
        val next = when (uiState.orientationMode) {
            PlayerOrientationMode.LANDSCAPE -> PlayerOrientationMode.PORTRAIT
            PlayerOrientationMode.PORTRAIT -> PlayerOrientationMode.LANDSCAPE
            PlayerOrientationMode.AUTO -> {
                if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    PlayerOrientationMode.PORTRAIT
                } else {
                    PlayerOrientationMode.LANDSCAPE
                }
            }
        }
        applyOrientationMode(next)
    }

    private fun applySelectedExternalSubtitleOverrideIfNeeded(tracks: Tracks) {
        if (uiState.subtitlesDisabled) return
        val externalTargetId = uiState.selectedExternalSubtitleId?.takeIf { it.isNotBlank() }
        if (externalTargetId != null) {
            val targetLabel = externalSubtitles.firstOrNull { it.id == externalTargetId }?.label
            for (group in tracks.groups) {
                if (group.type != C.TRACK_TYPE_TEXT) continue
                for (trackIdx in 0 until group.length) {
                    if (!group.isTrackSupported(trackIdx)) continue
                    val format = group.getTrackFormat(trackIdx)
                    val matchesId = format.id == externalTargetId || (format.id?.endsWith(":$externalTargetId") == true)
                    val matchesLabel = targetLabel != null && format.label == targetLabel
                    if (matchesId || matchesLabel) {
                        if (!group.isTrackSelected(trackIdx)) {
                            player.trackSelectionParameters = player.trackSelectionParameters
                                .buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIdx))
                                .build()
                        }
                        return
                    }
                }
            }
            return
        }

        val embeddedTargetId = pendingEmbeddedSubtitleId?.takeIf { it.isNotBlank() } ?: return
        tracks.groups.forEachIndexed { groupIdx, group ->
            if (group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            for (trackIdx in 0 until group.length) {
                if (!group.isTrackSupported(trackIdx)) continue
                val format = group.getTrackFormat(trackIdx)
                val resolvedId = format.id?.takeIf { it.isNotBlank() } ?: "text:$groupIdx:$trackIdx"
                if (resolvedId == embeddedTargetId || format.id == embeddedTargetId) {
                    pendingEmbeddedSubtitleId = null
                    if (!group.isTrackSelected(trackIdx)) {
                        player.trackSelectionParameters = player.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIdx))
                            .build()
                    }
                    return
                }
            }
        }
    }

    private fun applyOrientationMode(mode: PlayerOrientationMode) {
        uiState = uiState.copy(orientationMode = mode)
        requestedOrientation = when (mode) {
            PlayerOrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            PlayerOrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            PlayerOrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun refreshTracks() {
        val tracks = player.currentTracks
        val audioOptions = mutableListOf<PlayerTrackOption>()
        val subtitleOptions = mutableListOf<PlayerTrackOption>()

        tracks.groups.forEachIndexed { groupIdx, group ->
            val type = group.type
            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            for (trackIdx in 0 until group.length) {
                if (!group.isTrackSupported(trackIdx)) continue
                val format = group.getTrackFormat(trackIdx)
                val isSelected = group.isTrackSelected(trackIdx)
                val lang = format.language?.takeIf { it.isNotBlank() && it != "und" }
                val label = format.label?.takeIf { it.isNotBlank() }
                    ?: lang
                    ?: if (type == C.TRACK_TYPE_AUDIO) "音轨 ${audioOptions.size + 1}" else "字幕 ${subtitleOptions.size + 1}"

                if (type == C.TRACK_TYPE_AUDIO) {
                    val detailParts = buildList {
                        if (!lang.isNullOrBlank() && lang != label) add(lang)
                        if (format.channelCount > 0) add("${format.channelCount}ch")
                        format.sampleMimeType?.substringAfter('/')?.uppercase()?.let(::add)
                    }
                    audioOptions += PlayerTrackOption(
                        id = "audio:$groupIdx:$trackIdx",
                        label = label,
                        detail = detailParts.joinToString(" · "),
                        selected = isSelected,
                        groupIndex = groupIdx,
                        trackIndex = trackIdx,
                    )
                } else {
                    val extMatch = externalSubtitles.firstOrNull { ext ->
                        format.id == ext.id || (format.id?.endsWith(":${ext.id}") == true)
                    }
                    val sourceTag = when {
                        extMatch == null -> "内嵌"
                        extMatch.id.startsWith("online:") -> "在线"
                        extMatch.isLocalFile -> "本地"
                        else -> "任务"
                    }
                    val langDisplay = SubtitleSupport.formatLanguageDisplayName(extMatch?.language ?: lang)
                    val formatLabel = SubtitleSupport.formatSubtitleFormatLabel(
                        mimeType = extMatch?.mimeType ?: format.sampleMimeType,
                        fileName = extMatch?.label ?: format.label,
                        codecs = if (extMatch == null) format.codecs else null,
                    )
                    val detailParts = buildList {
                        if (!langDisplay.isNullOrBlank()) add(langDisplay)
                        if (!formatLabel.isNullOrBlank()) add(formatLabel)
                    }
                    val trackId = extMatch?.id
                        ?: format.id?.takeIf { it.isNotBlank() }
                        ?: "text:$groupIdx:$trackIdx"
                    subtitleOptions += PlayerTrackOption(
                        id = trackId,
                        label = extMatch?.label ?: label,
                        detail = detailParts.joinToString(" · "),
                        sourceTag = sourceTag,
                        selected = isSelected && !uiState.subtitlesDisabled,
                        isExternal = extMatch != null,
                        groupIndex = groupIdx,
                        trackIndex = trackIdx,
                        subtitleUri = extMatch?.uri,
                    )
                }
            }
        }

        // Also surface any external subtitle not yet reflected in currentTracks (e.g. during initial load).
        for (ext in externalSubtitles) {
            if (subtitleOptions.none { it.id == ext.id }) {
                val langDisplay = SubtitleSupport.formatLanguageDisplayName(ext.language)
                val formatLabel = SubtitleSupport.formatSubtitleFormatLabel(ext.mimeType, ext.label)
                val detailParts = buildList {
                    if (!langDisplay.isNullOrBlank()) add(langDisplay)
                    if (!formatLabel.isNullOrBlank()) add(formatLabel)
                }
                subtitleOptions += PlayerTrackOption(
                    id = ext.id,
                    label = ext.label,
                    detail = detailParts.joinToString(" · "),
                    sourceTag = when {
                        ext.id.startsWith("online:") -> "在线"
                        ext.isLocalFile -> "本地"
                        else -> "任务"
                    },
                    selected = !uiState.subtitlesDisabled && uiState.selectedExternalSubtitleId == ext.id,
                    isExternal = true,
                    subtitleUri = ext.uri,
                )
            }
        }

        uiState = uiState.copy(
            audioTracks = audioOptions,
            subtitleTracks = subtitleOptions + pendingTaskSubtitleOptions.filter { pending ->
                subtitleOptions.none { it.id == pending.id }
            },
        )
    }

    private fun selectAudioTrack(option: PlayerTrackOption) {
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        val override = TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex)
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(override)
            .build()
        refreshTracks()
    }

    private fun setSubtitlesEnabled(enabled: Boolean) {
        if (!enabled) {
            lastSelectedSubtitleId = uiState.subtitleTracks.firstOrNull { it.selected }?.id
                ?: uiState.selectedExternalSubtitleId
                ?: lastSelectedSubtitleId
            selectSubtitleTrack(null)
            return
        }
        val preferred = lastSelectedSubtitleId?.let { targetId ->
            uiState.subtitleTracks.firstOrNull { it.id == targetId }
        }
            ?: uiState.subtitleTracks.firstOrNull { it.selected }
            ?: uiState.subtitleTracks.firstOrNull { it.id == uiState.selectedExternalSubtitleId }
            ?: uiState.subtitleTracks.firstOrNull()
        if (preferred != null) {
            selectSubtitleTrack(preferred)
        } else {
            userChangedSubtitleThisItem = true
            autoSubtitleJob?.cancel()
            request?.let { req ->
                val enabledSelection = SavedSubtitleSelection(disabled = false)
                savedSubtitleSelection = enabledSelection
                persistSubtitleSelection(req.positionKey, req.taskId, enabledSelection)
            }
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
            uiState = uiState.copy(subtitlesDisabled = false)
            refreshTracks()
        }
    }

    private fun selectSubtitleTrack(option: PlayerTrackOption?) {
        if (option != null && option.isPendingDownload && option.taskFileIndex >= 0) {
            fetchPendingTaskSubtitle(option)
            return
        }
        userChangedSubtitleThisItem = true
        autoSubtitleJob?.cancel()
        pendingEmbeddedSubtitleId = null
        val builder = player.trackSelectionParameters.buildUpon()
        if (option == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            player.trackSelectionParameters = builder.build()
            uiState = uiState.copy(subtitlesDisabled = true, selectedExternalSubtitleId = null)
            saveCurrentSubtitleDisabled()
            refreshTracks()
            return
        }

        lastSelectedSubtitleId = option.id
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        val group = if (option.groupIndex >= 0) {
            player.currentTracks.groups.getOrNull(option.groupIndex)
        } else {
            null
        }
        if (group != null) {
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            player.trackSelectionParameters = builder.build()
            uiState = uiState.copy(
                subtitlesDisabled = false,
                selectedExternalSubtitleId = if (option.isExternal) option.id else null,
            )
            saveSelectedTrackOption(option)
            refreshTracks()
        } else if (option.isExternal) {
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            player.trackSelectionParameters = builder.build()
            uiState = uiState.copy(
                subtitlesDisabled = false,
                selectedExternalSubtitleId = option.id,
            )
            saveSelectedTrackOption(option)
            request?.let { req ->
                loadMedia(req, preservePositionMs = player.currentPosition.coerceAtLeast(0L))
            }
        }
    }

    private fun prepareSubtitleSelectionForRequest(
        req: PlayerRequest,
        saved: SavedSubtitleSelection?,
    ): Pair<String?, Boolean> {
        autoSubtitleJob?.cancel()
        autoSubtitleJob = null
        onlineSubtitleMetaById.clear()
        pendingEmbeddedSubtitleId = null
        hasEvaluatedAutoSubtitle = false
        userChangedSubtitleThisItem = false
        hasAutoMountedOnlineFallback = false
        boostedCompanionSourceKey = null
        lastCompanionBoostAtMs = 0L
        pendingCompanionSubtitleIndices = emptySet()
        pendingTaskSubtitleOptions = emptyList()
        fetchingCompanionIndices.clear()
        fetchCompanionJob?.cancel()
        fetchCompanionJob = null

        savedSubtitleSelection = saved

        if (saved == null) {
            val preferredCompanion = SubtitleAutoSelectPolicy.pickPreferredLocalCompanion(externalSubtitles)
            return if (preferredCompanion != null) {
                hasEvaluatedAutoSubtitle = true
                lastSelectedSubtitleId = preferredCompanion.id
                preferredCompanion.id to false
            } else {
                null to false
            }
        }

        hasEvaluatedAutoSubtitle = true
        if (saved.disabled) {
            lastSelectedSubtitleId = saved.trackId
            return null to true
        }

        val savedId = saved.trackId?.takeIf { it.isNotBlank() } ?: return null to false
        lastSelectedSubtitleId = savedId
        if (!saved.isExternal) {
            pendingEmbeddedSubtitleId = savedId
            return null to false
        }

        if (externalSubtitles.any { it.id == savedId }) {
            return savedId to false
        }

        val savedUri = saved.uri?.takeIf { it.isNotBlank() }
        val localFile = if (saved.isLocalFile && savedUri != null) {
            runCatching { File(Uri.parse(savedUri).path ?: "") }.getOrNull()
        } else {
            null
        }
        if (localFile != null && localFile.isFile && localFile.length() > 0L) {
            val restoredItem = PlayerSubtitleItem(
                id = savedId,
                label = saved.label?.takeIf { it.isNotBlank() } ?: localFile.name,
                uri = Uri.fromFile(localFile).toString(),
                mimeType = saved.mimeType?.takeIf { it.isNotBlank() }
                    ?: SubtitleSupport.guessSubtitleMimeType(localFile.name),
                language = saved.language,
                isLocalFile = true,
            )
            externalSubtitles.add(0, restoredItem)
            if (!saved.onlineUrl.isNullOrBlank() || saved.onlineFileId != null) {
                onlineSubtitleMetaById[savedId] = OnlineSubtitleCandidate(
                    id = savedId,
                    name = saved.onlineName?.takeIf { it.isNotBlank() } ?: restoredItem.label,
                    url = saved.onlineUrl.orEmpty(),
                    ext = saved.onlineExt.orEmpty(),
                    languages = listOfNotNull(saved.language),
                    providerId = OnlineSubtitleProviderId.fromWireId(saved.onlineProvider).wireId,
                    remoteFileId = saved.onlineFileId,
                )
            }
            return savedId to false
        }

        // Non-local URI or evicted cache file (re-downloaded separately when onlineUrl is saved).
        if (!saved.isLocalFile && savedUri != null) {
            val restoredItem = PlayerSubtitleItem(
                id = savedId,
                label = saved.label?.takeIf { it.isNotBlank() } ?: "字幕",
                uri = savedUri,
                mimeType = saved.mimeType?.takeIf { it.isNotBlank() } ?: SubtitleSupport.guessSubtitleMimeType(saved.label.orEmpty()),
                language = saved.language,
                isLocalFile = false,
            )
            externalSubtitles.add(0, restoredItem)
            return savedId to false
        }
        return null to false
    }

    private fun fetchPendingTaskSubtitle(option: PlayerTrackOption) {
        val req = request ?: return
        if (req.taskId.isBlank() || option.taskFileIndex < 0) return
        val fileIndex = option.taskFileIndex
        if (fileIndex in fetchingCompanionIndices) {
            uiState = uiState.copy(noticeMessage = "正在拉取该字幕…")
            return
        }
        if (!option.canFetchNow) {
            uiState = uiState.copy(
                noticeMessage = "当前下载引擎暂不支持播放时直接拉取未完成字幕，可切换在线字幕",
            )
            return
        }

        userChangedSubtitleThisItem = true
        autoSubtitleJob?.cancel()
        fetchingCompanionIndices += fileIndex
        pendingTaskSubtitleOptions = pendingTaskSubtitleOptions.map {
            if (it.taskFileIndex == fileIndex) it.copy(isFetching = true, detail = it.detail.substringBeforeLast(" · ") + " · 拉取中…") else it
        }
        refreshTracks()
        uiState = uiState.copy(noticeMessage = "正在拉取磁力字幕：${option.label}")

        fetchCompanionJob?.cancel()
        fetchCompanionJob = lifecycleScope.launch {
            val cacheDir = SubtitleSupport.subtitleCacheDir(this@PlayerActivity, req.positionKey)
            val extFromLabel = option.label.substringAfterLast(" (", "")
                .substringBefore(")")
                .trim()
                .lowercase()
                .takeIf { it in setOf("srt", "ass", "ssa", "vtt") }
                ?: "srt"
            val stemFromLabel = option.label.substringBeforeLast(" (").ifBlank { "sub_$fileIndex" }
            val safeName = SubtitleSupport.sanitizeFileName("$stemFromLabel.$extFromLabel")
            val tempDest = File(cacheDir, "fetched_${fileIndex}_$safeName")
            val result = downloadTaskManager.fetchCompanionFile(
                taskId = req.taskId,
                fileIndex = fileIndex,
                activeVideoFileIndex = req.fileIndex,
                destFile = tempDest,
                maxBytes = dev.koft.veladl.domain.model.MAX_AUTO_SUBTITLE_BYTES,
                allowBriefPause = true,
            )
            fetchingCompanionIndices -= fileIndex
            if (isDestroyed || request?.positionKey != req.positionKey) return@launch

            result.onSuccess { fetchedFile ->
                val normalizedFile = withContext(Dispatchers.IO) {
                    val utf8 = SubtitleDecoder.normalizeToUtf8(fetchedFile.readBytes())
                    fetchedFile.writeBytes(utf8)
                    fetchedFile
                }
                val item = PlayerSubtitleItem(
                    id = option.id,
                    label = option.label,
                    uri = Uri.fromFile(normalizedFile).toString(),
                    mimeType = SubtitleSupport.guessSubtitleMimeType(normalizedFile.name),
                    language = SubtitleSupport.guessSubtitleLanguage(option.label),
                    isLocalFile = true,
                )
                pendingTaskSubtitleOptions = pendingTaskSubtitleOptions.filterNot { it.id == option.id }
                mountExternalSubtitle(
                    req = req,
                    item = item,
                    onlineCandidate = null,
                    showNotice = "已挂载磁力字幕：${item.label}",
                    persist = true,
                )
            }.onFailure { err ->
                pendingTaskSubtitleOptions = pendingTaskSubtitleOptions.map {
                    if (it.taskFileIndex == fileIndex) it.copy(isFetching = false) else it
                }
                refreshTracks()
                uiState = uiState.copy(
                    noticeMessage = err.message ?: "拉取字幕失败，请稍候重试",
                )
            }
        }
    }

    private fun redownloadSavedOnlineSubtitleIfNeeded(req: PlayerRequest) {
        val saved = savedSubtitleSelection ?: return
        if (saved.disabled || !saved.isExternal) return
        val savedId = saved.trackId?.takeIf { it.isNotBlank() } ?: return
        if (externalSubtitles.any { it.id == savedId }) return
        val providerId = OnlineSubtitleProviderId.fromWireId(saved.onlineProvider)
        val hasRef = when (providerId) {
            OnlineSubtitleProviderId.OPENSUBTITLES, OnlineSubtitleProviderId.ASSRT -> saved.onlineFileId != null
            OnlineSubtitleProviderId.XUNLEI -> !saved.onlineUrl.isNullOrBlank()
        }
        if (!hasRef) return

        val candidate = OnlineSubtitleCandidate(
            id = savedId,
            name = saved.onlineName?.takeIf { it.isNotBlank() } ?: saved.label.orEmpty(),
            url = saved.onlineUrl.orEmpty(),
            ext = saved.onlineExt.orEmpty(),
            languages = listOfNotNull(saved.language),
            providerId = providerId.wireId,
            remoteFileId = saved.onlineFileId,
        )
        autoSubtitleJob?.cancel()
        autoSubtitleJob = lifecycleScope.launch {
            val cacheDir = SubtitleSupport.subtitleCacheDir(this@PlayerActivity, req.positionKey)
            val result = subtitleProviderFor(providerId).downloadToCache(candidate, cacheDir)
            if (isDestroyed || request?.positionKey != req.positionKey || userChangedSubtitleThisItem) return@launch
            result.onSuccess { item ->
                onlineSubtitleMetaById[item.id] = candidate
                mountExternalSubtitle(req, item, onlineCandidate = candidate, showNotice = null)
            }
        }
    }

    private fun evaluateAutoSubtitleIfNeeded() {
        val req = request ?: return
        if (hasEvaluatedAutoSubtitle || savedSubtitleSelection != null || userChangedSubtitleThisItem) return
        hasEvaluatedAutoSubtitle = true

        if (externalSubtitles.isNotEmpty()) return

        // Prefer embedded Chinese subtitle track when present.
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            for (trackIdx in 0 until group.length) {
                if (!group.isTrackSupported(trackIdx)) continue
                val format = group.getTrackFormat(trackIdx)
                if (SubtitleAutoSelectPolicy.isChineseSubtitle(format.language, format.label)) {
                    if (!group.isTrackSelected(trackIdx)) {
                        player.trackSelectionParameters = player.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIdx))
                            .build()
                    }
                    return
                }
            }
        }

        // No saved selection, no companion subtitle, and no embedded Chinese subtitle: silently search Xunlei.
        val defaultQuery = XunleiSubtitleClient.buildDefaultQuery(req.fileName, req.title)
        val fallbackQuery = XunleiSubtitleClient.buildFallbackQuery(req.fileName, req.title)
        if (defaultQuery.isBlank() && fallbackQuery.isNullOrBlank()) return

        autoSubtitleJob?.cancel()
        autoSubtitleJob = lifecycleScope.launch {
            val cid = withContext(Dispatchers.IO) {
                resolveXunleiCidIfReady(req)
            }
            if (isDestroyed || request?.positionKey != req.positionKey || userChangedSubtitleThisItem) return@launch

            val searchResult = xunleiSubtitleClient.search(
                query = defaultQuery.ifBlank { fallbackQuery.orEmpty() },
                cid = cid,
                fallbackQuery = if (defaultQuery.isNotBlank()) fallbackQuery else null,
            )
            if (isDestroyed || request?.positionKey != req.positionKey || userChangedSubtitleThisItem) return@launch

            val candidates = searchResult.getOrNull().orEmpty()
            val best = SubtitleAutoSelectPolicy.pickAutoOnlineCandidate(candidates) ?: return@launch

            val cacheDir = SubtitleSupport.subtitleCacheDir(this@PlayerActivity, req.positionKey)
            val downloadResult = xunleiSubtitleClient.downloadToCache(best, cacheDir)
            if (isDestroyed || request?.positionKey != req.positionKey || userChangedSubtitleThisItem) return@launch

            downloadResult.onSuccess { item ->
                onlineSubtitleMetaById[item.id] = best
                hasAutoMountedOnlineFallback = true
                // Skip persisting the auto-matched online subtitle while a same-folder companion
                // subtitle is still downloading so the companion takes over once complete.
                val shouldPersist = pendingCompanionSubtitleIndices.isEmpty()
                mountExternalSubtitle(
                    req = req,
                    item = item,
                    onlineCandidate = best,
                    showNotice = "已自动匹配字幕：${item.label}",
                    persist = shouldPersist,
                )
            }
        }
    }

    private fun mountExternalSubtitle(
        req: PlayerRequest,
        item: PlayerSubtitleItem,
        onlineCandidate: OnlineSubtitleCandidate?,
        showNotice: String?,
        persist: Boolean = true,
    ) {
        externalSubtitles.removeAll { it.id == item.id }
        externalSubtitles.add(0, item)
        lastSelectedSubtitleId = item.id
        if (persist) {
            saveExternalSubtitleItem(req.positionKey, item, onlineCandidate)
        }
        uiState = uiState.copy(
            subtitlesDisabled = false,
            selectedExternalSubtitleId = item.id,
            onlineSubtitles = if (onlineCandidate != null) {
                uiState.onlineSubtitles.copy(
                    downloadedIds = uiState.onlineSubtitles.downloadedIds + item.id,
                )
            } else {
                uiState.onlineSubtitles
            },
            noticeMessage = showNotice ?: uiState.noticeMessage,
        )
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        loadMedia(req, preservePositionMs = player.currentPosition.coerceAtLeast(0L))
    }

    private fun saveCurrentSubtitleDisabled() {
        val req = request ?: return
        val selection = SavedSubtitleSelection(
            disabled = true,
            trackId = lastSelectedSubtitleId,
        )
        savedSubtitleSelection = selection
        persistSubtitleSelection(req.positionKey, req.taskId, selection)
    }

    private fun saveSelectedTrackOption(option: PlayerTrackOption) {
        val req = request ?: return
        val selection = if (option.isExternal) {
            val extItem = externalSubtitles.firstOrNull { it.id == option.id }
            val onlineMeta = onlineSubtitleMetaById[option.id]
            SavedSubtitleSelection(
                disabled = false,
                trackId = option.id,
                isExternal = true,
                label = extItem?.label ?: option.label,
                uri = extItem?.uri ?: option.subtitleUri,
                mimeType = extItem?.mimeType,
                language = extItem?.language,
                isLocalFile = extItem?.isLocalFile ?: false,
                onlineUrl = onlineMeta?.url,
                onlineName = onlineMeta?.name,
                onlineExt = onlineMeta?.ext,
                onlineProvider = onlineMeta?.providerId,
                onlineFileId = onlineMeta?.remoteFileId,
            )
        } else {
            SavedSubtitleSelection(
                disabled = false,
                trackId = option.id,
                isExternal = false,
                label = option.label,
            )
        }
        savedSubtitleSelection = selection
        persistSubtitleSelection(req.positionKey, req.taskId, selection)
    }

    private fun saveExternalSubtitleItem(
        positionKey: String,
        item: PlayerSubtitleItem,
        onlineCandidate: OnlineSubtitleCandidate?,
    ) {
        val selection = SavedSubtitleSelection(
            disabled = false,
            trackId = item.id,
            isExternal = true,
            label = item.label,
            uri = item.uri,
            mimeType = item.mimeType,
            language = item.language,
            isLocalFile = item.isLocalFile,
            onlineUrl = onlineCandidate?.url,
            onlineName = onlineCandidate?.name,
            onlineExt = onlineCandidate?.ext,
            onlineProvider = onlineCandidate?.providerId,
            onlineFileId = onlineCandidate?.remoteFileId,
        )
        savedSubtitleSelection = selection
        persistSubtitleSelection(positionKey, request?.taskId.orEmpty(), selection)
    }

    private fun persistSubtitleSelection(
        positionKey: String,
        taskId: String,
        selection: SavedSubtitleSelection,
    ) {
        val store = playbackHistoryStore
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            runCatching { store.saveSubtitleSelection(positionKey, taskId, selection) }
        }
    }

    private fun importLocalSubtitleUri(uri: Uri) {
        val req = request ?: return
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                SubtitleSupport.importLocalSubtitle(
                    context = this@PlayerActivity,
                    uri = uri,
                    cacheKey = req.positionKey,
                )
            }
            result.onSuccess { item ->
                userChangedSubtitleThisItem = true
                autoSubtitleJob?.cancel()
                pendingEmbeddedSubtitleId = null
                mountExternalSubtitle(
                    req = req,
                    item = item,
                    onlineCandidate = null,
                    showNotice = "已挂载字幕：${item.label}",
                )
            }.onFailure { err ->
                uiState = uiState.copy(noticeMessage = err.message ?: "导入字幕失败")
            }
        }
    }

    private fun subtitleProviderFor(providerId: OnlineSubtitleProviderId): SubtitleProvider = when (providerId) {
        OnlineSubtitleProviderId.XUNLEI -> xunleiSubtitleClient
        OnlineSubtitleProviderId.OPENSUBTITLES -> openSubtitlesClient
        OnlineSubtitleProviderId.ASSRT -> assrtSubtitleClient
    }

    private fun selectOnlineSubtitleProvider(providerId: OnlineSubtitleProviderId) {
        if (uiState.onlineSubtitles.activeProviderId == providerId) return
        uiState = uiState.copy(
            onlineSubtitles = uiState.onlineSubtitles.switchProvider(providerId),
        )
    }

    private fun searchOnlineSubtitles(rawQuery: String) {
        val req = request ?: return
        val providerId = uiState.onlineSubtitles.activeProviderId
        val query = rawQuery.trim()
            .ifBlank { XunleiSubtitleClient.buildDefaultQuery(req.fileName, req.title) }
        val defaultQuery = XunleiSubtitleClient.buildDefaultQuery(req.fileName, req.title)
        val fallbackQuery = if (query.equals(defaultQuery, ignoreCase = true)) {
            XunleiSubtitleClient.buildFallbackQuery(req.fileName, req.title)
        } else {
            null
        }

        if (!uiState.onlineSubtitles.isProviderConfigured(providerId)) {
            uiState = uiState.copy(
                onlineSubtitles = uiState.onlineSubtitles.copy(query = query).withProviderState(
                    providerId = providerId,
                    providerState = OnlineSubtitleProviderState(
                        hasSearched = false,
                        isSearching = false,
                        results = emptyList(),
                        errorMessage = null,
                    ),
                ),
            )
            return
        }

        onlineSubtitleSearchJob?.cancel()
        val prevState = uiState.onlineSubtitles.stateFor(providerId)
        uiState = uiState.copy(
            onlineSubtitles = uiState.onlineSubtitles.copy(query = query).withProviderState(
                providerId = providerId,
                providerState = prevState.copy(
                    hasSearched = true,
                    isSearching = true,
                    errorMessage = null,
                ),
            ),
        )

        onlineSubtitleSearchJob = lifecycleScope.launch {
            val (cid, hashPair) = withContext(Dispatchers.IO) {
                when (providerId) {
                    OnlineSubtitleProviderId.XUNLEI -> resolveXunleiCidIfReady(req) to null
                    OnlineSubtitleProviderId.OPENSUBTITLES -> null to resolveOpenSubtitlesMovieHashIfReady(req)
                    OnlineSubtitleProviderId.ASSRT -> null to null
                }
            }
            if (isDestroyed || request?.positionKey != req.positionKey) return@launch

            val result = subtitleProviderFor(providerId).search(
                SubtitleSearchRequest(
                    query = query,
                    fallbackQuery = fallbackQuery,
                    fileName = req.fileName,
                    xunleiCid = cid,
                    movieHash = hashPair?.first,
                    movieByteSize = hashPair?.second,
                ),
            )
            if (isDestroyed || request?.positionKey != req.positionKey) return@launch

            result.onSuccess { candidates ->
                val mountedIds = externalSubtitles.mapTo(HashSet()) { it.id }
                val mergedDownloaded = uiState.onlineSubtitles.downloadedIds +
                    candidates.mapNotNull { c -> c.id.takeIf { it in mountedIds } }
                uiState = uiState.copy(
                    onlineSubtitles = uiState.onlineSubtitles.copy(
                        query = query,
                        downloadedIds = mergedDownloaded,
                    ).withProviderState(
                        providerId = providerId,
                        providerState = OnlineSubtitleProviderState(
                            hasSearched = true,
                            isSearching = false,
                            results = candidates,
                            errorMessage = null,
                        ),
                    ),
                )
            }.onFailure { err ->
                uiState = uiState.copy(
                    onlineSubtitles = uiState.onlineSubtitles.copy(query = query).withProviderState(
                        providerId = providerId,
                        providerState = prevState.copy(
                            hasSearched = true,
                            isSearching = false,
                            errorMessage = err.message ?: "搜索字幕失败",
                        ),
                    ),
                )
            }
        }
    }

    private fun selectOnlineSubtitle(candidate: OnlineSubtitleCandidate) {
        val req = request ?: return
        val existingTrack = uiState.subtitleTracks.firstOrNull { it.id == candidate.id }
        if (existingTrack != null) {
            selectSubtitleTrack(existingTrack)
            uiState = uiState.copy(noticeMessage = "已切换字幕：${existingTrack.label}")
            return
        }

        val providerId = OnlineSubtitleProviderId.fromWireId(candidate.providerId)
        onlineSubtitleDownloadJob?.cancel()
        uiState = uiState.copy(
            onlineSubtitles = uiState.onlineSubtitles.copy(
                downloadingId = candidate.id,
            ),
        )

        onlineSubtitleDownloadJob = lifecycleScope.launch {
            val cacheDir = SubtitleSupport.subtitleCacheDir(this@PlayerActivity, req.positionKey)
            val result = subtitleProviderFor(providerId).downloadToCache(candidate, cacheDir)
            if (isDestroyed || request?.positionKey != req.positionKey) return@launch

            result.onSuccess { item ->
                userChangedSubtitleThisItem = true
                autoSubtitleJob?.cancel()
                pendingEmbeddedSubtitleId = null
                onlineSubtitleMetaById[item.id] = candidate
                uiState = uiState.copy(
                    onlineSubtitles = uiState.onlineSubtitles.copy(
                        downloadingId = null,
                        downloadedIds = uiState.onlineSubtitles.downloadedIds + item.id,
                    ),
                )
                mountExternalSubtitle(
                    req = req,
                    item = item,
                    onlineCandidate = candidate,
                    showNotice = "已挂载字幕：${item.label}",
                )
            }.onFailure { err ->
                uiState = uiState.copy(
                    onlineSubtitles = uiState.onlineSubtitles.copy(
                        downloadingId = null,
                    ),
                    noticeMessage = err.message ?: "下载字幕失败",
                )
            }
        }
    }

    private suspend fun resolveOpenSubtitlesMovieHashIfReady(req: PlayerRequest): Pair<String, Long>? {
        if (req.isLocalFile) {
            val file = runCatching { File(Uri.parse(req.sourceUri).path ?: "") }.getOrNull() ?: return null
            return OpenSubtitlesMovieHasher.computeHashFromFile(file)
        }
        if (req.taskId.isBlank()) return null
        val task = runCatching { taskRepository.getTask(req.taskId.lowercase()) }.getOrNull() ?: return null
        val entry = task.files.firstOrNull { it.index == req.fileIndex } ?: return null
        val localFile = downloadTaskManager.resolveCompletedLocalFile(task, entry)
        if (localFile != null) {
            return OpenSubtitlesMovieHasher.computeHashFromFile(localFile)
        }
        val size = entry.sizeBytes
        if (size < OpenSubtitlesMovieHasher.MIN_HASH_FILE_BYTES) return null
        val chunk = OpenSubtitlesMovieHasher.HASH_CHUNK_BYTES
        val tailOffset = size - chunk
        val headReady = downloadTaskManager.isRangeLocallyReady(task.infoHash, entry.index, 0L, chunk)
        val tailReady = downloadTaskManager.isRangeLocallyReady(task.infoHash, entry.index, tailOffset, chunk)
        if (!headReady || !tailReady) return null
        val isStale = { isDestroyed || request?.positionKey != req.positionKey }
        val head = downloadTaskManager.readRange(task.infoHash, entry.index, 0L, chunk, isStale, timeoutMs = 1_500L)
            ?: return null
        val tail = downloadTaskManager.readRange(task.infoHash, entry.index, tailOffset, chunk, isStale, timeoutMs = 1_500L)
            ?: return null
        if (head.size < chunk || tail.size < chunk) return null
        val hash = OpenSubtitlesMovieHasher.computeHash(size, head, tail) ?: return null
        return hash to size
    }

    private suspend fun resolveXunleiCidIfReady(req: PlayerRequest): String? {
        if (req.isLocalFile) {
            val file = runCatching { File(Uri.parse(req.sourceUri).path ?: "") }.getOrNull() ?: return null
            return XunleiCidHasher.computeCidFromFile(file)
        }
        if (req.taskId.isBlank()) return null
        val task = runCatching { taskRepository.getTask(req.taskId.lowercase()) }.getOrNull() ?: return null
        val entry = task.files.firstOrNull { it.index == req.fileIndex } ?: return null
        val localFile = downloadTaskManager.resolveCompletedLocalFile(task, entry)
        if (localFile != null) {
            return XunleiCidHasher.computeCidFromFile(localFile)
        }
        val size = entry.sizeBytes
        if (size < XunleiCidHasher.CID_MIN_THREE_WINDOW_BYTES) return null
        val window = XunleiCidHasher.CID_WINDOW_BYTES
        val midOffset = size / 3L
        val tailOffset = size - window
        val headReady = downloadTaskManager.isRangeLocallyReady(task.infoHash, entry.index, 0L, window)
        val midReady = downloadTaskManager.isRangeLocallyReady(task.infoHash, entry.index, midOffset, window)
        val tailReady = downloadTaskManager.isRangeLocallyReady(task.infoHash, entry.index, tailOffset, window)
        if (!headReady || !midReady || !tailReady) return null
        val isStale = { isDestroyed || request?.positionKey != req.positionKey }
        val head = downloadTaskManager.readRange(task.infoHash, entry.index, 0L, window, isStale, timeoutMs = 1_500L)
            ?: return null
        val mid = downloadTaskManager.readRange(task.infoHash, entry.index, midOffset, window, isStale, timeoutMs = 1_500L)
            ?: return null
        val tail = downloadTaskManager.readRange(task.infoHash, entry.index, tailOffset, window, isStale, timeoutMs = 1_500L)
            ?: return null
        if (head.size < window || mid.size < window || tail.size < window) return null
        return XunleiCidHasher.computeCidFromWindows(head, mid, tail)
    }

    private fun cancelHeatmapLoad(clearUi: Boolean) {
        heatmapJob?.cancel()
        heatmapJob = null
        activeHeatmapSourceKey = null
        if (clearUi && uiState.heatmapPoints.isNotEmpty()) {
            uiState = uiState.copy(heatmapPoints = emptyList())
        }
    }

    private fun loadHeatmapForRequest(req: PlayerRequest) {
        val sourceKey = "${req.positionKey}|${req.sourceUri}|${req.isLocalFile}"
        if (activeHeatmapSourceKey == sourceKey && (heatmapJob?.isActive == true || uiState.heatmapPoints.isNotEmpty())) {
            return
        }
        heatmapJob?.cancel()
        activeHeatmapSourceKey = sourceKey
        heatmapJob = lifecycleScope.launch {
            try {
                val resolved = withContext(Dispatchers.IO) {
                    resolveHeatmapGcid(req)
                } ?: return@launch
                if (isDestroyed || activeHeatmapSourceKey != sourceKey) return@launch
                val (gcid, isLocal) = resolved
                val points = xunleiHeatmapClient.fetchHeatmap(gcid = gcid, isLocal = isLocal)
                if (isDestroyed || activeHeatmapSourceKey != sourceKey) return@launch
                uiState = uiState.copy(heatmapPoints = points)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Heatmap is strictly optional; degrade silently without interrupting playback.
            }
        }
    }

    private suspend fun resolveHeatmapGcid(req: PlayerRequest): Pair<String, Boolean>? {
        val ctx = coroutineContext
        if (req.isLocalFile) {
            val file = runCatching { File(Uri.parse(req.sourceUri).path ?: "") }.getOrNull() ?: return null
            val gcid = XunleiGcidHasher.computeGcidCached(file) { ctx.ensureActive() }
                ?: return null
            return gcid to true
        }

        if (req.taskId.isNotBlank()) {
            val task = runCatching { taskRepository.getTask(req.taskId.lowercase()) }.getOrNull()
            val entry = task?.files?.firstOrNull { it.index == req.fileIndex }
            if (task != null && entry != null) {
                val localFile = downloadTaskManager.resolveCompletedLocalFile(task, entry)
                if (localFile != null) {
                    val gcid = XunleiGcidHasher.computeGcidCached(localFile) { ctx.ensureActive() }
                        ?: return null
                    return gcid to true
                }
            }
        }

        if (XunleiHeatmapClient.isRemoteHttpUrl(req.sourceUri)) {
            val gcid = xunleiHeatmapClient.queryGcidForUrl(req.sourceUri) ?: return null
            return gcid to false
        }

        // Incomplete BitTorrent streams served via loopback skip heatmap so playback never stalls.
        return null
    }

    private fun shiftEpisode(delta: Int) {
        val episodes = uiState.episodes
        val currentIdx = episodes.indexOfFirst { it.fileIndex == uiState.currentFileIndex }
        if (currentIdx < 0) return
        val target = episodes.getOrNull(currentIdx + delta) ?: return
        switchEpisode(target)
    }

    private fun switchEpisode(target: PlayerEpisodeItem) {
        val currentReq = request ?: return
        if (target.fileIndex == currentReq.fileIndex) return
        saveCurrentPosition()

        switchEpisodeJob?.cancel()
        switchEpisodeJob = lifecycleScope.launch {
            val task = withContext(Dispatchers.IO) {
                runCatching { taskRepository.getTask(currentReq.taskId.lowercase()) }.getOrNull()
            } ?: return@launch
            val entry = task.files.firstOrNull { it.index == target.fileIndex } ?: return@launch

            val localFile = withContext(Dispatchers.IO) {
                downloadTaskManager.resolveCompletedLocalFile(task, entry)
            }
            var directStreamUrl: String? = null
            val (sourceUri, isLocal) = if (localFile != null) {
                Uri.fromFile(localFile).toString() to true
            } else {
                withContext(Dispatchers.IO) {
                    TorrentForegroundService.ensureRunning(this@PlayerActivity)
                    downloadTaskManager.preparePlaybackPriority(
                        task.infoHash,
                        entry.index,
                        currentReq.sequentialStreaming,
                    )
                    val direct = downloadTaskManager.resolveDirectStreamUrl(task, entry.index)
                    directStreamUrl = direct
                    val url = direct ?: localStreamServer.buildStreamUrl(
                        infoHash = task.infoHash,
                        fileIndex = entry.index,
                        fileName = entry.name,
                    )
                    url to false
                }
            }
            val companionSubs = withContext(Dispatchers.IO) {
                val diskSubs = if (localFile != null) {
                    SubtitleSupport.discoverCompanionSubtitles(localFile)
                } else {
                    emptyList()
                }
                if (diskSubs.isNotEmpty()) {
                    diskSubs
                } else {
                    SubtitleSupport.discoverTaskCompanionSubtitles(
                        task = task,
                        targetVideo = entry,
                        allowStreamFallback = !isLocal && directStreamUrl == null,
                        resolveLocalFile = { subEntry ->
                            downloadTaskManager.resolveCompletedLocalFile(task, subEntry)
                        },
                        buildStreamUrl = { subEntry ->
                            localStreamServer.buildStreamUrl(
                                infoHash = task.infoHash,
                                fileIndex = subEntry.index,
                                fileName = subEntry.name,
                            )
                        },
                    )
                }
            }

            if (isDestroyed || request?.fileIndex != currentReq.fileIndex) return@launch
            val nextReq = currentReq.copy(
                fileIndex = entry.index,
                fileName = entry.name,
                title = target.title.ifBlank { entry.name },
                sourceUri = sourceUri,
                isLocalFile = isLocal,
                subtitles = companionSubs,
            )
            releaseStreamingSessionIfNeeded(currentReq, nextReq)
            onlineSubtitleSearchJob?.cancel()
            onlineSubtitleDownloadJob?.cancel()
            cancelHeatmapLoad(clearUi = false)
            request = nextReq
            externalSubtitles = companionSubs.toMutableList()
            lastSelectedSubtitleId = null
            hasAppliedResumePosition = false
            hasEverReachedReady = false
            isBufferingSessionActive = false
            bufferingBytesTransferred.set(0L)
            latestPlayerReadSpeedBytes = 0L
            readSpeedWindowBytes.set(0L)
            readSpeedWindowStartMs.set(0L)
            activeFileSizeBytes = nextReq.episodes
                .firstOrNull { it.fileIndex == nextReq.fileIndex }?.sizeBytes ?: 0L
            loadedHistoryRecord = null
            uiState = uiState.copy(
                title = nextReq.title,
                fileName = nextReq.fileName,
                currentFileIndex = nextReq.fileIndex,
                errorMessage = null,
                selectedExternalSubtitleId = null,
                subtitlesDisabled = false,
                onlineSubtitles = OnlineSubtitleUiState(
                    query = XunleiSubtitleClient.buildDefaultQuery(
                        fileName = nextReq.fileName,
                        title = nextReq.title,
                    ),
                ),
                telemetry = PlayerStreamTelemetry(isStreaming = !isLocal),
                heatmapPoints = emptyList(),
            )
            val activeCastDevice = castSessionManager.state.value.takeIf { it.isConnected }?.device
            if (activeCastDevice != null) {
                castToDevice(activeCastDevice, initialPositionMs = 0L, reqOverride = nextReq)
            } else {
                prepareAndLoadMedia(nextReq)
            }
        }
    }

    private fun onOpenCastPanel() {
        castSessionManager.startDiscovery()
    }

    private fun castToDevice(
        device: CastDevice,
        initialPositionMs: Long? = null,
        reqOverride: PlayerRequest? = null,
    ) {
        val req = reqOverride ?: request ?: return
        val resumePosMs = initialPositionMs ?: if (::player.isInitialized) {
            player.currentPosition.coerceAtLeast(0L)
        } else {
            0L
        }
        lifecycleScope.launch {
            val (localFile, activeSub) = withContext(Dispatchers.IO) {
                val file = resolveLocalFileForRequest(req)
                val sub = resolveActiveLocalSubtitleFile()
                file to sub
            }
            withContext(Dispatchers.IO) {
                TorrentForegroundService.ensureRunning(this@PlayerActivity)
                if (req.taskId.isNotBlank() && localFile == null) {
                    downloadTaskManager.preparePlaybackPriority(
                        req.taskId,
                        req.fileIndex,
                        req.sequentialStreaming,
                    )
                }
            }
            if (req.taskId.isNotBlank()) {
                ActivePlaybackState.markActive(req.taskId, req.fileIndex)
            }
            if (::player.isInitialized) {
                player.pause()
                updateKeepScreenOn(false)
            }
            val sizeBytes = activeFileSizeBytes.takeIf { it > 0L } ?: (localFile?.length() ?: 0L)
            castSessionManager.castToDevice(
                device = device,
                taskId = req.taskId,
                fileIndex = req.fileIndex,
                title = req.title,
                fileName = req.fileName,
                completedLocalFile = localFile,
                sizeBytes = sizeBytes,
                initialPositionMs = resumePosMs,
                subtitleFile = activeSub?.first,
                subtitleMimeType = activeSub?.second?.mimeType,
                subtitleExtension = activeSub?.first?.extension?.ifBlank { "srt" },
                subtitleLanguage = activeSub?.second?.language,
                subtitleLabel = activeSub?.second?.label,
            )
            uiState = uiState.copy(noticeMessage = "正在连接到 ${device.friendlyName}…")
        }
    }

    private fun stopCasting() {
        val lastPosMs = castSessionManager.stopCast(closeLanServer = true)
        val req = request
        if (::player.isInitialized && req != null) {
            if (loadedPlayerMediaKey != req.positionKey) {
                uiState = uiState.copy(errorMessage = null)
                loadMedia(req, preservePositionMs = lastPosMs.takeIf { it > 1_000L })
            } else {
                if (lastPosMs > 1_000L) {
                    player.seekTo(lastPosMs)
                }
                player.play()
            }
        }
        uiState = uiState.copy(noticeMessage = "已断开投屏，恢复本机播放")
    }

    private fun copyLanShareLink() {
        val req = request ?: return
        lifecycleScope.launch {
            val url = ensureLanShareUrl(req) ?: return@launch
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("velaDL 投屏链接", url))
            uiState = uiState.copy(noticeMessage = "已复制局域网播放链接")
        }
    }

    private fun shareLanShareLink() {
        val req = request ?: return
        lifecycleScope.launch {
            val url = ensureLanShareUrl(req) ?: return@launch
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, req.title.ifBlank { req.fileName })
                putExtra(Intent.EXTRA_TEXT, url)
            }
            runCatching {
                startActivity(Intent.createChooser(shareIntent, "分享局域网播放链接"))
            }.onFailure {
                uiState = uiState.copy(noticeMessage = "无法打开系统分享")
            }
        }
    }

    private suspend fun ensureLanShareUrl(req: PlayerRequest): String? {
        val snapshot = castSessionManager.state.value
        val existing = snapshot.lanShareUrl?.takeIf { it.isNotBlank() }
        val matchesCurrentMedia = snapshot.lanShareTaskId.equals(req.taskId, ignoreCase = true) &&
            snapshot.lanShareFileIndex == req.fileIndex
        if (existing != null && matchesCurrentMedia && castSessionManager.isActiveForService) return existing
        val localFile = withContext(Dispatchers.IO) { resolveLocalFileForRequest(req) }
        val result = withContext(Dispatchers.IO) {
            TorrentForegroundService.ensureRunning(this@PlayerActivity)
            castSessionManager.prepareLanShareUrl(
                taskId = req.taskId,
                fileIndex = req.fileIndex,
                fileName = req.fileName,
                completedLocalFile = localFile,
            )
        }
        return result.getOrElse { err ->
            uiState = uiState.copy(noticeMessage = err.message ?: "生成局域网链接失败")
            null
        }
    }

    private fun resolveLocalFileForRequest(req: PlayerRequest): File? {
        if (!req.isLocalFile) return null
        val path = runCatching { Uri.parse(req.sourceUri).path }.getOrNull().orEmpty()
        if (path.isBlank()) return null
        return File(path).takeIf { it.exists() && it.isFile }
    }

    private fun resolveActiveLocalSubtitleFile(): Pair<File, PlayerSubtitleItem>? {
        if (uiState.subtitlesDisabled) return null
        val selectedId = uiState.selectedExternalSubtitleId ?: return null
        val item = externalSubtitles.firstOrNull { it.id == selectedId && it.isLocalFile } ?: return null
        val path = runCatching { Uri.parse(item.uri).path }.getOrNull().orEmpty()
        val file = if (path.isNotBlank()) File(path) else return null
        return if (file.exists() && file.isFile) file to item else null
    }

    private fun handoffToExternalPlayer() {
        val req = request ?: return
        saveCurrentPosition()
        handedOffToExternal = true
        ActivePlaybackState.clear(req.taskId, req.fileIndex)
        val result = if (req.isLocalFile) {
            val file = runCatching { File(Uri.parse(req.sourceUri).path ?: "") }.getOrNull()
            if (file != null && file.exists()) {
                ExternalPlayerLauncher.launchFile(
                    context = this,
                    file = file,
                    fileName = req.fileName,
                    preferredPackage = req.preferredExternalPackage,
                )
            } else {
                PlayerLaunchResult.NotFound("无法访问本地文件")
            }
        } else {
            ExternalPlayerLauncher.launchStream(
                context = this,
                streamUrl = req.sourceUri,
                fileName = req.fileName,
                preferredPackage = req.preferredExternalPackage,
            )
        }

        if (result is PlayerLaunchResult.Launched) {
            finish()
        } else if (result is PlayerLaunchResult.NotFound) {
            handedOffToExternal = false
            ActivePlaybackState.markActive(req.taskId, req.fileIndex)
            uiState = uiState.copy(noticeMessage = result.message)
        }
    }

    private fun buildPipParams(): PictureInPictureParams {
        val ratio = PlayerGestures.clampPipAspectRatio(uiState.videoWidth, uiState.videoHeight)
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .setActions(buildPipActions())

        playerViewRef?.let { view ->
            val rect = Rect()
            if (view.getGlobalVisibleRect(rect) && !rect.isEmpty) {
                builder.setSourceRectHint(rect)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val playing = ::player.isInitialized && player.isPlaying
            builder.setAutoEnterEnabled(playing && !uiState.isLocked && !handedOffToExternal)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun buildPipActions(): List<RemoteAction> {
        val rewindIntent = PendingIntent.getBroadcast(
            this,
            REQ_PIP_REWIND,
            Intent(ACTION_PIP_CONTROL).setPackage(packageName).putExtra(EXTRA_PIP_ACTION, PIP_ACTION_REWIND),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val playPauseIntent = PendingIntent.getBroadcast(
            this,
            REQ_PIP_PLAY_PAUSE,
            Intent(ACTION_PIP_CONTROL).setPackage(packageName).putExtra(EXTRA_PIP_ACTION, PIP_ACTION_TOGGLE_PLAY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val forwardIntent = PendingIntent.getBroadcast(
            this,
            REQ_PIP_FORWARD,
            Intent(ACTION_PIP_CONTROL).setPackage(packageName).putExtra(EXTRA_PIP_ACTION, PIP_ACTION_FORWARD),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val isPlaying = ::player.isInitialized && player.isPlaying
        return listOf(
            RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_rew),
                getString(R.string.player_pip_rewind),
                getString(R.string.player_pip_rewind),
                rewindIntent,
            ),
            RemoteAction(
                Icon.createWithResource(
                    this,
                    if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                ),
                getString(if (isPlaying) R.string.player_pip_pause else R.string.player_pip_play),
                getString(if (isPlaying) R.string.player_pip_pause else R.string.player_pip_play),
                playPauseIntent,
            ),
            RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_ff),
                getString(R.string.player_pip_forward),
                getString(R.string.player_pip_forward),
                forwardIntent,
            ),
        )
    }

    private fun updatePipParams() {
        if (!uiState.isPipSupported || !::player.isInitialized) return
        runCatching { setPictureInPictureParams(buildPipParams()) }
    }

    private fun enterPipMode() {
        if (!uiState.isPipSupported) return
        runCatching {
            enterPictureInPictureMode(buildPipParams())
        }.onFailure {
            uiState = uiState.copy(noticeMessage = "当前设备不支持画中画")
        }
    }

    private fun registerPipReceiver() {
        if (pipReceiverRegistered) return
        val filter = IntentFilter(ACTION_PIP_CONTROL)
        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        pipReceiverRegistered = true
    }

    private fun unregisterPipReceiver() {
        if (!pipReceiverRegistered) return
        runCatching { unregisterReceiver(pipActionReceiver) }
        pipReceiverRegistered = false
    }

    private fun getCurrentBrightness(): Float {
        val current = window.attributes.screenBrightness
        return if (current in 0f..1f) current else 0.5f
    }

    private fun setCurrentBrightness(value: Float) {
        val attrs = window.attributes
        attrs.screenBrightness = value.coerceIn(0.02f, 1.0f)
        window.attributes = attrs
    }

    private fun updateKeepScreenOn(playing: Boolean) {
        if (playing) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun buildFriendlyErrorMessage(error: PlaybackException): String {
        val detail = error.cause?.message?.takeIf { it.isNotBlank() } ?: error.errorCodeName
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            -> "当前视频编码暂不被系统硬解支持（$detail），可切换至外置播放器（如 VLC / mpv）。"
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            -> "边下边播缓冲超时或连接中断（$detail），请稍候重试。"
            else -> "播放出错：$detail"
        }
    }

    companion object {
        private const val ACTION_PIP_CONTROL = "dev.koft.veladl.action.PIP_CONTROL"
        private const val EXTRA_PIP_ACTION = "pip_action"
        private const val PIP_ACTION_TOGGLE_PLAY = "toggle_play"
        private const val PIP_ACTION_REWIND = "rewind"
        private const val PIP_ACTION_FORWARD = "forward"
        private const val REQ_PIP_REWIND = 101
        private const val REQ_PIP_PLAY_PAUSE = 102
        private const val REQ_PIP_FORWARD = 103
    }
}

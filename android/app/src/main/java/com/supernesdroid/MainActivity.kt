package com.supernesdroid

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.input.InputManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.supernesdroid.xmb.HttpHelper
import com.supernesdroid.xmb.PrefsHelper
import com.supernesdroid.xmb.StoreCatalog
import com.supernesdroid.xmb.TorrentStoreManager
import com.supernesdroid.xmb.Xmb
import com.supernesdroid.xmb.XmbCategoryBar
import com.supernesdroid.xmb.XmbDialog
import com.supernesdroid.xmb.XmbGamepadNavigator
import com.supernesdroid.xmb.XmbItem
import com.supernesdroid.xmb.XmbItemList
import com.supernesdroid.xmb.XmbSound
import com.supernesdroid.xmb.XmbToast
import com.supernesdroid.xmb.XmbWaveBackground
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.locks.LockSupport
import java.util.zip.ZipInputStream
import org.json.JSONArray

class MainActivity : Activity(), EmulatorView.MenuCallback {

    companion object {
        private const val SAMPLE_RATE = 32040

        private const val CAT_GAMES = 0
        private const val CAT_STORE = 1
        private const val CAT_ACHIEVEMENTS = 2
        private const val CAT_SETTINGS = 3
        private const val REQ_STORAGE_PERM = 1001
        private const val GITHUB_RELEASES_API = "https://api.github.com/repos/WINDROID-EMU/SNES-XMB/releases?per_page=5"
        private const val GITHUB_RELEASES_ATOM = "https://github.com/WINDROID-EMU/SNES-XMB/releases.atom"
        private const val GITHUB_RELEASES_WEB = "https://github.com/WINDROID-EMU/SNES-XMB/releases"
    }

    private var storagePromptShown = false
    @Volatile private var updateCheckRunning = false
    @Volatile private var availableUpdateTag: String? = null
    @Volatile private var availableUpdateName: String? = null
    @Volatile private var availableUpdateUrl: String? = null

    private val categoryLabels = listOf("Jogos", "Loja", "Conquistas", "Ajustes")
    private val categoryIcons = listOf(
        Xmb.ICON_GAMES,
        Xmb.ICON_NETWORK,
        Xmb.ICON_ACHIEVEMENTS,
        Xmb.ICON_UI
    )

    private lateinit var rootLayout: FrameLayout
    private lateinit var xmbContainer: FrameLayout
    private lateinit var emuView: EmulatorView
    private lateinit var editorToolbar: LinearLayout
    private lateinit var categoryBar: XmbCategoryBar
    private lateinit var itemList: XmbItemList
    private lateinit var gamepadNav: XmbGamepadNavigator

    private var currentCategory = CAT_GAMES
    private val categorySelection = IntArray(4)
    private val categoryItems = mutableListOf<MutableList<XmbItem>>()
    private val displayedGameFiles = mutableListOf<File?>()

    private lateinit var romDir: File
    private lateinit var saveDir: File
    private lateinit var raClient: RetroAchievementsClient
    private lateinit var cheatsManager: CheatsManager
    private val storeItems = mutableListOf<StoreCatalog.StoreItem>()
    private var storeCachedTorrentBytes: ByteArray? = null
    private var storeLoading = false
    private var storeError: String? = null
    private var storeFilterQuery = ""

    private val storeListener = object : TorrentStoreManager.Listener {
        override fun onDownloadsUpdated() {
            runOnUiThread { if (currentCategory == CAT_STORE) rebuildItems() }
        }

        override fun onDownloadCompleted(task: TorrentStoreManager.DownloadTask) {
            runOnUiThread {
                XmbToast.show(this@MainActivity, "Download concluído: ${task.title}", Xmb.ICON_GAMES, longDuration = true)
                rebuildItems()
            }
        }
    }

    private var activeRomName: String? = null
    private var activeRomBytes: ByteArray? = null
    private var gameLoaded = false

    private var audioEnabled = true
    private var aspect43 = false
    private var showFps = true
    private var virtualPad = true
    private var gamepadConnected = false
    private var inputManager: InputManager? = null
    private var xbrzFactor = 1
    private var nearestFilter = false
    private var snesCore = SnesCore.CORE_SNES9X
    private var libraryRaSyncing = false

    private val inputDeviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = refreshGamepadState(showToast = true)
        override fun onInputDeviceRemoved(deviceId: Int) = refreshGamepadState(showToast = true)
        override fun onInputDeviceChanged(deviceId: Int) = refreshGamepadState(showToast = false)
    }

    private fun hasPhysicalGamepad(): Boolean {
        for (id in InputDevice.getDeviceIds()) {
            val dev = InputDevice.getDevice(id) ?: continue
            if (dev.isVirtual) continue
            val src = dev.sources
            val isGamepad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
            val isJoystick = (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            if (isGamepad || isJoystick) return true
        }
        return false
    }

    private fun effectiveVirtualPad(): Boolean = virtualPad && !gamepadConnected

    private fun refreshGamepadState(showToast: Boolean) {
        val nowConnected = hasPhysicalGamepad()
        if (nowConnected != gamepadConnected) {
            gamepadConnected = nowConnected
            if (::emuView.isInitialized) {
                emuView.setOptions(aspect43, showFps, effectiveVirtualPad())
            }
            if (currentCategory == CAT_SETTINGS) {
                rebuildItems()
            }
            if (showToast) {
                val msg = if (nowConnected) {
                    "Controle Bluetooth/USB detectado — controles na tela ocultos"
                } else {
                    "Controle desconectado — controles na tela restaurados"
                }
                XmbToast.show(this, msg, "xmb/menu/controllers.png")
            }
        }
    }

    @Volatile
    private var emuRunning = false
    private var emuThread: Thread? = null
    private var audioTrack: AudioTrack? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemUi()

        saveDir = File(filesDir, "saves").apply { mkdirs() }
        romDir = PrefsHelper.getStoreDownloadDir(this)

        val prefs = getSharedPreferences("xmb_prefs", MODE_PRIVATE)
        audioEnabled = prefs.getBoolean("audio", true)
        aspect43 = prefs.getBoolean("aspect43", false)
        showFps = prefs.getBoolean("fps", true)
        virtualPad = prefs.getBoolean("vpad", true)
        gamepadConnected = hasPhysicalGamepad()
        inputManager = (getSystemService(Context.INPUT_SERVICE) as? InputManager)?.apply {
            registerInputDeviceListener(inputDeviceListener, Handler(Looper.getMainLooper()))
        }
        xbrzFactor = prefs.getInt("xbrz_factor", 1)
        nearestFilter = prefs.getBoolean("nearest_filter", false)
        snesCore = prefs.getInt("snes_core", SnesCore.CORE_SNES9X)

        SnesCore.nativeSetCore(snesCore)
        SnesCore.nativeInit(saveDir.absolutePath)
        SnesCore.nativeSetXbrzFilter(xbrzFactor)
        raClient = RetroAchievementsClient(this)
        cheatsManager = CheatsManager(this)
        TorrentStoreManager.init(this)
        TorrentStoreManager.addListener(storeListener)
        loadCachedOrFetchStore()

        repeat(categoryLabels.size) { categoryItems.add(mutableListOf()) }

        rootLayout = FrameLayout(this)

        emuView = EmulatorView(this, this).apply {
            visibility = View.GONE
            setOptions(aspect43, showFps, effectiveVirtualPad())
            setNearestFilter(nearestFilter)
        }

        xmbContainer = FrameLayout(this)
        xmbContainer.addView(XmbWaveBackground(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        content.addView(buildStatusBar(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.055f))

        categoryBar = XmbCategoryBar(this).apply {
            setCategories(categoryLabels, categoryIcons)
            onCategorySelected = { index ->
                XmbSound.systemBrowse(this@MainActivity)
                selectCategory(index)
            }
        }
        content.addView(categoryBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.02f))

        itemList = XmbItemList(this).apply {
            setPadding(dp(18), 0, dp(10), 0)
            onItemActivated = { index ->
                XmbSound.select(this@MainActivity)
                categoryItems.getOrNull(currentCategory)?.getOrNull(index)?.action?.invoke()
            }
            onItemLongClick = { index ->
                if (currentCategory == CAT_GAMES) {
                    displayedGameFiles.getOrNull(index)?.let { romFile ->
                        XmbSound.select(this@MainActivity)
                        confirmDeleteGame(romFile)
                    }
                }
            }
            onSelectionChanged = { index ->
                XmbSound.scroll(this@MainActivity)
                categorySelection[currentCategory] = index
            }
            var pullStartY = 0f
            var pullTriggered = false
            setOnTouchListener { _, ev ->
                if (currentCategory == CAT_STORE) {
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            pullStartY = ev.y
                            pullTriggered = false
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (!pullTriggered && scrollY == 0 && (ev.y - pullStartY) > dp(75)) {
                                pullTriggered = true
                                refreshStoreIncremental()
                            }
                        }
                    }
                }
                false
            }
        }
        content.addView(itemList, LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.78f))
        content.addView(buildLegend(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        xmbContainer.addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        gamepadNav = XmbGamepadNavigator(this, categoryBar, itemList) {
            if (currentCategory != CAT_GAMES) {
                categoryBar.select(CAT_GAMES, notify = false)
                selectCategory(CAT_GAMES)
            } else if (gameLoaded) {
                onResumeGame()
            }
        }

        rootLayout.addView(emuView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        editorToolbar = buildEditorToolbar()
        rootLayout.addView(editorToolbar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(10)
        })
        rootLayout.addView(xmbContainer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(rootLayout)

        selectCategory(CAT_GAMES)
        ensureStoragePermissionAndRomDir()
        checkGitHubUpdate(silent = true)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildStatusBar(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(16), 0)
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
        }
    }

    private fun buildLegend(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(14))
            addView(Xmb.legendItem(this@MainActivity, Xmb.BUTTON_B, null, "Confirmar"))
            addView(Xmb.legendItem(this@MainActivity, null, "◀▶", "Categoria"))
            addView(Xmb.legendItem(this@MainActivity, null, "▲▼", "Itens"))
        }
    }

    private fun selectCategory(index: Int) {
        currentCategory = index.coerceIn(0, categoryLabels.size - 1)
        rebuildItems()
        ensureStoragePermissionAndRomDir()
    }

    private fun rebuildItems() {
        categoryItems[currentCategory] = buildCategoryItems(currentCategory)
        val items = categoryItems[currentCategory]
        itemList.setItems(items, categorySelection[currentCategory])
        categorySelection[currentCategory] = itemList.selectedIndex
    }

    private fun buildCategoryItems(category: Int): MutableList<XmbItem> {
        val items = mutableListOf<XmbItem>()
        when (category) {
            CAT_GAMES -> {
                displayedGameFiles.clear()
                if (gameLoaded) {
                    displayedGameFiles.add(null)
                    items.add(XmbItem(
                        title = "Continuar Jogo",
                        subtitle = activeRomName ?: "Retomar emulação ativa",
                        badge = "PLAY",
                        badgeColor = Xmb.ACCENT,
                        iconAsset = Xmb.ICON_GAMES
                    ) { onResumeGame() })
                    displayedGameFiles.add(null)
                    items.add(XmbItem(
                        title = "Salvar Estado",
                        subtitle = "Gravar progresso atual no slot 0",
                        badge = "SAVE",
                        iconAsset = "xmb/menu/savestate_ingame.png"
                    ) { onSaveState() })
                    displayedGameFiles.add(null)
                    items.add(XmbItem(
                        title = "Carregar Estado",
                        subtitle = "Restaurar progresso do slot 0",
                        badge = "LOAD",
                        iconAsset = "xmb/menu/savestate_ingame.png"
                    ) { onLoadState() })
                    displayedGameFiles.add(null)
                    items.add(XmbItem(
                        title = "Reiniciar Console",
                        subtitle = "Soft reset no hardware SNES",
                        badge = "RESET",
                        iconAsset = "xmb/menu/reset_ingame.png"
                    ) { onResetGame() })
                }
                val validExts = setOf("sfc", "smc", "fig", "swc", "zip")
                val files = romDir.walkTopDown()
                    .filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() in validExts }
                    .sortedBy { it.name.lowercase() }
                    .toList()
                for (f in files) {
                    displayedGameFiles.add(f)
                    val fullTitle = f.nameWithoutExtension
                    val displayTitle = fullTitle.substringBefore('(').trim().ifEmpty { fullTitle }
                    items.add(XmbItem(
                        title = displayTitle,
                        subtitle = "${f.name} • ${(f.length() / 1024)} KB",
                        badge = "SNES",
                        coverPath = fullTitle,
                        iconAsset = "xmb/placeholders/game.png"
                    ) { onLaunchRom(f.name, f.absolutePath) })
                }
            }

            CAT_STORE -> {
                if (storeItems.isNotEmpty()) {
                    items.add(XmbItem(
                        title = if (storeFilterQuery.isEmpty()) "Filtrar Jogos" else "Filtro: \"$storeFilterQuery\"",
                        subtitle = if (storeLoading) "Verificando novidades no servidor..." else "${storeItems.size} jogos • Deslize para baixo no topo para atualizar",
                        badge = if (storeLoading) "..." else "BUSCA",
                        iconAsset = Xmb.ICON_SCRAPER
                    ) { showStoreFilterDialog() })

                    val filtered = if (storeFilterQuery.isEmpty()) storeItems
                    else storeItems.filter { it.title.contains(storeFilterQuery, ignoreCase = true) }

                    val activeTasks = TorrentStoreManager.getAllTasks().associateBy { it.fileName }
                    for (entry in filtered.take(150)) {
                        val task = activeTasks[entry.fileName]
                        val prog = when (task?.state) {
                            TorrentStoreManager.DownloadState.QUEUED,
                            TorrentStoreManager.DownloadState.FETCHING_METADATA,
                            TorrentStoreManager.DownloadState.DOWNLOADING -> task.progress
                            else -> null
                        }
                        val sub = when {
                            task?.isExtracting == true -> "Extraindo ZIP e removendo arquivo compactado..."
                            task?.state == TorrentStoreManager.DownloadState.FETCHING_METADATA -> "Obtendo metadados torrent..."
                            task?.state == TorrentStoreManager.DownloadState.DOWNLOADING -> {
                                val kb = task.downloadRateBytesPerSec / 1024
                                "Baixando ${(task.progress * 100).toInt()}% • ${kb} KB/s • ${task.numSeeds} seeds"
                            }
                            task?.state == TorrentStoreManager.DownloadState.COMPLETED -> "Baixado e extraído • Disponível em Jogos"
                            task?.state == TorrentStoreManager.DownloadState.ERROR -> "Erro: ${task.errorMessage ?: "falha"}"
                            else -> {
                                val mb = if (entry.sizeBytes > 0) "${(entry.sizeBytes / 1024).coerceAtLeast(1)} KB" else "ZIP"
                                "${entry.region} • $mb • Torrent"
                            }
                        }
                        val displayTitle = entry.title.substringBefore('(').trim().ifEmpty { entry.title }
                        items.add(XmbItem(
                            title = displayTitle,
                            subtitle = sub,
                            badge = if (prog != null) "${(prog * 100).toInt()}%" else entry.region,
                            badgeColor = if (task?.state == TorrentStoreManager.DownloadState.COMPLETED) 0xFF6EE7B7.toInt() else Xmb.TEXT_CC,
                            coverPath = entry.title,
                            iconAsset = "xmb/placeholders/game.png",
                            progress = prog
                        ) {
                            TorrentStoreManager.startDownload(
                                context = this,
                                title = entry.title,
                                fileName = entry.fileName,
                                filePathInTorrent = entry.filePathInTorrent,
                                fileIndex = entry.fileIndex,
                                totalBytes = entry.sizeBytes,
                                sourceUrl = entry.sourceUrl,
                                isHttpDirect = entry.isHttpDirect,
                                romDetailUrl = entry.romDetailUrl,
                                cachedTorrentBytes = storeCachedTorrentBytes
                            )
                            rebuildItems()
                        })
                    }
                }
            }

            CAT_ACHIEVEMENTS -> {
                if (raClient.isLoggedIn) {
                    items.add(XmbItem(
                        title = "Conta: ${raClient.username}",
                        subtitle = "${raClient.score} pts • Toque para desconectar (Logout)",
                        badge = "ONLINE",
                        badgeColor = 0xFF6EE7B7.toInt(),
                        iconAsset = Xmb.ICON_ACHIEVEMENTS
                    ) { onRaLogout() })

                    val achs = raClient.achievements
                    if (gameLoaded && raClient.activeGameId > 0 && achs.isNotEmpty()) {
                        val unlocked = achs.count { it.unlocked }
                        items.add(XmbItem(
                            title = raClient.activeGameTitle,
                            subtitle = "Em execução • $unlocked / ${achs.size} conquistas (Toque para abrir)",
                            badge = "${(unlocked * 100 / achs.size)}%",
                            badgeColor = Xmb.ACCENT,
                            coverPath = activeRomName?.substringBeforeLast('.'),
                            iconAsset = "xmb/menu/achievements_ingame.png",
                            progress = unlocked.toFloat() / achs.size.toFloat()
                        ) {
                            showAchievementsModal(raClient.activeGameTitle, unlocked, achs, resumeOnClose = false)
                        })
                    }

                    val validExts = setOf("sfc", "smc", "fig", "swc", "zip")
                    val libFiles = romDir.walkTopDown()
                        .filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() in validExts }
                        .sortedBy { it.name.lowercase() }
                        .toList()
                    if (libFiles.isEmpty()) {
                        items.add(XmbItem(
                            title = "Nenhum jogo na biblioteca",
                            subtitle = "Baixe jogos na aba Loja para ver suas conquistas",
                            badge = "VAZIO",
                            iconAsset = Xmb.ICON_ACHIEVEMENTS
                        ) {})
                    } else {
                        triggerLibraryRaSync(libFiles)
                        for (f in libFiles) {
                            val fullTitle = f.nameWithoutExtension
                            val displayTitle = fullTitle.substringBefore('(').trim().ifEmpty { fullTitle }
                            val prog = raClient.getLibraryProgress(f.name)
                            when {
                                prog == null -> {
                                    items.add(XmbItem(
                                        title = displayTitle,
                                        subtitle = "Verificando conquistas no RetroAchievements...",
                                        badge = "...",
                                        coverPath = fullTitle,
                                        iconAsset = Xmb.ICON_ACHIEVEMENTS
                                    ) {})
                                }
                                prog.gameId <= 0 || prog.achievements.isEmpty() -> {
                                    items.add(XmbItem(
                                        title = displayTitle,
                                        subtitle = "Sem conquistas registradas no RetroAchievements",
                                        badge = "—",
                                        coverPath = fullTitle,
                                        iconAsset = Xmb.ICON_ACHIEVEMENTS
                                    ) {})
                                }
                                else -> {
                                    val total = prog.achievements.size
                                    val pct = (prog.unlockedCount * 100) / total
                                    items.add(XmbItem(
                                        title = displayTitle,
                                        subtitle = "${prog.unlockedCount} / $total conquistas • Toque para abrir",
                                        badge = "$pct%",
                                        badgeColor = if (prog.unlockedCount > 0) 0xFF6EE7B7.toInt() else Xmb.ACCENT,
                                        coverPath = fullTitle,
                                        iconAsset = Xmb.ICON_ACHIEVEMENTS,
                                        progress = prog.unlockedCount.toFloat() / total.toFloat()
                                    ) {
                                        showAchievementsModal(displayTitle, prog.unlockedCount, prog.achievements, resumeOnClose = false)
                                    })
                                }
                            }
                        }
                    }
                } else {
                    items.add(XmbItem(
                        title = "Fazer Login RetroAchievements",
                        subtitle = "Conecte sua conta para sincronizar conquistas com o núcleo",
                        badge = "LOGIN",
                        badgeColor = Xmb.ACCENT,
                        iconAsset = Xmb.ICON_ACHIEVEMENTS
                    ) { onRaLogin() })

                    val err = raClient.lastError
                    items.add(XmbItem(
                        title = if (err.isEmpty()) "Status: Desconectado" else "Erro: $err",
                        subtitle = "Use seu nome de usuário (não e-mail) do retroachievements.org",
                        badge = "OFFLINE",
                        iconAsset = Xmb.ICON_NETWORK
                    ) {})
                }
            }

            CAT_SETTINGS -> {
                items.add(XmbItem(
                    title = "Núcleo SNES (Core)",
                    subtitle = if (snesCore == SnesCore.CORE_MESEN2) "Mesen2 (Alta Precisão)" else "Snes9x (Rápido / Padrão)",
                    badge = if (snesCore == SnesCore.CORE_MESEN2) "MESEN2" else "SNES9X",
                    badgeColor = if (snesCore == SnesCore.CORE_MESEN2) Xmb.ACCENT else Xmb.TEXT_CC,
                    iconAsset = "xmb/menu/advanced.png"
                ) { toggleSetting("core") })
                val filterSubtitle = when {
                    xbrzFactor >= 2 -> "${xbrzFactor}xBRZ Suavização HD"
                    nearestFilter -> "Nearest (Pixels nítidos sem borrão)"
                    else -> "Bilinear (Nativo suave)"
                }
                val filterBadge = when {
                    xbrzFactor >= 2 -> "${xbrzFactor}xBRZ"
                    nearestFilter -> "NEAREST"
                    else -> "BILINEAR"
                }
                val filterActive = xbrzFactor >= 2 || nearestFilter
                items.add(XmbItem(
                    title = "Filtro de Vídeo",
                    subtitle = filterSubtitle,
                    badge = filterBadge,
                    badgeColor = if (filterActive) Xmb.ACCENT else Xmb.TEXT_CC,
                    iconAsset = "xmb/menu/graphics_ingame.png"
                ) { toggleSetting("filter") })
                items.add(XmbItem(
                    title = "Saída de Áudio",
                    subtitle = if (audioEnabled) "Ativado (32 kHz Estéreo)" else "Silenciado",
                    badge = if (audioEnabled) "ON" else "OFF",
                    iconAsset = "xmb/menu/sound.png"
                ) { toggleSetting("audio") })
                items.add(XmbItem(
                    title = "Proporção da Tela",
                    subtitle = if (aspect43) "4:3 Clássico" else "Tela Cheia (Stretch)",
                    badge = if (aspect43) "4:3" else "FULL",
                    iconAsset = Xmb.ICON_UI
                ) { toggleSetting("aspect43") })
                items.add(XmbItem(
                    title = "Contador de FPS",
                    subtitle = if (showFps) "Visível na tela" else "Oculto",
                    badge = if (showFps) "ON" else "OFF",
                    iconAsset = "xmb/menu/advanced.png"
                ) { toggleSetting("fps") })
                items.add(XmbItem(
                    title = "Controle Virtual na Tela",
                    subtitle = when {
                        !virtualPad -> "Oculto (apenas gamepad físico)"
                        gamepadConnected -> "Oculto automaticamente (controle conectado)"
                        else -> "Ativado (oculta ao conectar controle)"
                    },
                    badge = when {
                        !virtualPad -> "OFF"
                        gamepadConnected -> "AUTO"
                        else -> "ON"
                    },
                    iconAsset = "xmb/menu/controllers.png"
                ) { toggleSetting("vpad") })
                val updTag = availableUpdateTag
                items.add(XmbItem(
                    title = "Verificar Atualizações",
                    subtitle = if (updTag != null) "Nova build disponível: $updTag" else "Checar nova build no GitHub",
                    badge = if (updTag != null) "NOVA!" else "GITHUB",
                    badgeColor = if (updTag != null) Xmb.ACCENT else Xmb.TEXT_CC,
                    iconAsset = Xmb.ICON_UPDATE_CHECK
                ) { checkGitHubUpdate(silent = false) })
            }
        }
        return items
    }

    private fun toggleSetting(key: String) {
        val ed = getSharedPreferences("xmb_prefs", MODE_PRIVATE).edit()
        when (key) {
            "audio" -> {
                audioEnabled = !audioEnabled
                ed.putBoolean("audio", audioEnabled)
            }
            "aspect43" -> {
                aspect43 = !aspect43
                ed.putBoolean("aspect43", aspect43)
            }
            "fps" -> {
                showFps = !showFps
                ed.putBoolean("fps", showFps)
            }
            "vpad" -> {
                virtualPad = !virtualPad
                ed.putBoolean("vpad", virtualPad)
            }
            "filter" -> {
                when {
                    xbrzFactor <= 1 && !nearestFilter -> {
                        xbrzFactor = 1
                        nearestFilter = true
                    }
                    xbrzFactor <= 1 && nearestFilter -> {
                        xbrzFactor = 2
                        nearestFilter = false
                    }
                    xbrzFactor == 2 -> {
                        xbrzFactor = 3
                        nearestFilter = false
                    }
                    xbrzFactor == 3 -> {
                        xbrzFactor = 4
                        nearestFilter = false
                    }
                    else -> {
                        xbrzFactor = 1
                        nearestFilter = false
                    }
                }
                ed.putInt("xbrz_factor", xbrzFactor)
                ed.putBoolean("nearest_filter", nearestFilter)
                SnesCore.nativeSetXbrzFilter(xbrzFactor)
                emuView.setNearestFilter(nearestFilter)
            }
            "core" -> {
                snesCore = if (snesCore == SnesCore.CORE_SNES9X) SnesCore.CORE_MESEN2 else SnesCore.CORE_SNES9X
                ed.putInt("snes_core", snesCore)
                SnesCore.nativeSetCore(snesCore)
                if (gameLoaded) {
                    gameLoaded = false
                    activeRomName = null
                    activeRomBytes = null
                }
            }
        }
        ed.apply()
        emuView.setOptions(aspect43, showFps, effectiveVirtualPad())
        rebuildItems()
    }

    private fun readAllBytes(isStream: InputStream): ByteArray {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        var n: Int
        while (isStream.read(buf).also { n = it } > 0) bos.write(buf, 0, n)
        isStream.close()
        return bos.toByteArray()
    }

    private fun extractSnesFromZip(zipBytes: ByteArray): ByteArray? {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val n = entry.name.lowercase()
                if (n.endsWith(".sfc") || n.endsWith(".smc") || n.endsWith(".fig") || n.endsWith(".swc")) {
                    val bos = ByteArrayOutputStream()
                    val buf = ByteArray(16384)
                    var r: Int
                    while (zis.read(buf).also { r = it } > 0) bos.write(buf, 0, r)
                    return bos.toByteArray()
                }
                entry = zis.nextEntry
            }
        }
        return null
    }

    private fun confirmDeleteGame(romFile: File) {
        val displayTitle = romFile.nameWithoutExtension.substringBefore('(').trim()
            .ifEmpty { romFile.nameWithoutExtension }
        XmbDialog.show(
            activity = this,
            title = "Apagar Jogo",
            iconAsset = Xmb.ICON_GAMES,
            message = "Deseja apagar \"$displayTitle\" da lista e dos arquivos do aparelho?\n\nArquivo: ${romFile.name}",
            primaryLabel = "Apagar",
            onPrimary = {
                if (gameLoaded && activeRomName == romFile.name) {
                    stopEmulationLoop()
                    SnesCore.nativeCheatReset()
                    SnesCore.nativeUnload()
                    gameLoaded = false
                    activeRomName = null
                    activeRomBytes = null
                }
                val deleted = romFile.delete()
                if (deleted) {
                    XmbToast.show(this, "Jogo apagado: $displayTitle", Xmb.ICON_GAMES)
                } else {
                    XmbToast.show(this, "Não foi possível apagar o arquivo", Xmb.ICON_GAMES)
                }
                rebuildItems()
            },
            secondaryLabel = "Cancelar"
        )
    }

    private fun onLaunchRom(name: String, path: String) {
        try {
            var romName = name
            var raw = readAllBytes(FileInputStream(path))
            if (romName.lowercase().endsWith(".zip")) {
                val extracted = extractSnesFromZip(raw)
                if (extracted == null) {
                    XmbToast.show(this, "Nenhuma ROM SNES válida dentro do ZIP", Xmb.ICON_GAMES)
                    return
                }
                raw = extracted
                romName = romName.dropLast(4) + ".sfc"
                FileOutputStream(File(romDir, romName)).use { it.write(raw) }
                File(path).delete()
            }
            launchRomBytes(romName, raw)
        } catch (_: Exception) {
            XmbToast.show(this, "Falha ao carregar ROM", Xmb.ICON_GAMES)
        }
    }

    private fun launchRomBytes(name: String, raw: ByteArray) {
        stopEmulationLoop()
        if (!SnesCore.nativeLoadRom(raw, name)) {
            XmbToast.show(this, "Snes9x falhou ao carregar $name", Xmb.ICON_GAMES, longDuration = true)
            return
        }
        activeRomName = name
        activeRomBytes = raw
        gameLoaded = true
        rebuildItems()
        showEmulator()

        Thread({
            cheatsManager.loadForRom(name, raw)
            raClient.identifyAndSyncGame(raw)
            runOnUiThread {
                if (currentCategory == CAT_ACHIEVEMENTS) rebuildItems()
                if (raClient.activeGameId > 0) {
                    XmbToast.show(
                        this,
                        "${raClient.activeGameTitle} (${raClient.achievements.size} conquistas)",
                        Xmb.ICON_ACHIEVEMENTS
                    )
                }
            }
        }, "RASyncThread").start()
    }

    private fun showEmulator() {
        xmbContainer.visibility = View.GONE
        emuView.visibility = View.VISIBLE
        emuView.requestFocus()
        startEmulationLoop()
    }

    private var pauseMenuOpen = false

    override fun onOpenXmbMenu() {
        if (pauseMenuOpen) return
        pauseMenuOpen = true
        stopEmulationLoop()
        showInGamePauseMenu()
    }

    private fun returnToXmb() {
        pauseMenuOpen = false
        stopEmulationLoop()
        SnesCore.nativeCheatReset()
        SnesCore.nativeUnload()
        gameLoaded = false
        activeRomName = null
        activeRomBytes = null
        emuView.setEditMode(false)
        editorToolbar.visibility = View.GONE
        emuView.visibility = View.GONE
        xmbContainer.visibility = View.VISIBLE
        rebuildItems()
        xmbContainer.requestFocus()
    }

    private fun showInGamePauseMenu() {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        var dialogRef: android.app.Dialog? = null

        fun addMenuBtn(label: String, iconAsset: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(0x18FFFFFF)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    XmbSound.select(this@MainActivity)
                    dialogRef?.dismiss()
                    pauseMenuOpen = false
                    onClick()
                }
            }
            val icon = com.supernesdroid.xmb.XmbIconView(this, iconAsset)
            row.addView(icon, LinearLayout.LayoutParams(dp(26), dp(26)).apply { rightMargin = dp(12) })
            val tv = TextView(this).apply {
                text = label
                typeface = Xmb.regular(this@MainActivity)
                textSize = 15f
                setTextColor(Color.WHITE)
            }
            row.addView(tv)
            list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }

        addMenuBtn("Continuar Jogo", Xmb.ICON_GAMES) { showEmulator() }
        addMenuBtn("Cheats", "xmb/menu/cheats_ingame.png") {
            showInGameCheatsDialog()
        }
        addMenuBtn("Ver Conquistas", "xmb/menu/achievements_ingame.png") {
            showInGameAchievementsDialog()
        }
        addMenuBtn("Editar Controles (Grid & Opacidade)", "xmb/menu/controller_ingame.png") {
            enterControlsEditor()
        }
        addMenuBtn("Salvar / Carregar Estado", "xmb/menu/savestate_ingame.png") {
            showSaveStateMenuDialog()
        }
        addMenuBtn("Reiniciar Console", "xmb/menu/reset_ingame.png") {
            onResetGame()
        }
        addMenuBtn("Voltar para XMB", "xmb/menu/exit_ingame.png") {
            returnToXmb()
        }

        dialogRef = XmbDialog.show(
            activity = this,
            title = activeRomName?.substringBefore('(')?.trim() ?: "Menu do Jogo",
            iconAsset = Xmb.ICON_GAMES,
            customContent = list,
            secondaryLabel = "Continuar",
            onSecondary = {
                pauseMenuOpen = false
                showEmulator()
            },
            onCancel = {
                pauseMenuOpen = false
                showEmulator()
            }
        )
    }

    private fun onResumeGame() {
        if (gameLoaded) showEmulator()
    }

    private fun onSaveState() {
        val name = activeRomName ?: return
        val ok = SnesCore.nativeSaveState(File(saveDir, "$name.state0").absolutePath)
        XmbToast.show(this, if (ok) "Estado salvo" else "Falha ao salvar", Xmb.ICON_GAMES)
    }

    private fun onLoadState() {
        val name = activeRomName ?: return
        val ok = SnesCore.nativeLoadState(File(saveDir, "$name.state0").absolutePath)
        XmbToast.show(this, if (ok) "Estado carregado" else "Nenhum estado encontrado", Xmb.ICON_GAMES)
        if (ok) showEmulator()
    }

    private fun onResetGame() {
        if (!gameLoaded) return
        SnesCore.nativeReset()
        showEmulator()
    }

    private fun loadCachedOrFetchStore() {
        val cached = StoreCatalog.loadCached(this)
        if (cached != null && cached.items.isNotEmpty()) {
            storeItems.clear()
            storeItems.addAll(cached.items)
            storeCachedTorrentBytes = cached.cachedTorrentBytes
            if (currentCategory == CAT_STORE) rebuildItems()
        } else {
            refreshStoreIncremental()
        }
    }

    private fun refreshStoreIncremental() {
        if (storeLoading) return
        storeLoading = true
        storeError = null
        if (currentCategory == CAT_STORE) {
            XmbToast.show(this, "Verificando novidades na Loja...", Xmb.ICON_UPDATES)
            rebuildItems()
        }
        val url = PrefsHelper.getStoreSourceUrl(this)
        Thread({
            val res = StoreCatalog.fetchAndCache(this, url)
            runOnUiThread {
                storeLoading = false
                if (res.items.isNotEmpty()) {
                    val existing = storeItems.map { it.fileName }.toHashSet()
                    val added = res.items.filter { it.fileName !in existing }
                    if (added.isNotEmpty()) {
                        storeItems.addAll(0, added)
                        StoreCatalog.saveItemsCache(this, storeItems)
                        XmbToast.show(this, "${added.size} novos jogos adicionados!", Xmb.ICON_GAMES, longDuration = true)
                    } else {
                        StoreCatalog.saveItemsCache(this, storeItems)
                        XmbToast.show(this, "Catálogo já está atualizado", Xmb.ICON_UPDATES)
                    }
                    storeCachedTorrentBytes = res.cachedTorrentBytes
                } else if (res.errorMessage != null) {
                    XmbToast.show(this, res.errorMessage, Xmb.ICON_NETWORK)
                }
                if (currentCategory == CAT_STORE) rebuildItems()
            }
        }, "StoreIncrementalThread").start()
    }

    private fun showStoreFilterDialog() {
        val qInput = XmbDialog.styleInput(this, EditText(this).apply {
            hint = "Nome do jogo..."
            setText(storeFilterQuery)
            isSingleLine = true
        })
        XmbDialog.show(
            activity = this,
            title = "Filtrar Jogos na Loja",
            iconAsset = Xmb.ICON_SCRAPER,
            customContent = qInput,
            primaryLabel = "Filtrar",
            onPrimary = {
                storeFilterQuery = qInput.text.toString().trim()
                rebuildItems()
            },
            neutralLabel = "Limpar",
            onNeutral = {
                storeFilterQuery = ""
                rebuildItems()
            },
            secondaryLabel = "Cancelar"
        )
    }

    private fun onRaLogin() {
        val userInput = XmbDialog.styleInput(this, EditText(this).apply {
            hint = "Usuário RetroAchievements"
            isSingleLine = true
        })
        val passInput = XmbDialog.styleInput(this, EditText(this).apply {
            hint = "Senha"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        })
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(userInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) })
            addView(passInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        XmbDialog.show(
            activity = this,
            title = "Login RetroAchievements",
            iconAsset = Xmb.ICON_ACHIEVEMENTS,
            customContent = form,
            primaryLabel = "Entrar",
            onPrimary = {
                val u = userInput.text.toString()
                val p = passInput.text.toString()
                XmbToast.show(this, "Conectando...", Xmb.ICON_NETWORK)
                Thread({
                    val res = raClient.login(u, p)
                    if (res.success && activeRomBytes != null) {
                        raClient.identifyAndSyncGame(activeRomBytes!!)
                    }
                    runOnUiThread {
                        XmbToast.show(this, res.message, Xmb.ICON_ACHIEVEMENTS, longDuration = true)
                        rebuildItems()
                    }
                }, "RALoginThread").start()
            },
            secondaryLabel = "Cancelar"
        )
    }

    private fun onRaLogout() {
        raClient.logout()
        XmbToast.show(this, "Desconectado do RetroAchievements", Xmb.ICON_ACHIEVEMENTS)
        rebuildItems()
        ensureStoragePermissionAndRomDir()
    }

    private fun startEmulationLoop() {
        if (emuRunning) return
        emuRunning = true

        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf * 3, 24576))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        audioTrack?.play()

        emuThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
            val dims = IntArray(2)
            val audio = ShortArray(8192)
            var fpsTimer = System.nanoTime()
            var pingTimer = System.nanoTime()
            var nextFrameNs = System.nanoTime()
            var frames = 0
            val targetFps = SnesCore.nativeGetTargetFps().coerceIn(30.0, 120.0)
            var fps = kotlin.math.round(targetFps).toInt()
            val frameNs = (1_000_000_000.0 / targetFps).toLong()
            val pingIntervalNs = 120_000_000_000L

            while (emuRunning) {
                val samples = SnesCore.nativeRunFrameStep(dims)
                if (dims[0] > 0 && dims[1] > 0) {
                    val bmp = emuView.acquireBackBitmap(dims[0], dims[1], SnesCore.nativeIsRgb565())
                    if (SnesCore.nativeCopyFrameToBitmap(bmp)) {
                        emuView.commitFrame(dims[0], dims[1], fps)
                    }
                }

                if (audioEnabled && samples > 0) {
                    val got = SnesCore.nativeGetAudioSamples(audio)
                    if (got > 0) {
                        audioTrack?.write(audio, 0, got, AudioTrack.WRITE_BLOCKING)
                    }
                }

                frames++
                val now = System.nanoTime()
                if (now - fpsTimer >= 1_000_000_000L) {
                    fps = frames
                    frames = 0
                    fpsTimer = now
                }
                if (now - pingTimer >= pingIntervalNs) {
                    pingTimer = now
                    Thread({ raClient.sendPing() }, "RAPingThread").start()
                }

                nextFrameNs += frameNs
                val nowAfter = System.nanoTime()
                val remainingNs = nextFrameNs - nowAfter
                if (remainingNs > 1_500_000L) {
                    LockSupport.parkNanos(remainingNs - 1_000_000L)
                    while (emuRunning && System.nanoTime() < nextFrameNs) {
                        Thread.yield()
                    }
                } else if (remainingNs > 0L) {
                    while (emuRunning && System.nanoTime() < nextFrameNs) {
                        Thread.yield()
                    }
                } else if (remainingNs < -frameNs * 3L) {
                    nextFrameNs = nowAfter
                }
            }
        }, "SnesEmuThread").apply { start() }
    }

    private fun stopEmulationLoop() {
        emuRunning = false
        try {
            emuThread?.join(500)
        } catch (_: InterruptedException) {}
        emuThread = null
        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (xmbContainer.visibility == View.VISIBLE && ::gamepadNav.isInitialized) {
            if (event.action == KeyEvent.ACTION_DOWN && gamepadNav.onKeyDown(event.keyCode, event)) return true
            if (event.action == KeyEvent.ACTION_UP && gamepadNav.isNavKey(event.keyCode)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (xmbContainer.visibility == View.VISIBLE && ::gamepadNav.isInitialized && gamepadNav.onGenericMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun hideSystemUi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            if (lp.layoutInDisplayCutoutMode != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                window.attributes = lp
            }
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    private fun showSaveStateMenuDialog() {
        val romName = activeRomName ?: return
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val dateFormat = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
        var dialogRef: android.app.Dialog? = null

        fun pillBg(fill: Int, stroke: Int): android.graphics.drawable.GradientDrawable {
            return android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(fill)
                setStroke(dp(1), stroke)
            }
        }

        for (slot in 1..5) {
            val stateFile = File(saveDir, "$romName.state$slot")
            val hasSave = stateFile.isFile && stateFile.length() > 0L

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }

            val label = TextView(this).apply {
                text = "Slot $slot"
                textSize = 15f
                typeface = Xmb.bold(this@MainActivity)
                setTextColor(Color.WHITE)
            }
            row.addView(label, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

            val infoLabel = TextView(this).apply {
                text = if (hasSave) dateFormat.format(java.util.Date(stateFile.lastModified())) else "Vazio"
                textSize = 12f
                typeface = Xmb.regular(this@MainActivity)
                setTextColor(if (hasSave) 0xFF8AC4FF.toInt() else 0xFF7A8699.toInt())
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            row.addView(infoLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
                rightMargin = dp(8)
            })

            val saveBtn = TextView(this).apply {
                text = "Salvar"
                textSize = 13f
                typeface = Xmb.bold(this@MainActivity)
                setTextColor(Color.WHITE)
                background = pillBg(0xFF2A4D8F.toInt(), 0xFF58A6FF.toInt())
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener {
                    val ok = SnesCore.nativeSaveState(stateFile.absolutePath)
                    XmbToast.show(this@MainActivity, if (ok) "Salvo no Slot $slot" else "Falha ao salvar", "xmb/menu/savestate_ingame.png")
                    dialogRef?.dismiss()
                    showEmulator()
                }
            }
            row.addView(saveBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                rightMargin = dp(8)
            })

            val loadBtn = TextView(this).apply {
                text = "Carregar"
                textSize = 13f
                typeface = Xmb.bold(this@MainActivity)
                setTextColor(Color.WHITE)
                alpha = if (hasSave) 1f else 0.45f
                background = pillBg(0xFF243040.toInt(), 0xFF8FA0B8.toInt())
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener {
                    if (!hasSave) {
                        XmbToast.show(this@MainActivity, "Slot $slot vazio", "xmb/menu/savestate_ingame.png")
                        return@setOnClickListener
                    }
                    val ok = SnesCore.nativeLoadState(stateFile.absolutePath)
                    XmbToast.show(this@MainActivity, if (ok) "Carregado Slot $slot" else "Falha ao carregar", "xmb/menu/savestate_ingame.png")
                    dialogRef?.dismiss()
                    showEmulator()
                }
            }
            row.addView(loadBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            layout.addView(row)
        }

        dialogRef = XmbDialog.show(
            activity = this,
            title = "Salvar / Carregar Estado",
            iconAsset = "xmb/menu/savestate_ingame.png",
            customContent = layout,
            secondaryLabel = "Voltar",
            onSecondary = { showEmulator() },
            onCancel = { showEmulator() },
            widthFraction = 0.74f
        )
    }

    private fun showInGameCheatsDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        if (cheatsManager.cheats.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "Nenhum cheat encontrado na base para este jogo.\nVocê pode adicionar um código manualmente abaixo (Game Genie / PAR)."
                typeface = Xmb.regular(this@MainActivity)
                textSize = 13f
                setTextColor(Xmb.TEXT_CC)
            })
        } else {
            val activeCount = cheatsManager.cheats.count { it.enabled }
            container.addView(TextView(this).apply {
                text = "${cheatsManager.cheats.size} cheats disponíveis • $activeCount ativos"
                typeface = Xmb.bold(this@MainActivity)
                textSize = 12.5f
                setTextColor(Xmb.ACCENT)
                setPadding(0, 0, 0, dp(8))
            })

            for (i in cheatsManager.cheats.indices) {
                val c = cheatsManager.cheats[i]
                val cb = XmbDialog.styleCheckBox(this, android.widget.CheckBox(this).apply {
                    text = "${c.name}\n${c.code}"
                    isChecked = c.enabled
                    setOnCheckedChangeListener { _, checked ->
                        cheatsManager.setCheatEnabled(i, checked)
                    }
                })
                container.addView(cb, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(4)
                })
            }
        }

        val scroll = android.widget.ScrollView(this).apply {
            addView(container)
        }

        XmbDialog.show(
            activity = this,
            title = "Cheats",
            iconAsset = "xmb/menu/cheats_ingame.png",
            customContent = scroll,
            primaryLabel = "Continuar Jogo",
            onPrimary = { showEmulator() },
            neutralLabel = "Adicionar",
            onNeutral = { showAddCheatDialog() },
            onCancel = { showEmulator() },
            widthFraction = 0.72f
        )
    }

    private fun showAddCheatDialog() {
        val nameInput = XmbDialog.styleInput(this, EditText(this).apply {
            hint = "Nome (ex: Vidas Infinitas)"
            isSingleLine = true
        })
        val codeInput = XmbDialog.styleInput(this, EditText(this).apply {
            hint = "Código (Game Genie, PAR ou addr/val)"
            isSingleLine = true
        })
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(nameInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
            addView(codeInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        XmbDialog.show(
            activity = this,
            title = "Adicionar Cheat",
            iconAsset = "xmb/menu/cheats_ingame.png",
            customContent = form,
            primaryLabel = "Salvar",
            onPrimary = {
                cheatsManager.addCustomCheat(nameInput.text.toString(), codeInput.text.toString())
                showInGameCheatsDialog()
            },
            secondaryLabel = "Voltar",
            onSecondary = { showInGameCheatsDialog() },
            onCancel = { showInGameCheatsDialog() }
        )
    }

    private fun triggerLibraryRaSync(files: List<File>) {
        if (libraryRaSyncing || !raClient.isLoggedIn) return
        val missing = files.filter { raClient.getLibraryProgress(it.name) == null }
        if (missing.isEmpty()) return
        libraryRaSyncing = true
        Thread({
            try {
                for (f in missing) {
                    var raw = readAllBytes(FileInputStream(f))
                    if (f.name.lowercase().endsWith(".zip")) {
                        raw = extractSnesFromZip(raw) ?: continue
                    }
                    raClient.syncLibraryRom(f.name, raw)
                    runOnUiThread {
                        if (currentCategory == CAT_ACHIEVEMENTS && !gameLoaded) {
                            rebuildItems()
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                libraryRaSyncing = false
            }
        }, "RALibrarySyncThread").start()
    }

    private fun showInGameAchievementsDialog() {
        val title = if (raClient.activeGameId > 0) raClient.activeGameTitle else "Conquistas RetroAchievements"
        val achs = raClient.achievements
        val unlocked = achs.count { it.unlocked }
        showAchievementsModal(title, unlocked, achs, resumeOnClose = true)
    }

    private fun showAchievementsModal(
        titleText: String,
        unlockedCount: Int,
        achs: List<RetroAchievementsClient.Achievement>,
        resumeOnClose: Boolean
    ) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        if (!raClient.isLoggedIn) {
            container.addView(TextView(this).apply {
                text = "Você não está conectado ao RetroAchievements.\nFaça login na aba Conquistas da XMB."
                typeface = Xmb.regular(this@MainActivity)
                textSize = 14f
                setTextColor(Xmb.TEXT_CC)
            })
        } else {
            val header = TextView(this).apply {
                text = if (achs.isNotEmpty()) {
                    "$titleText\n$unlockedCount / ${achs.size} conquistas desbloqueadas • ${raClient.username}"
                } else {
                    "Conta: ${raClient.username} (${raClient.score} pts)\nJogo sem conquistas identificadas."
                }
                typeface = Xmb.bold(this@MainActivity)
                textSize = 13f
                setTextColor(Xmb.ACCENT)
                setPadding(0, 0, 0, dp(10))
            }
            container.addView(header)

            for (a in achs) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        setColor(if (a.unlocked) 0x266EE7B7 else 0x14FFFFFF)
                    }
                }
                val badgeView = android.widget.ImageView(this).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        setColor(0x22FFFFFF)
                    }
                }
                com.supernesdroid.xmb.AchievementBadges.load(a.badgeUrl, badgeView)
                row.addView(badgeView, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                    rightMargin = dp(10)
                })

                val textCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }
                textCol.addView(TextView(this).apply {
                    text = "${if (a.unlocked) "[✓]" else "[ ]"} ${a.title} (${a.points} pts)"
                    typeface = Xmb.bold(this@MainActivity)
                    textSize = 13f
                    setTextColor(if (a.unlocked) 0xFF6EE7B7.toInt() else Color.WHITE)
                })
                if (a.description.isNotEmpty()) {
                    textCol.addView(TextView(this).apply {
                        text = a.description
                        typeface = Xmb.regular(this@MainActivity)
                        textSize = 11.5f
                        setTextColor(Xmb.TEXT_CC)
                    })
                }
                row.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                container.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                })
            }
        }

        val scroll = android.widget.ScrollView(this).apply {
            addView(container)
        }

        XmbDialog.show(
            activity = this,
            title = titleText,
            iconAsset = Xmb.ICON_ACHIEVEMENTS,
            customContent = scroll,
            primaryLabel = if (resumeOnClose) "Continuar Jogo" else "Fechar",
            onPrimary = { if (resumeOnClose) showEmulator() },
            onCancel = { if (resumeOnClose) showEmulator() },
            widthFraction = 0.72f
        )
    }

    private fun enterControlsEditor() {
        stopEmulationLoop()
        xmbContainer.visibility = View.GONE
        emuView.visibility = View.VISIBLE
        emuView.setEditMode(true)
        editorToolbar.visibility = View.VISIBLE
    }

    private fun exitControlsEditor(save: Boolean) {
        if (save) {
            emuView.saveLayout()
            XmbToast.show(this, "Layout dos controles salvo!", "xmb/menu/controller_ingame.png")
        } else {
            emuView.loadLayout()
        }
        emuView.setEditMode(false)
        editorToolbar.visibility = View.GONE
        showEmulator()
    }

    private fun buildEditorToolbar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            visibility = View.GONE
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xDD0B1220.toInt())
                setStroke(dp(1), 0x6638BDF8)
            }
        }

        val sizeLabel = TextView(this).apply {
            text = "${emuView.selectedGroupName} ${(emuView.selectedGroupScale * 100).toInt()}%"
            typeface = Xmb.regular(this@MainActivity)
            textSize = 11.5f
            setTextColor(0xFF38BDF8.toInt())
        }
        bar.addView(sizeLabel, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(6) })

        val sizeSeek = android.widget.SeekBar(this).apply {
            max = 110 // 50% to 160%
            progress = ((emuView.selectedGroupScale - 0.50f) * 100f).toInt().coerceIn(0, 110)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val sc = (p + 50) / 100f
                        emuView.selectedGroupScale = sc
                    }
                    sizeLabel.text = "${emuView.selectedGroupName} ${p + 50}%"
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
            })
        }
        bar.addView(sizeSeek, LinearLayout.LayoutParams(dp(90), WRAP_CONTENT).apply { rightMargin = dp(8) })

        emuView.setEditSelectionListener { _, name, scale ->
            val p = ((scale - 0.50f) * 100f).toInt().coerceIn(0, 110)
            sizeSeek.progress = p
            sizeLabel.text = "$name ${p + 50}%"
        }

        val opLabel = TextView(this).apply {
            text = "Opac ${(emuView.padOpacity * 100).toInt()}%"
            typeface = Xmb.regular(this@MainActivity)
            textSize = 11.5f
            setTextColor(Color.WHITE)
        }
        bar.addView(opLabel, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(6) })

        val seek = android.widget.SeekBar(this).apply {
            max = 80
            progress = ((emuView.padOpacity - 0.20f) * 100f).toInt().coerceIn(0, 80)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    val op = (p + 20) / 100f
                    emuView.padOpacity = op
                    opLabel.text = "Opac ${p + 20}%"
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
            })
        }
        bar.addView(seek, LinearLayout.LayoutParams(dp(85), WRAP_CONTENT).apply { rightMargin = dp(8) })

        fun makeBtn(label: String, bgColor: Int, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                typeface = Xmb.bold(this@MainActivity)
                textSize = 11.5f
                setTextColor(Color.WHITE)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(bgColor)
                }
                setOnClickListener { onClick() }
            }
        }

        lateinit var gridBtn: TextView
        gridBtn = makeBtn(if (emuView.isSnapToGrid) "Grid: ON" else "Grid: OFF", 0x33FFFFFF) {
            val next = !emuView.isSnapToGrid
            emuView.isSnapToGrid = next
            gridBtn.text = if (next) "Grid: ON" else "Grid: OFF"
        }
        bar.addView(gridBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(5) })

        val resetBtn = makeBtn("Reset", 0x33FFFFFF) {
            emuView.resetLayout()
            seek.progress = ((emuView.padOpacity - 0.20f) * 100f).toInt().coerceIn(0, 80)
            opLabel.text = "Opac ${(emuView.padOpacity * 100).toInt()}%"
        }
        bar.addView(resetBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(5) })

        val saveBtn = makeBtn("Salvar", 0xFF0284C7.toInt()) {
            exitControlsEditor(save = true)
        }
        bar.addView(saveBtn)

        return bar
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (editorToolbar.visibility == View.VISIBLE) {
            exitControlsEditor(save = false)
            return
        }
        if (emuView.visibility == View.VISIBLE) {
            onOpenXmbMenu()
            return
        }
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        val updatedDir = PrefsHelper.getStoreDownloadDir(this)
        if (updatedDir.absolutePath != romDir.absolutePath) {
            romDir = updatedDir
            rebuildItems()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE_PERM) {
            val updatedDir = PrefsHelper.getStoreDownloadDir(this)
            if (updatedDir.absolutePath != romDir.absolutePath) {
                romDir = updatedDir
                rebuildItems()
            }
        }
    }

    private fun ensureStoragePermissionAndRomDir() {
        if (PrefsHelper.hasStoragePermission(this) || storagePromptShown) return
        storagePromptShown = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            XmbDialog.show(
                this,
                title = "Pasta SNES na raiz",
                message = "Permita o acesso aos arquivos para o emulador criar e usar a pasta SNES na raiz do aparelho como padrão para suas ROMs.",
                primaryLabel = "Permitir",
                onPrimary = {
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (_: Exception) {
                        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                },
                secondaryLabel = "Depois"
            )
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQ_STORAGE_PERM
            )
        }
    }

    private fun getAppVersionInfo(): Pair<Long, String> {
        return try {
            val pi = packageManager.getPackageInfo(packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            code to (pi.versionName ?: "1.0-xmb")
        } catch (_: Exception) {
            1L to "1.0-xmb"
        }
    }

    private fun isRemoteReleaseNewer(remoteTag: String, localCode: Long, localName: String): Boolean {
        val buildMatch = Regex("""build-(\d+)""", RegexOption.IGNORE_CASE).find(remoteTag)
        if (buildMatch != null) {
            val remoteBuild = buildMatch.groupValues[1].toLongOrNull() ?: 0L
            return remoteBuild > localCode
        }
        val semverRe = Regex("""(\d+)\.(\d+)(?:\.(\d+))?""")
        val rMatch = semverRe.find(remoteTag)
        val lMatch = semverRe.find(localName)
        if (rMatch != null && lMatch != null) {
            for (i in 1..3) {
                val rv = rMatch.groupValues[i].toIntOrNull() ?: 0
                val lv = lMatch.groupValues[i].toIntOrNull() ?: 0
                if (rv != lv) return rv > lv
            }
            return false
        }
        return remoteTag.isNotBlank() && !remoteTag.equals(localName, ignoreCase = true)
    }

    private fun checkGitHubUpdate(silent: Boolean) {
        if (updateCheckRunning) return
        updateCheckRunning = true
        if (!silent) {
            XmbToast.show(this, "Verificando atualizações no GitHub...", Xmb.ICON_UPDATE_CHECK)
        }
        Thread({
            try {
                val res = HttpHelper.request(
                    GITHUB_RELEASES_API,
                    null,
                    arrayOf("Accept: application/vnd.github+json", "User-Agent: SuperNESDroid-XMB"),
                    15,
                    allowCompression = true
                )
                val code = (res[0] as? String)?.toIntOrNull() ?: -1
                val body = String((res[3] as? ByteArray) ?: ByteArray(0), Charsets.UTF_8)
                var latestTag: String? = null
                var latestName: String? = null
                var htmlUrl = GITHUB_RELEASES_WEB
                var apkUrl: String? = null
                var lastHttpCode = code

                if (code in 200..299 && body.isNotBlank()) {
                    val arr = JSONArray(body)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        if (obj.optBoolean("draft", false)) continue
                        latestTag = obj.optString("tag_name", "").trim()
                        latestName = obj.optString("name", latestTag).trim()
                        htmlUrl = obj.optString("html_url", GITHUB_RELEASES_WEB).ifBlank { GITHUB_RELEASES_WEB }
                        val assets = obj.optJSONArray("assets")
                        if (assets != null) {
                            var debugApk: String? = null
                            var releaseApk: String? = null
                            for (j in 0 until assets.length()) {
                                val asset = assets.optJSONObject(j) ?: continue
                                val aName = asset.optString("name", "")
                                val dl = asset.optString("browser_download_url", "")
                                if (dl.endsWith(".apk", ignoreCase = true)) {
                                    if (aName.contains("release", ignoreCase = true)) {
                                        releaseApk = dl
                                    } else if (debugApk == null) {
                                        debugApk = dl
                                    }
                                }
                            }
                            apkUrl = debugApk ?: releaseApk
                        }
                        break
                    }
                } else {
                    // Fallback to GitHub Atom feed (no API rate limit / avoids HTTP 403)
                    val atomRes = HttpHelper.request(
                        GITHUB_RELEASES_ATOM,
                        null,
                        arrayOf("User-Agent: SuperNESDroid-XMB"),
                        15,
                        allowCompression = true
                    )
                    lastHttpCode = (atomRes[0] as? String)?.toIntOrNull() ?: -1
                    val atomBody = String((atomRes[3] as? ByteArray) ?: ByteArray(0), Charsets.UTF_8)
                    if (lastHttpCode in 200..299 && atomBody.isNotBlank()) {
                        val entryMatch = Regex("""<entry>([\s\S]*?)</entry>""").find(atomBody)
                        val entryXml = entryMatch?.groupValues?.get(1) ?: ""
                        val tagMatch = Regex("""releases/tag/([^"<\s]+)""").find(entryXml)
                        val titleMatch = Regex("""<title>([^<]+)</title>""").find(entryXml)
                        latestTag = tagMatch?.groupValues?.get(1)?.trim()
                        latestName = titleMatch?.groupValues?.get(1)?.trim() ?: latestTag
                        if (!latestTag.isNullOrBlank()) {
                            htmlUrl = "https://github.com/WINDROID-EMU/SNES-XMB/releases/tag/$latestTag"
                        }
                    } else {
                        if (!silent) {
                            runOnUiThread {
                                XmbToast.show(this, "Falha ao checar GitHub (HTTP $lastHttpCode)", Xmb.ICON_UPDATE_CHECK)
                            }
                        }
                        return@Thread
                    }
                }

                if (latestTag.isNullOrBlank()) {
                    if (!silent) {
                        runOnUiThread {
                            XmbToast.show(this, "Nenhuma release encontrada no GitHub", Xmb.ICON_UPDATE_CHECK)
                        }
                    }
                    return@Thread
                }

                val (localCode, localName) = getAppVersionInfo()
                val hasUpdate = isRemoteReleaseNewer(latestTag, localCode, localName)
                val targetUrl = apkUrl ?: htmlUrl

                runOnUiThread {
                    if (hasUpdate) {
                        availableUpdateTag = latestTag
                        availableUpdateName = latestName
                        availableUpdateUrl = targetUrl
                        rebuildItems()
                        if (silent) {
                            XmbToast.show(this, "Nova atualização no GitHub: $latestTag", Xmb.ICON_UPDATE_CHECK, longDuration = true)
                        } else {
                            XmbDialog.show(
                                this,
                                title = "Atualização Disponível",
                                message = "Nova versão no GitHub: $latestName ($latestTag)\n\nDeseja baixar o novo APK?",
                                primaryLabel = "Baixar APK",
                                onPrimary = {
                                    try {
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
                                    } catch (_: Exception) {
                                        XmbToast.show(this, "Não foi possível abrir o link", Xmb.ICON_UPDATE_CHECK)
                                    }
                                },
                                secondaryLabel = "Depois"
                            )
                        }
                    } else {
                        availableUpdateTag = null
                        availableUpdateName = null
                        availableUpdateUrl = null
                        rebuildItems()
                        if (!silent) {
                            XmbToast.show(this, "Você já está na última build", Xmb.ICON_UPDATE_CHECK)
                        }
                    }
                }
            } catch (e: Exception) {
                if (!silent) {
                    runOnUiThread {
                        XmbToast.show(this, "Erro ao verificar update: ${e.message ?: "rede"}", Xmb.ICON_UPDATE_CHECK)
                    }
                }
            } finally {
                updateCheckRunning = false
            }
        }, "GitHubUpdateThread").start()
    }

    override fun onPause() {
        super.onPause()
        if (emuRunning && emuView.visibility == View.VISIBLE && !pauseMenuOpen) {
            onOpenXmbMenu()
        }
    }

    override fun onDestroy() {
        inputManager?.unregisterInputDeviceListener(inputDeviceListener)
        TorrentStoreManager.removeListener(storeListener)
        stopEmulationLoop()
        SnesCore.nativeCheatReset()
        SnesCore.nativeUnload()
        super.onDestroy()
    }
}

package com.ewbible.app.mainactivity

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.daily.DailyVerseNotifier
import com.ewbible.app.data.database.AppDatabase
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.sync.NetworkMonitor
import com.ewbible.app.data.sync.SyncManager
import com.ewbible.app.logcat.AppLogger
import com.ewbible.app.logcat.CrashReporter
import com.ewbible.app.logcat.CrashReportDialog
import com.ewbible.app.openew.OpenEWViewModel
import com.ewbible.app.ui.components.HomeScreen
import com.ewbible.app.ui.theme.EWBibleTheme
import com.ewbible.app.ui.viewmodel.ChatViewModel
import com.ewbible.app.ui.viewmodel.ChatViewModelFactory
import com.ewbible.app.ui.viewmodel.HomeViewModel
import com.ewbible.app.ui.viewmodel.HomeViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    // DAILY VERSE: dao is only ready after startup, so hold it here
    private var daoForDailyVerse: BibleDao? = null
    private var dailyVerseFired = false

    // DAILY VERSE: tap on notification -> open that chapter
    // Holds (bookId, chapter) from DailyVerseNotifier intent extras
    private var pendingDeepLink by mutableStateOf<Pair<Int, Int>?>(null)

    private fun readDeepLinkFromIntent(intent: Intent?) {
        if (intent == null) return
        val bookId = intent.getIntExtra("open_book_id", -1)
        val chapter = intent.getIntExtra("open_chapter", -1)
        if (bookId != -1 && chapter != -1) {
            pendingDeepLink = bookId to chapter
            AppLogger.log("DAILY_VERSE", "Deep link: book=$bookId chapter=$chapter")
        }
    }

    // DAILY VERSE: fire once per app open, never twice
    // FIX: don't mark as fired if permission not granted yet,
    // otherwise the permission callback can never retry it
    private fun fireDailyVerse() {
        if (dailyVerseFired) return
        val dao = daoForDailyVerse ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) return
        }
        dailyVerseFired = true
        DailyVerseNotifier.showVerseOnAppOpen(applicationContext, dao)
    }

    // DAILY VERSE: when app is already open and user taps notification,
    // onCreate() does NOT run again - this does. Without it tap is lost.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readDeepLinkFromIntent(intent)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        AppLogger.log("PERMISSION", "Notification permission granted=$granted")
        CrashReporter.breadcrumb(this, "Notification permission granted=$granted")
        // DAILY VERSE: user just granted it - fire now, don't wait for next open
        if (granted) fireDailyVerse()
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun isCurrentlyOnline(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Throwable) {
            AppLogger.log("NETWORK", "isCurrentlyOnline failed: ${e.message}")
            CrashReporter.recordNonFatal("MainActivity-OnlineCheck", e)
            false
        }
    }

    private data class Startup(
        val dao: BibleDao?,
        val syncManager: SyncManager?,
        val preferences: AppPreferences,
        val aiRepository: AiRepository,
        val savedCrash: String?,
        val startupError: String?
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = true

        // DAILY VERSE: read tap extras from cold start (app was closed)
        readDeepLinkFromIntent(intent)

        NetworkMonitor.start(applicationContext)
        askNotificationPermission()
        AppLogger.log("APP", "MainActivity.onCreate")
        CrashReporter.breadcrumb(this, "MainActivity.onCreate")

        val preferences = AppPreferences(applicationContext)
        val aiRepository = AiRepository()

        var startup by mutableStateOf<Startup?>(null)
        var startupFailed by mutableStateOf<String?>(null)

        lifecycleScope.launch(CrashReporter.coroutineHandler) {
            val result = try {
                withContext(Dispatchers.IO) {
                    val savedCrash = try {
                        CrashReporter.getLastCrashAsync(this@MainActivity)
                    } catch (e: Throwable) {
                        AppLogger.log("CRASH", "Failed to read last crash: ${e.message}")
                        null
                    }
                    if (savedCrash != null) {
                        CrashReporter.breadcrumb(this@MainActivity, "App restarted after FATAL crash")
                        AppLogger.log("CRASH", "Previous FATAL crash found, will show dialog")
                    } else {
                        val nonFatal = try { CrashReporter.getLastNonFatalAsync(this@MainActivity) } catch (_: Throwable) { null }
                        if (nonFatal != null) {
                            CrashReporter.breadcrumb(this@MainActivity, "Non-fatal report available in Settings, no popup")
                        }
                    }

                    val sync = try {
                        SyncManager().also {
                            AppLogger.log("SYNC", "SyncManager init OK")
                            CrashReporter.breadcrumb(this@MainActivity, "SyncManager init OK")
                        }
                    } catch (e: Throwable) {
                        AppLogger.log("SYNC", "SyncManager init FAILED: ${e.message}")
                        CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-Sync-Init", e)
                        null
                    }

                    var startupError: String? = null
                    var dao: BibleDao? = null
                    try {
                        dao = AppDatabase.getInstance(applicationContext).bibleDao()
                        val dbDir = applicationContext.getDatabasePath("x").parentFile
                        val dbList = dbDir?.listFiles()
                            ?.filter { it.name.endsWith(".db") }
                            ?.joinToString(", ") { "${it.name}=${it.length() / 1024}KB" }
                            ?: "(no db dir)"
                        AppLogger.log("DB", "DAO OK, dbFiles: $dbList")
                        CrashReporter.dbLog("dao OK, dbFiles: $dbList")
                    } catch (e: Throwable) {
                        startupError = e.toString() + "\n" + (e.cause?.toString() ?: "")
                        AppLogger.log("DB", "DB INIT FAILED: ${e.message} cause=${e.cause}")
                        CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-DB-Init", e)
                        CrashReporter.dbLog("DB INIT FAILED: ${e.message}")
                    }
                    Startup(dao, sync, preferences, aiRepository, savedCrash, startupError)
                }
            } catch (e: Throwable) {
                AppLogger.log("STARTUP", "Startup FAILED: ${e.message}")
                CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-Startup", e)
                startupFailed = e.toString() + "\n" + (e.cause?.toString() ?: "")
                null
            }
            if (result != null) {
                startup = result
                // DAILY VERSE: DAO is ready now - fire it here, not in onCreate
                // Before: dao was null in onCreate, so notification never fired
                daoForDailyVerse = result.dao
                fireDailyVerse()
            }
        }

        setContent {
            val isDarkMode by preferences.isDarkMode.collectAsState(initial = null)
            val useDarkTheme = isDarkMode ?: false
            val current = startup
            val failed = startupFailed

            var showCrashDialog by remember { mutableStateOf(false) }
            var crashText by remember { mutableStateOf("") }

            LaunchedEffect(current?.savedCrash) {
                if (current?.savedCrash != null) {
                    crashText = current.savedCrash ?: ""
                    showCrashDialog = true
                }
            }

            EWBibleTheme(darkTheme = useDarkTheme) {
                SideEffect {
                    val isLight = !useDarkTheme
                    window.statusBarColor = if (isLight) Color.WHITE else Color.BLACK
                    window.navigationBarColor = if (isLight) Color.WHITE else Color.BLACK
                    WindowCompat.getInsetsController(window, window.decorView)
                        .isAppearanceLightStatusBars = isLight
                }
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when {
                        failed != null -> Box(
                            Modifier.fillMaxSize().padding(16.dp), Alignment.Center
                        ) {
                            Text(
                                "Startup failed.\n\n$failed\n\nTake a screenshot, or check Settings > Debug Logs.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        current == null -> Box(Modifier.fillMaxSize()) {}
                        current.startupError != null -> Box(
                            Modifier.fillMaxSize().padding(16.dp), Alignment.Center
                        ) {
                            Text(
                                "Database failed to open.\n\n${current.startupError}\n\nTake a screenshot, or copy this from the crash report.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        current.dao != null -> {
                            val dao = current.dao!!
                            val homeFactory = remember(dao) {
                                HomeViewModelFactory(
                                    dao = dao,
                                    preferences = preferences,
                                    aiRepository = aiRepository,
                                    syncManager = current.syncManager
                                )
                            }
                            val chatFactory = remember(dao, aiRepository) {
                                ChatViewModelFactory(
                                    dao = dao,
                                    aiRepository = aiRepository,
                                    syncManager = current.syncManager
                                )
                            }
                            val homeViewModel: HomeViewModel = viewModel(factory = homeFactory)
                            val chatViewModel: ChatViewModel = viewModel(factory = chatFactory)
                            val bibleViewModel: BibleViewModel = homeViewModel.bibleViewModel
                            val openEWViewModel: OpenEWViewModel = homeViewModel.openEWViewModel

                            // DAILY VERSE: deep link is ready here, after ViewModels exist.
                            // Wire this to your HomeViewModel's open-chapter function.
                            // Example - replace with your real function name:
                            // LaunchedEffect(pendingDeepLink) {
                            //     val link = pendingDeepLink ?: return@LaunchedEffect
                            //     homeViewModel.openChapter(link.first, link.second)
                            //     pendingDeepLink = null
                            // }
                            // For now we just log it so tap doesn't get lost silently.
                            LaunchedEffect(pendingDeepLink) {
                                val link = pendingDeepLink ?: return@LaunchedEffect
                                AppLogger.log("DAILY_VERSE", "Pending deep link waiting: book=${link.first} chapter=${link.second}")
                            }

                            DisposableEffect(homeViewModel) {
                                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                                homeViewModel.setOnline(isCurrentlyOnline())
                                val callback = object : ConnectivityManager.NetworkCallback() {
                                    override fun onAvailable(network: Network) { homeViewModel.setOnline(true) }
                                    override fun onLost(network: Network) { homeViewModel.setOnline(false) }
                                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                                        homeViewModel.setOnline(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                                    }
                                    override fun onUnavailable() {
                                        AppLogger.log("NETWORK", "Network unavailable")
                                    }
                                }
                                val request = NetworkRequest.Builder()
                                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                                try { cm.registerNetworkCallback(request, callback) } catch (e: Throwable) {
                                    AppLogger.log("NETWORK", "registerNetworkCallback failed: ${e.message}")
                                }
                                onDispose { runCatching { cm.unregisterNetworkCallback(callback) } }
                            }
                            HomeScreen(
                                homeViewModel = homeViewModel,
                                bibleViewModel = bibleViewModel,
                                openEWViewModel = openEWViewModel,
                                chatViewModel = chatViewModel,
                                preferences = preferences
                            )
                        }
                    }
                    if (showCrashDialog) {
                        CrashReportDialog(
                            crashText = crashText,
                            onCopy = {
                                try {
                                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Crash Report", crashText))
                                    AppLogger.log("CRASH", "Crash report copied to clipboard")
                                } catch (e: Throwable) {
                                    AppLogger.log("CRASH", "Copy failed: ${e.message}")
                                }
                            },
                            onClear = {
                                lifecycleScope.launch(Dispatchers.IO) {
                                    CrashReporter.consumeFatalAsync(this@MainActivity)
                                }
                                crashText = ""; showCrashDialog = false
                            },
                            onDismiss = { showCrashDialog = false }
                        )
                    }
                }
            }
        }
    }
}
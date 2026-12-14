package com.ewbible.app.mainactivity

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.auth.GoogleAuth
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.daily.DailyVerseNotifier
import com.ewbible.app.data.database.AppDatabase
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.readingplan.PlanProgress
import com.ewbible.app.data.reminder.ReminderManager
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

    private var daoForDailyVerse: BibleDao? = null
    private var dailyVerseFired = false
    private var pendingDeepLink by mutableStateOf<Pair<Int, Int>?>(null)
    // FIX: every app-switch, not once-per-day.
    // onPause alone = picker / dialog, do NOT fire.
    // onStop = Home / Recent / Lock / switch app, DO fire on next onStart.
    private var wasStopped = false

    // FIX 1: Plain @Volatile Boolean for splash, NOT Compose MutableState.
    // setKeepOnScreenCondition is checked before every frame, it must be fast.
    @Volatile
    private var isStartupDone = false

    private data class Startup(
        val dao: BibleDao?,
        val syncManager: SyncManager?,
        val preferences: AppPreferences,
        val aiRepository: AiRepository,
        val savedCrash: String?,
        val startupError: String?
    )

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            AppLogger.log("PERMISSION", "Notification permission granted=$granted")
            CrashReporter.breadcrumb(this, "Notification permission granted=$granted")
            if (granted) {
                // Allow re-fire on this switch, permission just granted.
                dailyVerseFired = false
                fireDailyVerse()
            }
        }

    private fun parseDeepLink(intent: Intent?): Pair<Int, Int>? {
        if (intent == null) return null
        val bookId = intent.getIntExtra("open_book_id", -1)
        val chapter = intent.getIntExtra("open_chapter", -1)
        if (bookId !in 1..66 || chapter <= 0) return null
        return bookId to chapter
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingDeepLink = parseDeepLink(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_DAILY_VERSE_FIRED, dailyVerseFired)
        super.onSaveInstanceState(outState)
    }

    // FIX: every switch - onStop marks a real switch, onStart fires again.
    override fun onStop() {
        super.onStop()
        wasStopped = true
    }

    override fun onStart() {
        super.onStart()
        if (!isStartupDone) return
        if (!wasStopped) return
        wasStopped = false
        // Every switch: reset gate so verse pops again, even same day / same minute.
        dailyVerseFired = false
        fireDailyVerse()
        // FIX REMINDER: re-check reminders on every switch, not only onCreate.
        // If user changed reminder time, or system cleared alarms, this re-schedules it.
        runCatching { ReminderManager.preload(applicationContext) }.onFailure {
            AppLogger.log("REMINDER", "Reminder preload on switch failed: ${it.message}")
        }
    }

    private fun fireDailyVerse() {
        if (dailyVerseFired) return
        val dao = daoForDailyVerse ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permissionGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!permissionGranted) return
        }
        dailyVerseFired = true
        try {
            DailyVerseNotifier.showVerseOnAppOpen(applicationContext, dao)
        } catch (e: Exception) {
            dailyVerseFired = false
            AppLogger.log("DAILY_VERSE", "Could not show daily verse: ${e.message}")
            CrashReporter.recordNonFatal(this, "MainActivity-DailyVerse", e)
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) return
        notificationPermissionLauncher.launch(permission)
    }

    private fun isCurrentlyOnline(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Exception) {
            AppLogger.log("NETWORK", "Online check failed: ${e.message}")
            CrashReporter.recordNonFatal(this, "MainActivity-OnlineCheck", e)
            false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // FIX 2: installSplashScreen() BEFORE super.onCreate() - per Android docs.
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        // FIX 3: Keep splash ONLY until startup finishes. No Compose state here.
        // Seeding 31k verses takes >10s on first install, so DO NOT withTimeout() it.
        // Splash will stay, then first frame will be Loading UI, not white.
        splashScreen.setKeepOnScreenCondition { !isStartupDone }

        dailyVerseFired = savedInstanceState?.getBoolean(KEY_DAILY_VERSE_FIRED) ?: false
        pendingDeepLink = parseDeepLink(intent)

        AppLogger.log("APP", "MainActivity.onCreate")
        CrashReporter.breadcrumb(this, "MainActivity.onCreate")

        try { NetworkMonitor.start(applicationContext) } catch (e: Exception) {
            AppLogger.log("NETWORK", "NetworkMonitor startup failed: ${e.message}")
            CrashReporter.recordNonFatal(this, "NetworkMonitor-Start", e)
        }
        runCatching { ReminderManager.preload(applicationContext) }.onFailure {
            AppLogger.log("REMINDER", "Reminder preload failed: ${it.message}")
        }
        runCatching { PlanProgress.preload(applicationContext) }.onFailure {
            AppLogger.log("READING_PLAN", "Plan preload failed: ${it.message}")
        }
        askNotificationPermission()

        val preferences = AppPreferences(applicationContext)
        val aiRepository = AiRepository()

        var startup by mutableStateOf<Startup?>(null)
        var startupFailed by mutableStateOf<String?>(null)

        lifecycleScope.launch(CrashReporter.coroutineHandler) {
            // NO withTimeout() - Room seeding is not cancellable safely.
            // If we cancel at 10s, AppDatabase stays locked / half-seeded.
            val result: Startup? = try {
                withContext(Dispatchers.IO) {
                    AppLogger.log("STARTUP", "Step 1: Reading crash reports")
                    val savedCrash = try {
                        CrashReporter.getLastCrashAsync(this@MainActivity)
                    } catch (e: Exception) {
                        AppLogger.log("CRASH", "Could not read fatal crash: ${e.message}")
                        null
                    }
                    if (savedCrash != null) {
                        CrashReporter.breadcrumb(this@MainActivity, "App restarted after fatal crash")
                        AppLogger.log("CRASH", "Previous fatal crash found")
                    } else {
                        val nonFatal = try {
                            CrashReporter.getLastNonFatalAsync(this@MainActivity)
                        } catch (_: Exception) { null }
                        if (nonFatal != null) {
                            CrashReporter.breadcrumb(this@MainActivity, "Non-fatal report available in Settings")
                        }
                    }

                    AppLogger.log("STARTUP", "Step 2: Initializing SyncManager")
                    val syncManager = try {
                        SyncManager().also {
                            AppLogger.log("SYNC", "SyncManager initialized")
                            CrashReporter.breadcrumb(this@MainActivity, "SyncManager initialization successful")
                        }
                    } catch (e: Exception) {
                        AppLogger.log("SYNC", "SyncManager initialization failed: ${e.message}")
                        CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-Sync-Init", e)
                        null
                    }

                    AppLogger.log("STARTUP", "Step 3: Opening AppDatabase")
                    var dao: BibleDao? = null
                    var startupError: String? = null
                    try {
                        val database = AppDatabase.getInstance(applicationContext)
                        dao = database.bibleDao()
                        val dbDir = applicationContext.getDatabasePath("ewbible.db").parentFile
                        val dbFiles = dbDir?.listFiles()
                            ?.filter { it.name.endsWith(".db") }
                            ?.joinToString(", ") { "${it.name}=${it.length() / 1024}KB" }
                            ?: "(database directory unavailable)"
                        AppLogger.log("DB", "DAO ready. Database files: $dbFiles")
                        CrashReporter.dbLog("DAO ready. Database files: $dbFiles")
                    } catch (e: Exception) {
                        startupError = e.toString() + "\n" + (e.cause?.toString() ?: "")
                        AppLogger.log("DB", "Database initialization failed: ${e.message}")
                        CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-DB-Init", e)
                        CrashReporter.dbLog("Database initialization failed: ${e.message}")
                    }
                    if (dao == null && startupError == null) {
                        startupError = "DAO is null but AppDatabase did not report an exception."
                        AppLogger.log("DB", startupError)
                    }
                    AppLogger.log("STARTUP", "Step 4: Startup complete. daoNull=${dao == null}")
                    Startup(dao, syncManager, preferences, aiRepository, savedCrash, startupError)
                }
            } catch (e: Exception) {
                AppLogger.log("STARTUP", "Startup failed: ${e.message}")
                CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-Startup", e)
                startupFailed = e.toString() + "\n" + (e.cause?.toString() ?: "")
                null
            }

            if (result != null) {
                startup = result
                daoForDailyVerse = result.dao
                fireDailyVerse()
            }
            // FIX 4: Release splash AFTER startup state is set.
            // This is what lets first frame draw HomeScreen / Loading, not white.
            isStartupDone = true
        }

        setContent {
            val current = startup
            val failed = startupFailed
            var showCrashDialog by remember { mutableStateOf(false) }
            var crashText by remember { mutableStateOf("") }
            val googleAuth = remember { GoogleAuth(applicationContext) }

            LaunchedEffect(current?.savedCrash) {
                current?.savedCrash?.let { crashText = it; showCrashDialog = true }
            }

            EWBibleTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when {
                        failed != null -> {
                            Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                                Text(text = "Startup failed.\n\n$failed", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        // FIX 5: Never render a blank Box. Show loading, so white screen is impossible.
                        current == null -> {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Text("Loading Bible...", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        current.startupError != null -> {
                            Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                                Text(text = "Database failed to open.\n\n${current.startupError}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        current.dao != null -> {
                            val dao = current.dao
                            val homeFactory = remember(dao, preferences, aiRepository, current.syncManager) {
                                HomeViewModelFactory(dao, preferences, aiRepository, current.syncManager)
                            }
                            val chatFactory = remember(dao, aiRepository, current.syncManager) {
                                ChatViewModelFactory(dao, aiRepository, current.syncManager)
                            }
                            val homeViewModel: HomeViewModel = viewModel(factory = homeFactory)
                            val chatViewModel: ChatViewModel = viewModel(factory = chatFactory)
                            val bibleViewModel: BibleViewModel = homeViewModel.bibleViewModel
                            val openEWViewModel: OpenEWViewModel = homeViewModel.openEWViewModel
                            val deepLink = pendingDeepLink

                            // FIX 6: REMOVED bibleReady gate.
                            // Old code: if (!bibleReady) Box(white) else HomeScreen
                            // That gate was the white screen. HomeScreen must own its own loading state.
                            LaunchedEffect(deepLink) {
                                if (deepLink != null) {
                                    try {
                                        homeViewModel.handleDeepLink(deepLink.first, deepLink.second)
                                        AppLogger.log("DAILY_VERSE", "Opened notification link: book=${deepLink.first}, chapter=${deepLink.second}")
                                    } catch (e: Exception) {
                                        AppLogger.log("DAILY_VERSE", "Deep link handling failed: ${e.message}")
                                    } finally {
                                        if (pendingDeepLink == deepLink) pendingDeepLink = null
                                    }
                                }
                            }

                            DisposableEffect(homeViewModel) {
                                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                                homeViewModel.setOnline(isCurrentlyOnline())
                                val callback = object : ConnectivityManager.NetworkCallback() {
                                    override fun onAvailable(network: Network) { homeViewModel.setOnline(isCurrentlyOnline()) }
                                    override fun onLost(network: Network) { homeViewModel.setOnline(isCurrentlyOnline()) }
                                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                                        homeViewModel.setOnline(
                                            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                                                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                                        )
                                    }
                                    override fun onUnavailable() {
                                        AppLogger.log("NETWORK", "Requested network unavailable")
                                        homeViewModel.setOnline(false)
                                    }
                                }
                                val request = NetworkRequest.Builder()
                                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                                var registered = false
                                try { cm.registerNetworkCallback(request, callback); registered = true } catch (e: Exception) {
                                    AppLogger.log("NETWORK", "Network callback registration failed: ${e.message}")
                                    CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-NetworkCallback", e)
                                }
                                onDispose {
                                    if (registered) runCatching { cm.unregisterNetworkCallback(callback) }
                                }
                            }

                            HomeScreen(
                                homeViewModel = homeViewModel,
                                bibleViewModel = bibleViewModel,
                                openEWViewModel = openEWViewModel,
                                chatViewModel = chatViewModel,
                                preferences = preferences,
                                dao = dao,
                                googleAuth = googleAuth,
                                syncManager = current.syncManager
                            )
                        }
                        else -> {
                            Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Startup failed.\n\nDAO is null and no error was reported.\nCheck Settings > Debug Logs.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }

                    if (showCrashDialog) {
                        CrashReportDialog(
                            crashText = crashText,
                            onCopy = {
                                try {
                                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Crash Report", crashText))
                                    AppLogger.log("CRASH", "Crash report copied")
                                } catch (e: Exception) { AppLogger.log("CRASH", "Copy failed: ${e.message}") }
                            },
                            onClear = {
                                lifecycleScope.launch(Dispatchers.IO) { CrashReporter.consumeFatalAsync(this@MainActivity) }
                                crashText = ""
                                showCrashDialog = false
                            },
                            onDismiss = { showCrashDialog = false }
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val KEY_DAILY_VERSE_FIRED = "main_activity_daily_verse_fired"
    }
}

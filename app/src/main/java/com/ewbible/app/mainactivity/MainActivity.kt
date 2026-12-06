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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.auth.GoogleAuth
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class MainActivity : ComponentActivity() {

    private var daoForDailyVerse: BibleDao? = null
    private var dailyVerseFired = false
    private var pendingDeepLink by mutableStateOf<Pair<Int, Int>?>(null)

    private fun parseDeepLink(intent: Intent?): Pair<Int, Int>? {
        if (intent == null) return null

        val bookId = intent.getIntExtra("open_book_id", -1)
        val chapter = intent.getIntExtra("open_chapter", -1)

        if (bookId <= 0 || chapter <= 0) return null

        return bookId to chapter
    }

    private fun fireDailyVerse() {
        if (dailyVerseFired) return

        val dao = daoForDailyVerse ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
        }

        dailyVerseFired = true
        DailyVerseNotifier.showVerseOnAppOpen(applicationContext, dao)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        val link = parseDeepLink(intent)
        if (link != null) {
            pendingDeepLink = link
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        AppLogger.log(
            "PERMISSION",
            "Notification permission granted=$granted"
        )
        CrashReporter.breadcrumb(
            this,
            "Notification permission granted=$granted"
        )

        if (granted) {
            fireDailyVerse()
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(
                    Manifest.permission.POST_NOTIFICATIONS
                )
            }
        }
    }

    private fun isCurrentlyOnline(): Boolean {
        return try {
            val cm = getSystemService(
                Context.CONNECTIVITY_SERVICE
            ) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false

            caps.hasCapability(
                NetworkCapabilities.NET_CAPABILITY_INTERNET
            ) && caps.hasCapability(
                NetworkCapabilities.NET_CAPABILITY_VALIDATED
            )
        } catch (e: Throwable) {
            AppLogger.log(
                "NETWORK",
                "isCurrentlyOnline failed: ${e.message}"
            )
            CrashReporter.recordNonFatal(
                "MainActivity-OnlineCheck",
                e
            )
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
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        window.setBackgroundDrawableResource(android.R.color.white)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE

        WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = true

        pendingDeepLink = parseDeepLink(intent)

        try {
            NetworkMonitor.start(applicationContext)
        } catch (e: Throwable) {
            AppLogger.log(
                "NETWORK",
                "NetworkMonitor.start threw: ${e.message}"
            )
            CrashReporter.recordNonFatal(
                "NetworkMonitor-Start",
                e
            )
        }

        askNotificationPermission()
        AppLogger.log("APP", "MainActivity.onCreate")
        CrashReporter.breadcrumb(this, "MainActivity.onCreate")

        val preferences = AppPreferences(applicationContext)
        val aiRepository = AiRepository()

        var startup by mutableStateOf<Startup?>(null)
        var startupFailed by mutableStateOf<String?>(null)

        splashScreen.setKeepOnScreenCondition {
            startup == null && startupFailed == null
        }

        lifecycleScope.launch(CrashReporter.coroutineHandler) {
            val result = try {
                withTimeout(10000) {
                    withContext(Dispatchers.IO) {
                        AppLogger.log(
                            "STARTUP",
                            "Step 1: reading last crash"
                        )

                        val savedCrash = try {
                            CrashReporter.getLastCrashAsync(
                                this@MainActivity
                            )
                        } catch (e: Throwable) {
                            AppLogger.log(
                                "CRASH",
                                "Failed to read last crash: ${e.message}"
                            )
                            null
                        }

                        if (savedCrash != null) {
                            CrashReporter.breadcrumb(
                                this@MainActivity,
                                "App restarted after FATAL crash"
                            )
                            AppLogger.log(
                                "CRASH",
                                "Previous FATAL crash found, will show dialog"
                            )
                        } else {
                            val nonFatal = try {
                                CrashReporter.getLastNonFatalAsync(
                                    this@MainActivity
                                )
                            } catch (_: Throwable) {
                                null
                            }

                            if (nonFatal != null) {
                                CrashReporter.breadcrumb(
                                    this@MainActivity,
                                    "Non-fatal report available in Settings, no popup"
                                )
                            }
                        }

                        AppLogger.log(
                            "STARTUP",
                            "Step 2: SyncManager init"
                        )

                        val sync = try {
                            SyncManager().also {
                                AppLogger.log(
                                    "SYNC",
                                    "SyncManager init OK"
                                )
                                CrashReporter.breadcrumb(
                                    this@MainActivity,
                                    "SyncManager init OK"
                                )
                            }
                        } catch (e: Throwable) {
                            AppLogger.log(
                                "SYNC",
                                "SyncManager init FAILED: ${e.message}"
                            )
                            CrashReporter.recordNonFatal(
                                this@MainActivity,
                                "MainActivity-Sync-Init",
                                e
                            )
                            null
                        }

                        AppLogger.log(
                            "STARTUP",
                            "Step 3: AppDatabase.getInstance"
                        )

                        var startupError: String? = null
                        var dao: BibleDao? = null

                        try {
                            val database = AppDatabase.getInstance(
                                applicationContext
                            )
                            dao = database.bibleDao()

                            val dbDir = applicationContext.getDatabasePath(
                                "ewbible.db"
                            ).parentFile

                            val dbList = dbDir?.listFiles()
                                ?.filter { it.name.endsWith(".db") }
                                ?.joinToString(", ") {
                                    "${it.name}=${it.length() / 1024}KB"
                                }
                                ?: "(no db dir)"

                            AppLogger.log(
                                "DB",
                                "DAO OK, dbFiles: $dbList"
                            )
                            CrashReporter.dbLog(
                                "dao OK, dbFiles: $dbList"
                            )
                        } catch (e: Throwable) {
                            startupError = e.toString() + "\n" +
                                    (e.cause?.toString() ?: "")

                            AppLogger.log(
                                "DB",
                                "DB INIT FAILED: ${e.message} cause=${e.cause}"
                            )
                            CrashReporter.recordNonFatal(
                                this@MainActivity,
                                "MainActivity-DB-Init",
                                e
                            )
                            CrashReporter.dbLog(
                                "DB INIT FAILED: ${e.message}"
                            )
                        }

                        if (dao == null && startupError == null) {
                            startupError =
                                "DAO is null but no exception was thrown from AppDatabase.getInstance(). Database did not open."

                            AppLogger.log("DB", startupError)
                        }

                        AppLogger.log(
                            "STARTUP",
                            "Step 4: done, daoNull=${dao == null} error=$startupError"
                        )

                        Startup(
                            dao = dao,
                            syncManager = sync,
                            preferences = preferences,
                            aiRepository = aiRepository,
                            savedCrash = savedCrash,
                            startupError = startupError
                        )
                    }
                }
            } catch (e: TimeoutCancellationException) {
                AppLogger.log(
                    "STARTUP",
                    "Startup TIMED OUT after 10s - stuck in DB / CrashReporter / SyncManager"
                )

                CrashReporter.recordNonFatal(
                    this@MainActivity,
                    "MainActivity-Startup-Timeout",
                    e
                )

                startupFailed =
                    "Startup timed out after 10s.\n\nStuck in: DB open / CrashReporter / SyncManager init.\nCheck Settings > Debug Logs, last line is STARTUP Step 1/2/3."

                null
            } catch (e: Throwable) {
                AppLogger.log(
                    "STARTUP",
                    "Startup FAILED: ${e.message}"
                )

                CrashReporter.recordNonFatal(
                    this@MainActivity,
                    "MainActivity-Startup",
                    e
                )

                startupFailed = e.toString() + "\n" +
                        (e.cause?.toString() ?: "")

                null
            }

            if (result != null) {
                startup = result
                daoForDailyVerse = result.dao
                fireDailyVerse()
            }
        }

        setContent {
            // FIXED: Single theme source = appTheme (light / sepia / dark).
            // Theme.kt already reads this same pref, so MainActivity must NOT
            // use isDarkMode anymore - it was fighting appTheme.
            val appTheme by preferences.appTheme.collectAsState(initial = "light")
            val isDark = appTheme.lowercase() == "dark"
            val isLightBars = appTheme.lowercase() != "dark"

            val current = startup
            val failed = startupFailed

            var showCrashDialog by remember { mutableStateOf(false) }
            var crashText by remember { mutableStateOf("") }

            // Single shared GoogleAuth instance for the whole app
            val googleAuth = remember { GoogleAuth(applicationContext) }

            LaunchedEffect(current?.savedCrash) {
                if (current?.savedCrash != null) {
                    crashText = current.savedCrash
                    showCrashDialog = true
                }
            }

            // EWBibleTheme reads appTheme itself - don't pass darkTheme here.
            EWBibleTheme {
                val backgroundColor = MaterialTheme.colorScheme.background

                SideEffect {
                    // Status / nav bar follow the real theme, not isDarkMode.
                    // Light = white bar + dark icons, Sepia = sepia bar + dark icons,
                    // Dark = dark bar + light icons.
                    window.statusBarColor = backgroundColor.toArgb()
                    window.navigationBarColor = backgroundColor.toArgb()
                    WindowCompat.getInsetsController(
                        window,
                        window.decorView
                    ).isAppearanceLightStatusBars = isLightBars
                    // Keep window background in sync so splash / overscroll matches theme
                    window.setBackgroundDrawableResource(android.R.color.transparent)
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    when {
                        failed != null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Startup failed.\n\n$failed",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }

                        current == null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(72.dp),
                                        color = ComposeColor(0xFF1E3A8A),
                                        strokeWidth = 7.dp
                                    )

                                    Text(
                                        text = "Preparing your Bible...",
                                        modifier = Modifier.padding(top = 24.dp),
                                        color = ComposeColor(0xFF1E3A8A),
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        current.startupError != null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Database failed to open.\n\n${current.startupError}",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }

                        current.dao != null -> {
                            val dao = current.dao

                            val homeFactory = remember(dao) {
                                HomeViewModelFactory(
                                    dao,
                                    preferences,
                                    aiRepository,
                                    current.syncManager
                                )
                            }

                            val chatFactory = remember(dao, aiRepository) {
                                ChatViewModelFactory(
                                    dao,
                                    aiRepository,
                                    current.syncManager
                                )
                            }

                            val homeViewModel: HomeViewModel = viewModel(
                                factory = homeFactory
                            )

                            val chatViewModel: ChatViewModel = viewModel(
                                factory = chatFactory
                            )

                            val bibleViewModel: BibleViewModel =
                                homeViewModel.bibleViewModel

                            val openEWViewModel: OpenEWViewModel =
                                homeViewModel.openEWViewModel

                            val deepLink = pendingDeepLink

                            LaunchedEffect(deepLink) {
                                if (deepLink != null) {
                                    try {
                                        bibleViewModel.loadChapter(
                                            deepLink.first,
                                            deepLink.second,
                                            null
                                        )

                                        AppLogger.log(
                                            "DAILY_VERSE",
                                            "Opened from notification: book=${deepLink.first} chapter=${deepLink.second}"
                                        )
                                    } catch (e: Exception) {
                                        AppLogger.log(
                                            "DAILY_VERSE",
                                            "Deep link failed: ${e.message}"
                                        )
                                    }

                                    pendingDeepLink = null
                                }
                            }

                            DisposableEffect(homeViewModel) {
                                val cm = getSystemService(
                                    Context.CONNECTIVITY_SERVICE
                                ) as ConnectivityManager

                                homeViewModel.setOnline(
                                    isCurrentlyOnline()
                                )

                                val callback =
                                    object : ConnectivityManager.NetworkCallback() {
                                        override fun onAvailable(
                                            network: Network
                                        ) {
                                            homeViewModel.setOnline(true)
                                        }

                                        override fun onLost(
                                            network: Network
                                        ) {
                                            homeViewModel.setOnline(false)
                                        }

                                        override fun onCapabilitiesChanged(
                                            network: Network,
                                            caps: NetworkCapabilities
                                        ) {
                                            homeViewModel.setOnline(
                                                caps.hasCapability(
                                                    NetworkCapabilities.NET_CAPABILITY_VALIDATED
                                                )
                                            )
                                        }

                                        override fun onUnavailable() {
                                            AppLogger.log(
                                                "NETWORK",
                                                "Network unavailable"
                                            )
                                        }
                                    }

                                val request = NetworkRequest.Builder()
                                    .addCapability(
                                        NetworkCapabilities.NET_CAPABILITY_INTERNET
                                    )
                                    .build()

                                try {
                                    cm.registerNetworkCallback(
                                        request,
                                        callback
                                    )
                                } catch (e: Throwable) {
                                    AppLogger.log(
                                        "NETWORK",
                                        "registerNetworkCallback failed: ${e.message}"
                                    )
                                }

                                onDispose {
                                    runCatching {
                                        cm.unregisterNetworkCallback(
                                            callback
                                        )
                                    }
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
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Startup failed.\n\nDAO is null and no error was reported.\nCheck Settings > Debug Logs, last STARTUP line.",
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
                                    val cm = getSystemService(
                                        Context.CLIPBOARD_SERVICE
                                    ) as ClipboardManager

                                    cm.setPrimaryClip(
                                        ClipData.newPlainText(
                                            "Crash Report",
                                            crashText
                                        )
                                    )

                                    AppLogger.log(
                                        "CRASH",
                                        "Crash report copied to clipboard"
                                    )
                                } catch (e: Throwable) {
                                    AppLogger.log(
                                        "CRASH",
                                        "Copy failed: ${e.message}"
                                    )
                                }
                            },
                            onClear = {
                                lifecycleScope.launch(Dispatchers.IO) {
                                    CrashReporter.consumeFatalAsync(
                                        this@MainActivity
                                    )
                                }

                                crashText = ""
                                showCrashDialog = false
                            },
                            onDismiss = {
                                showCrashDialog = false
                            }
                        )
                    }
                }
            }
        }
    }
}
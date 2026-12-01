package com.ewbible.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.database.AppDatabase
import com.ewbible.app.data.database.BibleDao
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.sync.SyncManager
import com.ewbible.app.ui.screens.HomeScreen
import com.ewbible.app.ui.theme.EWBibleTheme
import com.ewbible.app.ui.viewmodel.ChatViewModel
import com.ewbible.app.ui.viewmodel.HomeViewModel
import com.ewbible.app.ui.viewmodel.HomeViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        CrashReporter.breadcrumb(this, "Notification permission granted=$granted")
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun isCurrentlyOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    // Holds everything that used to block onCreate
    private data class Startup(
        val dao: BibleDao?,
        val syncManager: SyncManager?,
        val preferences: AppPreferences,
        val aiRepository: AiRepository,
        val savedCrash: String?,
        val dbError: String?
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        askNotificationPermission()
        CrashReporter.breadcrumb(this, "MainActivity.onCreate")

        val preferences = AppPreferences(applicationContext)
        val aiRepository = AiRepository()

        var startup by mutableStateOf<Startup?>(null)

        // ALL blocking work here, off main thread. UI shows Loading immediately.
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                // 1. Crash files - was ~2s on main thread, now background
                val savedCrash = CrashReporter.getLastCrashAsync(this@MainActivity)
                if (savedCrash != null) {
                    CrashReporter.breadcrumb(this@MainActivity, "App restarted after FATAL crash")
                } else if (CrashReporter.getLastNonFatalAsync(this@MainActivity) != null) {
                    CrashReporter.breadcrumb(this@MainActivity, "Non-fatal report available in Settings, no popup")
                }

                // 2. SyncManager - was FirebaseAuth on main thread (~572ms)
                val sync = try {
                    SyncManager().also { CrashReporter.breadcrumb(this@MainActivity, "SyncManager init OK") }
                } catch (e: Throwable) {
                    CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-Sync-Init", e)
                    null
                }

                // 3. DB - was Room open on main thread
                var dbError: String? = null
                var dao: BibleDao? = null
                try {
                    dao = AppDatabase.getInstance(applicationContext).bibleDao()
                    // DB file diagnostic - this is what will show in Debug Logs
                    val dbFile = applicationContext.getDatabasePath("ew_bible.db")
                    // Room name may differ - list actual db files so we see the real one
                    val dbDir = applicationContext.getDatabasePath("x").parentFile
                    val dbList = dbDir?.listFiles()?.filter { it.name.endsWith(".db") }
                        ?.joinToString(", ") { "${it.name}=${it.length() / 1024}KB" } ?: "(no db dir)"
                    CrashReporter.dbLog("dao OK, dbFiles: $dbList")
                } catch (e: Throwable) {
                    dbError = e.toString() + "\n" + (e.cause?.toString() ?: "")
                    CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-DB-Init", e)
                    CrashReporter.dbLog("DB INIT FAILED: ${e.message}")
                }
                Startup(dao, sync, preferences, aiRepository, savedCrash, dbError)
            }
            startup = result
        }

        setContent {
            val isDarkMode by preferences.isDarkMode.collectAsState(initial = null)
            val useDarkTheme = isDarkMode ?: false
            val current = startup

            var showCrashDialog by remember { mutableStateOf(false) }
            var crashText by remember { mutableStateOf("") }

            // Show popup only once startup finishes and a fatal exists
            LaunchedEffect(current?.savedCrash) {
                if (current?.savedCrash != null) {
                    crashText = current.savedCrash
                    showCrashDialog = true
                }
            }

            EWBibleTheme(darkTheme = useDarkTheme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when {
                        current == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        current.dbError != null -> Box(
                            Modifier.fillMaxSize().padding(16.dp), Alignment.Center
                        ) {
                            Text(
                                "Database failed to open.\n\n${current.dbError}\n\nTake a screenshot, or copy this from the crash report.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        current.dao != null -> {
                            val homeFactory = remember(current.dao) {
                                HomeViewModelFactory(dao = current.dao!!, preferences = preferences, syncManager = current.syncManager)
                            }
                            val chatFactory = remember(current.dao, aiRepository) {
                                object : ViewModelProvider.Factory {
                                    @Suppress("UNCHECKED_CAST")
                                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                        if (modelClass.isAssignableFrom(ChatViewModel::class.java)) {
                                            return ChatViewModel(bibleDao = current.dao!!, aiRepository = aiRepository, syncManager = current.syncManager) as T
                                        }
                                        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                                    }
                                }
                            }
                            val homeViewModel: HomeViewModel = viewModel(factory = homeFactory)
                            val chatViewModel: ChatViewModel = viewModel(factory = chatFactory)

                            DisposableEffect(homeViewModel) {
                                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                                homeViewModel.setOnline(isCurrentlyOnline())
                                val callback = object : ConnectivityManager.NetworkCallback() {
                                    override fun onAvailable(network: Network) { homeViewModel.setOnline(true) }
                                    override fun onLost(network: Network) { homeViewModel.setOnline(false) }
                                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                                        homeViewModel.setOnline(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                                    }
                                }
                                val request = NetworkRequest.Builder()
                                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                                cm.registerNetworkCallback(request, callback)
                                onDispose { runCatching { cm.unregisterNetworkCallback(callback) } }
                            }
                            HomeScreen(viewModel = homeViewModel, chatViewModel = chatViewModel)
                        }
                    }
                    if (showCrashDialog) {
                        CrashReportDialog(
                            crashText = crashText,
                            onCopy = { },
                            onClear = {
                                CrashReporter.consumeFatal(this@MainActivity)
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
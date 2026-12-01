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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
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
        AppLogger.log("MAIN", "Notification permission granted=$granted")
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun isCurrentlyOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        askNotificationPermission()

        // UI state - updated from background, never blocks UI
        var daoState by mutableStateOf<BibleDao?>(null)
        var syncState by mutableStateOf<SyncManager?>(null)
        var dbErrorState by mutableStateOf<String?>(null)
        var crashState by mutableStateOf<String?>(null)
        var initDone by mutableStateOf(false)

        // Show UI IMMEDIATELY - no blocking work before setContent
        setContent {
            val preferences = remember { AppPreferences(applicationContext) }
            val isDarkMode by preferences.isDarkMode.collectAsState(initial = null)
            val useDarkTheme = isDarkMode ?: false

            var showCrashDialog by remember { mutableStateOf(false) }
            var crashText by remember { mutableStateOf("") }

            // Once crashState arrives from background, show dialog
            LaunchedEffect(crashState) {
                if (crashState != null) {
                    crashText = crashState!!
                    showCrashDialog = true
                }
            }

            EWBibleTheme(darkTheme = useDarkTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    when {
                        dbErrorState != null -> {
                            Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) {
                                Text("Database failed to open.\n\n${dbErrorState}\n\n${AppLogger.getAll()}")
                            }
                        }
                        !initDone -> {
                            // THIS is your first Loading... - now it actually shows instantly
                            Box(Modifier.fillMaxSize(), Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(12.dp))
                                    Text("Loading...")
                                }
                            }
                        }
                        daoState != null && syncState != null -> {
                            val dao = daoState!!
                            val syncManager = syncState!!
                            val aiRepository = remember { AiRepository() }

                            val homeFactory = remember(dao) {
                                HomeViewModelFactory(dao = dao, preferences = preferences, syncManager = syncManager)
                            }
                            val chatFactory = remember(dao, aiRepository) {
                                object : ViewModelProvider.Factory {
                                    @Suppress("UNCHECKED_CAST")
                                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                        if (modelClass.isAssignableFrom(ChatViewModel::class.java)) {
                                            return ChatViewModel(bibleDao = dao, aiRepository = aiRepository, syncManager = syncManager) as T
                                        }
                                        throw IllegalArgumentException("Unknown ViewModel: ${modelClass.name}")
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
                                crashText = ""
                                showCrashDialog = false
                            },
                            onDismiss = { showCrashDialog = false }
                        )
                    }
                }
            }
        }

        // ALL blocking work here - background thread
        lifecycleScope.launch(Dispatchers.IO) {
            AppLogger.log("MAIN", "onCreate background init started")
            try {
                // 1. Crash check - was 2s on main thread
                val savedCrash = CrashReporter.getLastCrash(this@MainActivity)
                if (savedCrash != null) {
                    AppLogger.log("MAIN", "Fatal crash found from last run")
                    withContext(Dispatchers.Main) { crashState = savedCrash }
                } else if (CrashReporter.getLastNonFatal(this@MainActivity) != null) {
                    AppLogger.log("MAIN", "Non-fatal report available in Settings")
                }

                // 2. SyncManager - was FirebaseAuth on main thread
                val sync = SyncManager()
                AppLogger.log("MAIN", "SyncManager init OK")

                // 3. DB - was Room open on main thread
                val dao = try {
                    AppDatabase.getInstance(applicationContext).bibleDao()
                } catch (e: Throwable) {
                    AppLogger.log("DB", "INIT FAILED: ${e.message}")
                    withContext(Dispatchers.Main) { dbErrorState = e.toString() + "\n" + (e.cause?.toString() ?: "") }
                    CrashReporter.recordNonFatal(this@MainActivity, "MainActivity-DB-Init", e)
                    null
                }

                if (dao != null) {
                    // THE TRUTH TEST - this is what your Debug Logs will show
                    try {
                        val testVerses = dao.getVerses(1, 1) // Genesis 1
                        AppLogger.log("DB", "Genesis 1 -> ${testVerses.size} verses")
                        if (testVerses.isEmpty()) {
                            AppLogger.log("DB", "FAIL: Genesis 1 empty - DB copied but no rows, or wrong bookId mapping")
                        } else {
                            AppLogger.log("DB", "OK: Gen 1:1 = ${testVerses.firstOrNull()?.text?.take(60)}")
                        }
                    } catch (e: Throwable) {
                        AppLogger.log("DB", "getVerses(1,1) THREW: ${e.message}")
                    }
                }

                withContext(Dispatchers.Main) {
                    daoState = dao
                    syncState = sync
                    initDone = true
                }
            } catch (e: Throwable) {
                AppLogger.log("MAIN", "Init FAILED: ${e.message}")
                withContext(Dispatchers.Main) {
                    dbErrorState = e.toString()
                    initDone = true
                }
            }
        }
    }
}
package com.naghambest.hd.video.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.naghambest.hd.video.VideoViewModel

class VideoActivity : ComponentActivity() {
    private lateinit var viewModel: VideoViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(5, 7, 12)
        window.navigationBarColor = android.graphics.Color.rgb(5, 7, 12)
        viewModel = ViewModelProvider(this)[VideoViewModel::class.java]
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFE3C27A), secondary = Color(0xFF98783A),
                background = Color(0xFF05070C), surface = Color(0xFF0D1320)
            )) {
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { result ->
                    if (result.values.any { it }) viewModel.scanLibrary()
                }
                LaunchedEffect(Unit) {
                    val hasFullVideoAccess = Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(
                            this@VideoActivity, Manifest.permission.READ_MEDIA_VIDEO
                        ) == PackageManager.PERMISSION_GRANTED
                    val hasSelectedVideoAccess = Build.VERSION.SDK_INT >= 34 &&
                        ContextCompat.checkSelfPermission(
                            this@VideoActivity, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
                        ) == PackageManager.PERMISSION_GRANTED
                    when {
                        hasFullVideoAccess || hasSelectedVideoAccess -> viewModel.scanLibrary()
                        Build.VERSION.SDK_INT >= 34 -> permissionLauncher.launch(arrayOf(
                            Manifest.permission.READ_MEDIA_VIDEO,
                            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
                        ))
                        Build.VERSION.SDK_INT >= 33 -> permissionLauncher.launch(arrayOf(Manifest.permission.READ_MEDIA_VIDEO))
                        ContextCompat.checkSelfPermission(
                            this@VideoActivity, Manifest.permission.READ_EXTERNAL_STORAGE
                        ) == PackageManager.PERMISSION_GRANTED -> viewModel.scanLibrary()
                        else -> permissionLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
                    }
                }
                VideoLibraryApp(viewModel = viewModel, onBackToMusic = { finish() })
            }
        }
        intent?.data?.let { uri ->
            if (intent.type?.startsWith("video/") == true) {
                lifecycleScope.launch { viewModel.importUris(listOf(uri)) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.type?.startsWith("video/") == true) intent.data?.let { viewModel.importUris(listOf(it)) }
    }

    override fun onPause() {
        if (::viewModel.isInitialized) viewModel.onHostBackground()
        super.onPause()
    }
}

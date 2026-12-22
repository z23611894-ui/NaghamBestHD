package com.naghambest.hd.video.ui

import android.Manifest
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
import com.naghambest.hd.video.VideoViewModel

class VideoActivity : ComponentActivity() {
    private lateinit var viewModel: VideoViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            window.statusBarColor = android.graphics.Color.rgb(5, 7, 12)
            window.navigationBarColor = android.graphics.Color.rgb(5, 7, 12)
            viewModel = ViewModelProvider(this)[VideoViewModel::class.java]

            intent?.data?.let { uri ->
                viewModel.playExternalVideo(uri)
            }
        }.onFailure {
            // Safe fallback if initialization encounters any exception
        }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFE3C27A), secondary = Color(0xFF98783A),
                background = Color(0xFF05070C), surface = Color(0xFF0D1320)
            )) {
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { _ ->
                    runCatching {
                        val fullAccess = if (Build.VERSION.SDK_INT >= 33) {
                            ContextCompat.checkSelfPermission(this@VideoActivity, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
                        } else {
                            ContextCompat.checkSelfPermission(this@VideoActivity, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                        }
                        if (fullAccess) viewModel.scanLibrary(force = true) else viewModel.reportMissingVideoPermission()
                    }
                }
                LaunchedEffect(Unit) {
                    runCatching {
                        val hasFullVideoAccess = if (Build.VERSION.SDK_INT >= 33) {
                            ContextCompat.checkSelfPermission(
                                this@VideoActivity, Manifest.permission.READ_MEDIA_VIDEO
                            ) == PackageManager.PERMISSION_GRANTED
                        } else {
                            ContextCompat.checkSelfPermission(
                                this@VideoActivity, Manifest.permission.READ_EXTERNAL_STORAGE
                            ) == PackageManager.PERMISSION_GRANTED
                        }
                        when {
                            hasFullVideoAccess -> viewModel.scanLibrary()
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
                }
                VideoLibraryApp(viewModel = viewModel, onBackToMusic = { finish() })
            }
        }
    }

    override fun onPause() {
        runCatching {
            if (::viewModel.isInitialized) viewModel.onHostBackground()
        }
        super.onPause()
    }
}

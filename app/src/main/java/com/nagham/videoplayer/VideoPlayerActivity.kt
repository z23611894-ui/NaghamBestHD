package com.nagham.videoplayer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.nagham.videoplayer.ui.VideoApp
import com.nagham.theme.NaghamPalette
import androidx.compose.material3.lightColorScheme

class VideoPlayerActivity : ComponentActivity() {
    private lateinit var viewModel: VideoViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = ViewModelProvider(this)[VideoViewModel::class.java]
        setContent {
            val scheme = if (NaghamPalette.mode == "light") {
                lightColorScheme(
                    primary = NaghamPalette.accent,
                    onPrimary = Color.White,
                    secondary = NaghamPalette.accentAlt,
                    onSecondary = Color.White,
                    background = NaghamPalette.background,
                    surface = NaghamPalette.surface,
                    surfaceVariant = NaghamPalette.card,
                    onSurface = NaghamPalette.text,
                    onSurfaceVariant = NaghamPalette.muted
                )
            } else {
                darkColorScheme(
                    primary = NaghamPalette.accent,
                    onPrimary = NaghamPalette.background,
                    secondary = NaghamPalette.accentAlt,
                    onSecondary = NaghamPalette.background,
                    background = NaghamPalette.background,
                    surface = NaghamPalette.surface,
                    surfaceVariant = NaghamPalette.card,
                    onSurface = NaghamPalette.text,
                    onSurfaceVariant = NaghamPalette.muted
                )
            }
            MaterialTheme(colorScheme = scheme) {
                val appDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides androidx.compose.ui.unit.Density(
                        appDensity.density,
                        fontScale = appDensity.fontScale
                    ),
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    LocalOverscrollFactory provides null
                ) {
                    VideoApp(viewModel)
                }
            }
        }
        requestVideoAccess()
        handleIncomingVideo(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingVideo(intent)
    }

    override fun onStop() {
        if (::viewModel.isInitialized) viewModel.onHostBackground()
        super.onStop()
    }

    private fun handleIncomingVideo(intent: android.content.Intent?) {
        if (intent?.action == android.content.Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                runCatching { contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                viewModel.importAndPlay(uri)
            }
        }
    }

    private fun requestVideoAccess() {
        val permissions = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val hasFull = ContextCompat.checkSelfPermission(this, permissions[0]) == PackageManager.PERMISSION_GRANTED
        val hasSelected = Build.VERSION.SDK_INT >= 34 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        if (hasFull || hasSelected) {
            viewModel.scanLibrary()
            requestNotificationAccess()
            return
        }
        permissionLauncher.launch(permissions)
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (results.values.any { it }) viewModel.scanLibrary(force = true)
        requestNotificationAccess()
    }

    private fun requestNotificationAccess() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
}

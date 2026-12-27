package com.naghambest.hd

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember

class MainActivity : ComponentActivity() {
    private lateinit var viewModel: NaghamViewModel
    private var lastAudioPermissionGranted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(3, 4, 7)
        window.navigationBarColor = android.graphics.Color.rgb(3, 4, 7)
        viewModel = ViewModelProvider(this)[NaghamViewModel::class.java]
        handleAudioIntent(intent)

        setContent {
            NaghamTheme {
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { _ ->
                    val audioPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
                    val granted = ContextCompat.checkSelfPermission(this@MainActivity, audioPermission) == PackageManager.PERMISSION_GRANTED
                    lastAudioPermissionGranted = granted
                    if (granted) viewModel.scanLibrary()
                }
                LaunchedEffect(Unit) {
                    val permissions = buildList {
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.READ_MEDIA_AUDIO)
                        else add(Manifest.permission.READ_EXTERNAL_STORAGE)
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    val missing = permissions.filter {
                        ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED
                    }
                    val asked = getSharedPreferences("nagham_permissions", MODE_PRIVATE).getBoolean("asked_once", false)
                    if (missing.isNotEmpty() && !asked) {
                        getSharedPreferences("nagham_permissions", MODE_PRIVATE).edit().putBoolean("asked_once", true).apply()
                        permissionLauncher.launch(missing.toTypedArray())
                    }
                }
                NaghamApp(viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAudioIntent(intent)
    }

    private fun handleAudioIntent(source: Intent?) {
        if (source?.action == Intent.ACTION_VIEW) {
            source.data?.let(viewModel::openAudio)
        } else if (source?.getBooleanExtra("nagham_open_player", false) == true || source?.getStringExtra("nagham_destination") == "player") {
            viewModel.openPlayerFromNotification()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::viewModel.isInitialized) return
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        val granted = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        if (granted && !lastAudioPermissionGranted) viewModel.scanLibrary()
        lastAudioPermissionGranted = granted
    }
}

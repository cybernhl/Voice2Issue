package com.cybernhl.voice2issue

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {

    private var appViewModel: AppViewModel? = null
    private var pendingAppend: Boolean = false

    // 權限核准後直接開始聽寫，使用者不用再按第二次
    private val requestMicPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) appViewModel?.toggleListening(pendingAppend)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            val vm: AppViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AppViewModel(
                        tokenStorage = AndroidTokenStorage(applicationContext),
                        asrEngine = TinyAsrEngine(applicationContext),
                        queueManager = createPersistentOfflineQueue(applicationContext)
                    ) as T
                }
            })
            appViewModel = vm
            App(vm, onToggleListening = { append ->
                val listening = vm.uiState.value.asrState is AsrState.Listening
                val granted = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                // 麥克風權限按聽寫時才要，啟動不跳；停止聽寫不需要權限
                if (listening || granted) vm.toggleListening(append)
                else { pendingAppend = append; requestMicPermission.launch(Manifest.permission.RECORD_AUDIO) }
            })
        }
    }
}

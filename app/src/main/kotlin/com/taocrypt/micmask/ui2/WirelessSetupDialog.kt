package com.taocrypt.micmask.ui2

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.inject.WirelessPairReceiver
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun WirelessSetupDialog(vm: MainViewModel) {
    val context = LocalContext.current
    fun openSettings() {
        if (!WirelessPairReceiver.show(context)) {
            vm.toast(tr("请允许 MicMask 发送通知，以便在系统配对窗口打开时输入配对码。"))
            return
        }
        val settings = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        runCatching { context.startActivity(settings) }
            .onSuccess { vm.showWirelessPairing(false) }
            .onFailure { vm.toast(tr("请在系统设置中开启开发者选项。")) }
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openSettings()
        else vm.toast(tr("请允许 MicMask 发送通知，以便在系统配对窗口打开时输入配对码。"))
    }
    WindowDialog(show = true, title = tr("设置实时变声"), onDismissRequest = { vm.showWirelessPairing(false) }) {
        Column {
            Text(tr("连接 Wi-Fi，在开发者选项开启「无线调试」，再选择「使用配对码配对设备」。保持系统配对窗口打开，从顶部展开 MicMask 通知并输入六位配对码。配对成功后返回 MicMask。"), fontSize = 14.sp)
            TextButton(tr("打开开发者选项"), onClick = {
                if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else openSettings()
            }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), colors = ButtonDefaults.textButtonColorsPrimary())
            TextButton(tr("取消"), onClick = { vm.showWirelessPairing(false) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
}

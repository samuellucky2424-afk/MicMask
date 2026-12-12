package com.taocrypt.micmask.inject

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.taocrypt.micmask.I18n
import com.taocrypt.micmask.L
import com.taocrypt.micmask.MainActivity
import com.taocrypt.micmask.R
import com.taocrypt.micmask.tr
import java.util.concurrent.atomic.AtomicBoolean

/** Captures the code while Android's pairing window stays open behind the notification shade. */
class WirelessPairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PAIR || !WirelessAdb.supported) return
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CODE)?.trim()?.toString() ?: return
        if (code.length != 6 || code.any { it !in '0'..'9' }) {
            show(context, tr("请输入系统显示的六位配对码。"))
            return
        }
        if (!pairing.compareAndSet(false, true)) return
        val pending = goAsync()
        Thread({
            try {
                show(context, tr("正在配对…"), acceptCode = false)
                WirelessAdb.pair(context, code)
                show(context, tr("配对成功。返回 MicMask，选择一种变声并点「开始」。"), acceptCode = false)
                L.i("MicMask Wireless debugging paired")
            } catch (e: Exception) {
                L.w("MicMask Wireless debugging pairing failed: ${e.javaClass.simpleName}")
                show(context, tr("配对失败。保持系统配对窗口打开，获取新的配对码再试。"))
            } finally {
                pairing.set(false)
                pending.finish()
            }
        }, "micmask-wireless-pair").start()
    }

    companion object {
        private const val CHANNEL = "micmask_wireless_pairing"
        private const val NOTIFICATION = 44
        private const val PAIR = "com.taocrypt.micmask.WIRELESS_PAIR"
        private const val CODE = "pairing_code"
        private val pairing = AtomicBoolean()

        fun show(context: Context): Boolean = show(context, tr("打开系统配对码窗口，然后展开这条通知输入配对码。"))

        private fun show(context: Context, message: String, acceptCode: Boolean = true): Boolean {
            I18n.init(context)
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("无线调试配对"), NotificationManager.IMPORTANCE_DEFAULT))
            if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) return false
            val open = PendingIntent.getActivity(context, NOTIFICATION,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(tr("MicMask 无线调试配对"))
                .setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(5 * 60_000L)
                .setAutoCancel(true)
            if (acceptCode) {
                val reply = PendingIntent.getBroadcast(context, NOTIFICATION,
                    Intent(context, WirelessPairReceiver::class.java).setAction(PAIR),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                val action = Notification.Action.Builder(null, tr("输入配对码"), reply)
                    .addRemoteInput(RemoteInput.Builder(CODE).setLabel(tr("六位配对码")).build())
                    .setAllowGeneratedReplies(false)
                if (Build.VERSION.SDK_INT >= 28) action.setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                notification.addAction(action.build())
            }
            manager.notify(NOTIFICATION, notification.build())
            return true
        }
    }
}

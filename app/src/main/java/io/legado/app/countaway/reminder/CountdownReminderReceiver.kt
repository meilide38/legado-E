package io.legado.app.countaway.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import io.legado.app.R
import io.legado.app.countaway.ui.CountdownActivity

class CountdownReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_FIRE) {
            val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
            val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
            val id = intent.getStringExtra(EXTRA_ID).orEmpty()
            if (title.isNotEmpty()) notify(context, id, title, text)
        }
        // 开机、时区变化、应用更新、闹钟触发后都重新排程
        CountdownReminder.rescheduleAll(context)
    }

    private fun notify(context: Context, id: String, title: String, text: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "倒数日提醒", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, CountdownActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_timer_black_24dp)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(id.hashCode(), notification) }
    }

    companion object {
        const val ACTION_FIRE = "io.legado.app.countaway.REMINDER_FIRE"
        const val EXTRA_ID = "id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        private const val CHANNEL_ID = "countdown_reminder"
    }
}

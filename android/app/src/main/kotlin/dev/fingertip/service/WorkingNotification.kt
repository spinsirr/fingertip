package dev.fingertip.service

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.fingertip.R
import dev.fingertip.data.AgentState
import dev.fingertip.data.PhoneControl
import dev.fingertip.ui.Labels
import dev.fingertip.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class WorkingNotification(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)
    private val labels = Labels(context)

    fun start(scope: CoroutineScope) {
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.working_channel))
                .setDescription(context.getString(R.string.working_channel_description))
                .setSound(null, null)
                .setVibrationEnabled(false)
                .setShowBadge(false)
                .build(),
        )
        scope.launch {
            AgentState.control.working.collect { working ->
                if (working == null) manager.cancel(ID) else show(working)
            }
        }
    }

    private fun show(working: PhoneControl.Working) {
        val action = working.action
        // The user said no to notifications, or has not answered yet: the app works the same without them.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val pause = PendingIntent.getBroadcast(
            context, 0, Intent(context, PauseReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val title = context.getString(R.string.working_title, labels.agent(action.agent))
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_fingertip)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.working_text, action.description, labels.app(action.app)))
            .setWhen(action.atMillis)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.working_pause), pause)
            .addAction(0, context.getString(R.string.working_open), open)
            // Keep app names and action metadata off the public lock screen.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_fingertip)
                    .setContentTitle(title)
                    .build(),
            )
            .setTimeoutAfter(working.expiresAt?.let { (it - SystemClock.elapsedRealtime()).coerceAtLeast(1L) } ?: 0L)
            .build()
        manager.notify(ID, notification)
    }

    private companion object {
        private const val CHANNEL = "working"
        private const val ID = 1
    }
}

/** The Pause button of [WorkingNotification]: the same flag as Pause in the app and the tile. */
class PauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AgentState.setPaused(true)
    }
}

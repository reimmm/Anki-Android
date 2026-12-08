// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ichi2.anki.NotificationChannel
import com.ichi2.anki.R
import com.ichi2.anki.setupNotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Fires X minutes after the user's last review. Checks the target deck's remaining due cards
 * and posts a tap-to-study notification only when cards remain and AnkiDroid is not in the foreground.
 */
class StudyNudgeReminderReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != ACTION_IDLE_REMINDER) return
        val appCtx = context.applicationContext
        val settings = StudyNudgeManager.getSettings(appCtx)
        if (!settings.reminderEnabled) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (KioskControllerUnlockManager.isAnkiInForeground()) {
                    StudyNudgeManager.scheduleIdleReminder(appCtx)
                    return@launch
                }

                val status = StudyNudgeManager.resolveTargetDeckStatus(appCtx)
                if (status != null && status.dueCount > 0) {
                    postReminderNotification(appCtx, status)
                } else {
                    Timber.d("Study nudge reminder skipped: target deck has 0 due cards")
                }
                StudyNudgeManager.scheduleIdleReminder(appCtx)
            } catch (e: Exception) {
                Timber.w(e, "Failed while processing study nudge idle reminder")
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postReminderNotification(
        context: Context,
        status: StudyNudgeManager.TargetDeckStatus,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted =
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            if (!granted) {
                Timber.w("Skipping study nudge reminder notification: POST_NOTIFICATIONS not granted")
                return
            }
        }
        setupNotificationChannels(context)
        val launchIntent =
            StudyNudgeOverlayActivity.createIntent(
                context = context,
                deckId = status.deckId,
                fromReminder = true,
            )
        val contentPendingIntent =
            PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val notification =
            NotificationCompat
                .Builder(context, NotificationChannel.STUDY_NUDGE.id)
                .setSmallIcon(R.drawable.ic_star_notify)
                .setContentTitle(context.getString(R.string.study_nudge_reminder_notification_title))
                .setContentText(
                    context.getString(
                        R.string.study_nudge_reminder_notification_text,
                        status.deckName,
                        status.dueCount,
                    ),
                ).setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(contentPendingIntent)
                .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }.onFailure { e ->
            Timber.w(e, "Failed to display study nudge reminder notification")
        }
    }

    companion object {
        const val ACTION_IDLE_REMINDER = "com.ichi2.anki.kiosk.ACTION_STUDY_NUDGE_IDLE_REMINDER"
        private const val NOTIFICATION_ID = 29489
    }
}

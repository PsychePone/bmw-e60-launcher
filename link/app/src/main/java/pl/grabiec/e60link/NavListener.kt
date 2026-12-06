package pl.grabiec.e60link

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/** Powiadomienie nawigacji Map Google → [NavTracker]; dostęp do sesji multimediów → [MediaTracker]. */
class NavListener : NotificationListenerService() {
    private var navKey: String? = null

    override fun onListenerConnected() {
        Link.init(this)
        if (InCar.bt(this)) LinkService.start(this)   // poza autem usługa śpi (bateria)
        MediaTracker.attach(this)
        try { activeNotifications?.forEach { onNotificationPosted(it) } } catch (e: Exception) { Log.w(TAG, "$e") }
    }

    override fun onListenerDisconnected() { MediaTracker.detach() }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!isNav(sbn)) return
        navKey = sbn.key
        val x = sbn.notification.extras
        NavTracker.onNav(
            x.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            x.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            x.getInt(Notification.EXTRA_PROGRESS_MAX, 0),
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.key == navKey || isNav(sbn)) { navKey = null; NavTracker.onNavEnded() }
    }

    private fun isNav(sbn: StatusBarNotification) =
        sbn.packageName == MAPS && sbn.notification.category == Notification.CATEGORY_NAVIGATION

    companion object {
        const val MAPS = "com.google.android.apps.maps"
        private const val TAG = "E60LinkNav"
    }
}

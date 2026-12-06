package com.my.island;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

public class Listener extends NotificationListenerService {
    @Override public void onNotificationPosted(StatusBarNotification n) {
        Notification x = n.getNotification();
        if (n.isOngoing() || (x.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        CharSequence title = x.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence body = x.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (title != null && IslandService.instance != null)
            IslandService.instance.show(title + (body == null ? "" : "\n" + body), x.contentIntent);
    }
}

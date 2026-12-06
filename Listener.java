package com.my.island;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

public class Listener extends NotificationListenerService {
    @Override public void onNotificationPosted(StatusBarNotification n) {
        IslandService island = IslandService.instance;
        if (island == null) return;
        Notification x = n.getNotification();
        CharSequence title = x.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence body = x.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (Notification.CATEGORY_CALL.equals(x.category)) {
            island.call(n.getKey(), title == null ? "Call" : title.toString(),
                    body == null ? "" : body.toString(), x.actions, x.contentIntent);
            return;
        }
        if (n.isOngoing() || (x.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        if (x.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return;
        if (title != null)
            island.show(title + (body == null ? "" : "\n" + body), x.contentIntent, x.actions);
    }

    @Override public void onNotificationRemoved(StatusBarNotification n) {
        if (IslandService.instance != null) IslandService.instance.callRemoved(n.getKey());
    }
}

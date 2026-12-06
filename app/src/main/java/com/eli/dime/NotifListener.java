package com.eli.dime;

import android.app.Notification;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

/** Da acceso de lectura a las notificaciones activas, si el usuario lo concede. */
public class NotifListener extends NotificationListenerService {
    private static volatile NotifListener instance;

    @Override
    public void onListenerConnected() {
        instance = this;
    }

    @Override
    public void onListenerDisconnected() {
        instance = null;
    }

    static boolean enabled(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(c.getPackageName() + "/");
    }

    /** Descarta todas las notificaciones descartables; false si el servicio no está conectado. */
    static boolean clearAll() {
        NotifListener me = instance;
        if (me == null) return false;
        try {
            me.cancelAllNotifications();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Cantidad de notificaciones visibles, o -1 si el servicio no está conectado. */
    static int count() {
        NotifListener me = instance;
        if (me == null) return -1;
        int n = 0;
        try {
            StatusBarNotification[] list = me.getActiveNotifications();
            if (list != null) {
                for (StatusBarNotification sbn : list) {
                    Notification x = sbn.getNotification();
                    if (x == null || sbn.isOngoing()) continue;
                    if ((x.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                    n++;
                }
            }
        } catch (Exception ignored) {
        }
        return n;
    }

    /** Notificaciones visibles, o null si el servicio no está conectado. */
    static JSONArray snapshot() {
        NotifListener me = instance;
        if (me == null) return null;
        JSONArray out = new JSONArray();
        try {
            StatusBarNotification[] list = me.getActiveNotifications();
            if (list == null) return out;
            PackageManager pm = me.getPackageManager();
            for (StatusBarNotification sbn : list) {
                if (out.length() >= 25) break;
                Notification n = sbn.getNotification();
                if (n == null || sbn.isOngoing()) continue;
                if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                Bundle x = n.extras;
                String title = str(x.getCharSequence(Notification.EXTRA_TITLE));
                String text = str(x.getCharSequence(Notification.EXTRA_BIG_TEXT));
                if (text.isEmpty()) text = str(x.getCharSequence(Notification.EXTRA_TEXT));
                if (title.isEmpty() && text.isEmpty()) continue;
                String app;
                try {
                    app = pm.getApplicationLabel(pm.getApplicationInfo(sbn.getPackageName(), 0)).toString();
                } catch (Exception e) {
                    app = sbn.getPackageName();
                }
                JSONObject o = new JSONObject();
                o.put("app", app);
                o.put("titulo", title);
                o.put("texto", text.length() > 300 ? text.substring(0, 300) + "…" : text);
                o.put("hace_min", Math.max(0, (System.currentTimeMillis() - sbn.getPostTime()) / 60000));
                out.put(o);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String str(CharSequence c) {
        return c == null ? "" : c.toString().trim();
    }
}

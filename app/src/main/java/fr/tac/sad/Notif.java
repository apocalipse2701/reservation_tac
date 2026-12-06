package fr.tac.sad;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;

/** Notifications compatibles Android 6 et 7 (pas de « canaux » avant Android 8). */
final class Notif {
    private Notif() {
    }

    /** Crée le canal si besoin (Android 8+) et renvoie le constructeur de notification. */
    @SuppressWarnings("deprecation")
    static Notification.Builder builder(Context c, String id, String name, int importance) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(id) == null) nm.createNotificationChannel(new NotificationChannel(id, name, importance));
            return new Notification.Builder(c, id);
        }
        Notification.Builder b = new Notification.Builder(c);
        boolean high = importance >= NotificationManager.IMPORTANCE_HIGH;
        b.setPriority(high ? Notification.PRIORITY_HIGH : Notification.PRIORITY_DEFAULT);
        b.setDefaults(Notification.DEFAULT_ALL);
        return b;
    }
}

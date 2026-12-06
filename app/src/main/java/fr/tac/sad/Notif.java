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

    /** Tâche déjà programmée ? (getPendingJob n'existe qu'à partir d'Android 7) */
    static boolean pending(android.app.job.JobScheduler js, int id) {
        if (Build.VERSION.SDK_INT >= 24) return js.getPendingJob(id) != null;
        for (android.app.job.JobInfo j : js.getAllPendingJobs()) if (j.getId() == id) return true;
        return false;
    }

    /** Points de code d'un texte (String.codePoints n'existe qu'à partir d'Android 7). */
    static int[] cps(String s) {
        int[] out = new int[s.codePointCount(0, s.length())];
        for (int i = 0, k = 0; i < s.length(); k++) {
            int cp = s.codePointAt(i);
            out[k] = cp;
            i += Character.charCount(cp);
        }
        return out;
    }

    /** HTML → texte brut, toutes versions d'Android. */
    @SuppressWarnings("deprecation")
    static String html(String h) {
        return (Build.VERSION.SDK_INT >= 24 ? android.text.Html.fromHtml(h, android.text.Html.FROM_HTML_MODE_COMPACT) : android.text.Html.fromHtml(h)).toString();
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

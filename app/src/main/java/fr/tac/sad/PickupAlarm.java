package fr.tac.sad;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.Iterator;
import java.util.Locale;

/**
 * Réveil avant d'aller chercher les enfants : pour chaque jour du covoiturage pris par ce téléphone,
 * une alarme sonne N minutes avant l'heure de sortie (30 par défaut).
 * Recalculé à chaque lecture / enregistrement du covoiturage, et au redémarrage du téléphone.
 */
final class PickupAlarm {
    private PickupAlarm() {
    }

    static final String CANAL = "reveil_covoit";
    private static final String PREFS = "tac_sad";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean on(Context c) {
        return !"false".equals(prefs(c).getString("alarm_on", null));
    }

    static int minutes(Context c) {
        try {
            return Math.max(5, Math.min(180, Integer.parseInt(prefs(c).getString("alarm_min", "30"))));
        } catch (Exception e) {
            return 30;
        }
    }

    /** Recalcule les réveils à partir du dernier état connu du covoiturage. */
    static void syncFromCache(Context c) {
        String json = prefs(c).getString("carpool_cache", null);
        if (json != null) sync(c, json);
    }

    /** Recalcule les réveils ; renvoie le prochain (ms) ou 0. */
    static synchronized long sync(Context c, String json) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        JSONObject old;
        try {
            old = new JSONObject(prefs(c).getString("alarms", "{}"));
        } catch (Exception e) {
            old = new JSONObject();
        }
        JSONObject now = new JSONObject();
        long next = 0;
        try {
            JSONObject me = Carpool.secret(c);
            String myId = me == null ? "" : me.optString("id");
            if (on(c) && !myId.isEmpty()) {
                JSONObject d = new JSONObject(json);
                String kids = Perso.covKids(c);
                Calendar cal = Calendar.getInstance();
                for (int i = 0; i < 15; i++, cal.add(Calendar.DAY_OF_MONTH, 1)) {
                    int dow = cal.get(Calendar.DAY_OF_WEEK);
                    if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) continue;
                    String k = key(cal);
                    JSONObject day = d.optJSONObject("days") == null ? null : d.optJSONObject("days").optJSONObject(k);
                    if (day == null || day.optBoolean("off") || !myId.equals(day.optString("qui"))) continue;
                    String h = hour(c, d, day, k, cal);
                    if (h == null || !h.matches("\\d{1,2}:\\d{2}")) continue;
                    Calendar t = (Calendar) cal.clone();
                    t.set(Calendar.HOUR_OF_DAY, Integer.parseInt(h.split(":")[0]));
                    t.set(Calendar.MINUTE, Integer.parseInt(h.split(":")[1]));
                    t.set(Calendar.SECOND, 0);
                    t.set(Calendar.MILLISECOND, 0);
                    t.add(Calendar.MINUTE, -minutes(c));
                    if (t.getTimeInMillis() <= System.currentTimeMillis()) continue;
                    schedule(c, am, k, t.getTimeInMillis(), h, kids);
                    now.put(k, t.getTimeInMillis());
                    if (next == 0 || t.getTimeInMillis() < next) next = t.getTimeInMillis();
                }
            }
        } catch (Exception ignored) {
        }
        for (Iterator<String> it = old.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!now.has(k)) am.cancel(pending(c, k, null, null, 0));
        }
        prefs(c).edit().putString("alarms", now.toString()).apply();
        return next;
    }

    /** Heure de sortie du jour (même règle que l'écran Covoiturage) ; null si pas d'école. */
    static String hour(Context c, JSONObject d, JSONObject day, String k, Calendar cal) {
        String h = day.optString("heure", "");
        if (!h.isEmpty()) return h;
        JSONObject edt = d.optJSONObject("edt");
        int dow = cal.get(Calendar.DAY_OF_WEEK);
        if (edt != null) {
            if (edt.optBoolean("vac", true) && Holidays.noSchool(c, k)) return null;
            return Carpool.edtHour(edt, cal, dow - 1);
        }
        JSONObject defs = d.optJSONObject("defaults");
        return defs == null ? null : defs.optString(String.valueOf(dow - 1), "");
    }

    private static PendingIntent pending(Context c, String day, String hour, String kids, long at) {
        Intent i = new Intent(c, Receiver.class).setAction("fr.tac.sad.REVEIL." + day).putExtra("day", day);
        if (hour != null) i.putExtra("hour", hour).putExtra("kids", kids).putExtra("at", at);
        return PendingIntent.getBroadcast(c, Integer.parseInt(day.replace("-", "").substring(2)), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void schedule(Context c, AlarmManager am, String day, long at, String hour, String kids) {
        PendingIntent pi = pending(c, day, hour, kids, at);
        boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        if (exact) {
            PendingIntent show = PendingIntent.getActivity(c, 7, new Intent(c, MainActivity.class).setData(Uri.parse("app://covoit")),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), pi);
        } else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    /** Réveil d'essai dans 10 secondes. */
    static void test(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Calendar t = Calendar.getInstance();
        t.add(Calendar.MINUTE, minutes(c));
        String h = String.format(Locale.FRANCE, "%02d:%02d", t.get(Calendar.HOUR_OF_DAY), t.get(Calendar.MINUTE));
        Intent i = new Intent(c, Receiver.class).setAction("fr.tac.sad.REVEIL.TEST").putExtra("day", "test").putExtra("hour", h).putExtra("kids", Perso.covKids(c));
        PendingIntent pi = PendingIntent.getBroadcast(c, 99, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long at = System.currentTimeMillis() + 10_000;
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    static String key(Calendar c) {
        return String.format(Locale.FRANCE, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    static void channel(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CANAL) != null) return;
        NotificationChannel ch = new NotificationChannel(CANAL, "Réveil covoiturage", NotificationManager.IMPORTANCE_HIGH);
        Uri snd = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (snd == null) snd = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        ch.setSound(snd, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        ch.enableVibration(true);
        ch.setVibrationPattern(new long[]{0, 800, 400, 800, 400, 800});
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        ch.setBypassDnd(true);
        nm.createNotificationChannel(ch);
    }

    static final int NOTIF_ID = 4242;

    /** Le réveil sonne. */
    public static class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent in) {
            String day = in.getStringExtra("day"), hour = in.getStringExtra("hour"), kids = in.getStringExtra("kids");
            if (day == null || hour == null) return;
            if (!"test".equals(day)) {   // toujours d'actualité ? (le jour a pu changer de main entre-temps)
                try {
                    JSONObject d = new JSONObject(prefs(c).getString("carpool_cache", "{}"));
                    JSONObject me = Carpool.secret(c);
                    JSONObject x = d.optJSONObject("days") == null ? null : d.optJSONObject("days").optJSONObject(day);
                    if (!on(c) || me == null || x == null || x.optBoolean("off") || !me.optString("id").equals(x.optString("qui"))) return;
                } catch (Exception ignored) {
                }
            }
            String who = kids == null || kids.isEmpty() ? "les enfants" : kids;
            String h = hour.replace(":", "h");
            channel(c);
            Intent full = new Intent(c, RingActivity.class).putExtra("hour", h).putExtra("kids", who).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent fpi = PendingIntent.getActivity(c, 8, full, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Intent stop = new Intent(c, StopReceiver.class);
            PendingIntent spi = PendingIntent.getBroadcast(c, 9, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(c, CANAL)
                    .setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle("⏰ Bientôt l'heure d'aller chercher " + who)
                    .setContentText("Sortie du collège à " + h + ("test".equals(day) ? " (essai)" : ""))
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setFullScreenIntent(fpi, true)
                    .setContentIntent(fpi)
                    .setAutoCancel(true)
                    .setTimeoutAfter(5 * 60_000)
                    .addAction(new Notification.Action.Builder(null, "Arrêter", spi).build())
                    .build();
            n.flags |= Notification.FLAG_INSISTENT;   // la sonnerie se répète jusqu'à l'arrêt
            try {
                ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIF_ID, n);
            } catch (SecurityException ignored) {
            }
        }
    }

    public static class StopReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent in) {
            ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(NOTIF_ID);
        }
    }

    /** Après un redémarrage, les réveils sont à reprogrammer. */
    public static class BootReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent in) {
            if (Intent.ACTION_BOOT_COMPLETED.equals(in.getAction()) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(in.getAction())) {
                try {
                    syncFromCache(c);
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** Écran plein du réveil (aussi par-dessus l'écran verrouillé). */
    public static class RingActivity extends Activity {
        @Override
        protected void onCreate(Bundle b) {
            super.onCreate(b);
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            } else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
            float dp = getResources().getDisplayMetrics().density;
            LinearLayout l = new LinearLayout(this);
            l.setOrientation(LinearLayout.VERTICAL);
            l.setGravity(Gravity.CENTER);
            l.setPadding((int) (24 * dp), 0, (int) (24 * dp), 0);
            l.setBackgroundColor(Color.parseColor("#C2185B"));
            TextView t = new TextView(this);
            t.setText("⏰\n\nBientôt l'heure d'aller chercher\n" + getIntent().getStringExtra("kids") + "\n\nSortie à " + getIntent().getStringExtra("hour"));
            t.setTextColor(Color.WHITE);
            t.setTextSize(24);
            t.setGravity(Gravity.CENTER);
            l.addView(t);
            Button stop = new Button(this);
            stop.setText("Arrêter le réveil");
            stop.setTextSize(18);
            stop.setOnClickListener(v -> {
                ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(NOTIF_ID);
                finish();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, (int) (64 * dp));
            lp.topMargin = (int) (40 * dp);
            l.addView(stop, lp);
            setContentView(l);
        }
    }
}

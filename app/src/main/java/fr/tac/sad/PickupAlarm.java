package fr.tac.sad;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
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

    /** Deux réveils : n°0 (30 min avant, normal) et n°1 (10 min avant, fort). */
    static final String[] P = {"alarm", "alarm2"};
    static final int[] DEF_MIN = {30, 10};
    static final String[] DEF_LVL = {"normal", "fort"};

    static boolean on(Context c) {
        return on(c, 0) || on(c, 1);
    }

    static boolean on(Context c, int n) {
        String v = prefs(c).getString(P[n] + "_on", null);
        return v == null ? true : "true".equals(v);
    }

    static int minutes(Context c) {
        return minutes(c, 0);
    }

    static int minutes(Context c, int n) {
        try {
            return Math.max(1, Math.min(180, Integer.parseInt(prefs(c).getString(P[n] + "_min", String.valueOf(DEF_MIN[n])))));
        } catch (Exception e) {
            return DEF_MIN[n];
        }
    }

    /** Puissance : doux (une notification), normal (sonnerie d'alarme répétée), fort (idem, volume d'alarme au maximum). */
    static String level(Context c, int n) {
        String v = prefs(c).getString(P[n] + "_lvl", DEF_LVL[n]);
        return "doux".equals(v) || "fort".equals(v) ? v : "normal";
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
            if (!myId.isEmpty()) {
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
                    for (int n = 0; n < 2; n++) {
                        if (!on(c, n)) continue;
                        Calendar t = (Calendar) cal.clone();
                        t.set(Calendar.HOUR_OF_DAY, Integer.parseInt(h.split(":")[0]));
                        t.set(Calendar.MINUTE, Integer.parseInt(h.split(":")[1]));
                        t.set(Calendar.SECOND, 0);
                        t.set(Calendar.MILLISECOND, 0);
                        t.add(Calendar.MINUTE, -minutes(c, n));
                        if (t.getTimeInMillis() <= System.currentTimeMillis()) continue;
                        schedule(c, am, k, n, t.getTimeInMillis(), h, kids);
                        now.put(k + "#" + n, t.getTimeInMillis());
                        if (next == 0 || t.getTimeInMillis() < next) next = t.getTimeInMillis();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        for (Iterator<String> it = old.keys(); it.hasNext(); ) {
            String k = it.next();
            if (now.has(k)) continue;
            String day = k.contains("#") ? k.substring(0, k.indexOf('#')) : k;
            int n = k.endsWith("#1") ? 1 : 0;
            am.cancel(pending(c, day, n, null, null, 0));
        }
        prefs(c).edit().putString("alarms", now.toString()).apply();
        return next;
    }

    /** Heure de sortie du jour (même règle que l'écran Covoiturage) ; null si pas d'école. */
    static String hour(Context c, JSONObject d, JSONObject day, String k, Calendar cal) {
        String h = day.optString("heure", "");
        if (!h.isEmpty()) return h;
        h = Carpool.skoEnd(d, k);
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

    private static PendingIntent pending(Context c, String day, int n, String hour, String kids, long at) {
        Intent i = new Intent(c, Receiver.class).setAction("fr.tac.sad.REVEIL." + day + "." + n).putExtra("day", day).putExtra("n", n);
        if (hour != null) i.putExtra("hour", hour).putExtra("kids", kids).putExtra("at", at);
        return PendingIntent.getBroadcast(c, Integer.parseInt(day.replace("-", "").substring(2)) * 2 + n, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void schedule(Context c, AlarmManager am, String day, int n, long at, String hour, String kids) {
        PendingIntent pi = pending(c, day, n, hour, kids, at);
        boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        if (exact) {
            PendingIntent show = PendingIntent.getActivity(c, 7, new Intent(c, MainActivity.class).setData(Uri.parse("app://covoit")),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), pi);
        } else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    /** Réveil d'essai (n°0 ou n°1) dans 10 secondes. */
    static void test(Context c, int n) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Calendar t = Calendar.getInstance();
        t.add(Calendar.MINUTE, minutes(c, n));
        String h = String.format(Locale.FRANCE, "%02d:%02d", t.get(Calendar.HOUR_OF_DAY), t.get(Calendar.MINUTE));
        Intent i = new Intent(c, Receiver.class).setAction("fr.tac.sad.REVEIL.TEST").putExtra("day", "test").putExtra("n", n).putExtra("hour", h).putExtra("kids", Perso.covKids(c));
        PendingIntent pi = PendingIntent.getBroadcast(c, 99, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long at = System.currentTimeMillis() + 10_000;
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    static String key(Calendar c) {
        return String.format(Locale.FRANCE, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    static String channel(Context c, String lvl) {
        String id = "doux".equals(lvl) ? CANAL + "_doux" : CANAL;   // normal et fort : même sonnerie d'alarme (fort monte le volume)
        if (android.os.Build.VERSION.SDK_INT < 26) return id;          // Android 6-7 : son et vibration réglés sur la notification
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(id) != null) return id;
        android.app.NotificationChannel ch;
        if ("doux".equals(lvl)) {
            ch = new android.app.NotificationChannel(id, "Réveil covoiturage (doux)", NotificationManager.IMPORTANCE_HIGH);
            ch.setSound(sound(lvl), attrs(lvl));
            ch.enableVibration(true);
            ch.setVibrationPattern(vibe(lvl));
        } else {
            ch = new android.app.NotificationChannel(id, "Réveil covoiturage", NotificationManager.IMPORTANCE_HIGH);
            ch.setSound(sound(lvl), attrs(lvl));
            ch.enableVibration(true);
            ch.setVibrationPattern(vibe(lvl));
            ch.setBypassDnd(true);
        }
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
        return id;
    }

    static Uri sound(String lvl) {
        if ("doux".equals(lvl)) return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        Uri snd = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        return snd != null ? snd : RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
    }

    static AudioAttributes attrs(String lvl) {
        return new AudioAttributes.Builder().setUsage("doux".equals(lvl) ? AudioAttributes.USAGE_NOTIFICATION : AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
    }

    static long[] vibe(String lvl) {
        return "doux".equals(lvl) ? new long[]{0, 400, 200, 400} : new long[]{0, 800, 400, 800, 400, 800};
    }

    @SuppressWarnings("deprecation")
    private static Notification.Builder legacy(Context c, String lvl) {
        return new Notification.Builder(c).setPriority(Notification.PRIORITY_MAX).setSound(sound(lvl), attrs(lvl)).setVibrate(vibe(lvl));
    }

    /** « fort » : volume d'alarme au maximum le temps du réveil, puis remis comme avant. */
    static void loud(Context c, boolean on) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            SharedPreferences p = prefs(c);
            if (on) {
                if (!p.contains("alarm_vol_saved")) p.edit().putInt("alarm_vol_saved", am.getStreamVolume(android.media.AudioManager.STREAM_ALARM)).apply();
                am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM), 0);
            } else if (p.contains("alarm_vol_saved")) {
                am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, p.getInt("alarm_vol_saved", am.getStreamVolume(android.media.AudioManager.STREAM_ALARM)), 0);
                p.edit().remove("alarm_vol_saved").apply();
            }
        } catch (Exception ignored) {
        }
    }

    static void stop(Context c) {
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(NOTIF_ID);
        loud(c, false);
    }

    static final int NOTIF_ID = 4242;

    /** Le réveil sonne. */
    public static class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent in) {
            String day = in.getStringExtra("day"), hour = in.getStringExtra("hour"), kids = in.getStringExtra("kids");
            int n = in.getIntExtra("n", 0);
            if (day == null || hour == null) return;
            if (!"test".equals(day)) {   // toujours d'actualité ? (le jour a pu changer de main entre-temps)
                try {
                    JSONObject d = new JSONObject(prefs(c).getString("carpool_cache", "{}"));
                    JSONObject me = Carpool.secret(c);
                    JSONObject x = d.optJSONObject("days") == null ? null : d.optJSONObject("days").optJSONObject(day);
                    if (!on(c, n) || me == null || x == null || x.optBoolean("off") || !me.optString("id").equals(x.optString("qui"))) return;
                } catch (Exception ignored) {
                }
            }
            String who = kids == null || kids.isEmpty() ? "les enfants" : kids;
            String h = hour.replace(":", "h"), lvl = level(c, n);
            String canal = channel(c, lvl);
            int min = minutes(c, n);
            String title = n == 1 ? "⏰ Sortie du collège dans " + min + " min" : "⏰ Bientôt l'heure d'aller chercher " + who;
            Intent full = new Intent(c, RingActivity.class).putExtra("hour", h).putExtra("kids", who).putExtra("title", title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent fpi = PendingIntent.getActivity(c, 8, full, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Intent stop = new Intent(c, StopReceiver.class);
            PendingIntent spi = PendingIntent.getBroadcast(c, 9, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder nb = android.os.Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, canal) : legacy(c, lvl);
            nb
                    .setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle(title)
                    .setContentText((n == 1 ? who + " sort à " : "Sortie du collège à ") + h + ("test".equals(day) ? " (essai)" : ""))
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setContentIntent(fpi)
                    .setAutoCancel(true)
                    .addAction(new Notification.Action.Builder(null, "Arrêter", spi).build());
            if (android.os.Build.VERSION.SDK_INT >= 26) nb.setTimeoutAfter(5 * 60_000);
            if (!"doux".equals(lvl)) nb.setFullScreenIntent(fpi, true);
            Notification note = nb.build();
            if (!"doux".equals(lvl)) note.flags |= Notification.FLAG_INSISTENT;   // la sonnerie se répète jusqu'à l'arrêt
            if ("fort".equals(lvl)) {
                loud(c, true);
                // remettre le volume au bout de 5 minutes, même sans réponse
                AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 5 * 60_000 + 5000,
                        PendingIntent.getBroadcast(c, 10, new Intent(c, StopReceiver.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            }
            try {
                ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIF_ID, note);
            } catch (SecurityException ignored) {
            }
        }
    }

    public static class StopReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent in) {
            stop(c);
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
            String title = getIntent().getStringExtra("title");
            t.setText((title != null ? title : "⏰ Bientôt l'heure d'aller chercher " + getIntent().getStringExtra("kids"))
                    + "\n\n" + getIntent().getStringExtra("kids") + "\nSortie à " + getIntent().getStringExtra("hour"));
            t.setTextColor(Color.WHITE);
            t.setTextSize(24);
            t.setGravity(Gravity.CENTER);
            l.addView(t);
            Button stop = new Button(this);
            stop.setText("Arrêter le réveil");
            stop.setTextSize(18);
            stop.setOnClickListener(v -> {
                stop(this);
                finish();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, (int) (64 * dp));
            lp.topMargin = (int) (40 * dp);
            l.addView(stop, lp);
            setContentView(l);
        }
    }
}

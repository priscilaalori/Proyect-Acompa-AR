package com.codenova.acompaar;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.AtomicFile;
import androidx.core.app.NotificationCompat;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Iterator;

final class ReminderNotifications {
    private static final String CHANNEL = "care_reminders";
    private static final String APPOINTMENT_ALERT = "appointment";
    static final String PREVIOUS_DAY = "care.appointment.previous_day";
    static final String SAME_DAY = "care.appointment.same_day";
    private static final Object NETWORK_LOCK = new Object();
    private ReminderNotifications() { }

    private static AtomicFile file(Context c) {
        return new AtomicFile(new File(c.getNoBackupFilesDir(), "reminders.json"));
    }
    private static JSONObject read(Context c) {
        try { return new JSONObject(new String(file(c).readFully(), StandardCharsets.UTF_8)); }
        catch (Exception e) { return new JSONObject(); }
    }
    private static boolean write(Context c, JSONObject data) {
        AtomicFile target = file(c);
        FileOutputStream output = null;
        try {
            output = target.startWrite();
            output.write(data.toString().getBytes(StandardCharsets.UTF_8));
            target.finishWrite(output);
            return true;
        } catch (Exception e) {
            if (output != null) target.failWrite(output);
            return false;
        }
    }
    private static JSONObject object(JSONObject root, String key) {
        JSONObject result = root.optJSONObject(key);
        return result == null ? new JSONObject() : result;
    }
    private static void put(JSONObject o, String key, Object value) {
        try { o.put(key, value); } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
    }
    private static NotificationManager manager(Context c) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Medicamentos y turnos médicos",
            NotificationManager.IMPORTANCE_HIGH));
        return manager;
    }
    private static PendingIntent open(Context c, int id) {
        return PendingIntent.getActivity(c, id, new Intent(c, MainActivity.class)
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    private static PendingIntent action(Context c, int id, String action, boolean done) {
        return action(c, id, action, done, -1, PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private static PendingIntent action(Context c, int id, String action, boolean done, long when, int flags) {
        Intent intent = new Intent(c, ReminderReceiver.class).setAction(action)
            .setData(android.net.Uri.parse("acompaar://reminder/" + id + "/" + action + "/" + done))
            .putExtra("id", id).putExtra("done", done).putExtra("when", when)
            .putExtra("generation", read(c).optString("generation"));
        return PendingIntent.getBroadcast(c, 0, intent,
            flags | PendingIntent.FLAG_IMMUTABLE);
    }
    private static NotificationCompat.Builder notification(Context c, int id, String title, String text) {
        return new NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_pill).setContentTitle(title).setContentText(text)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open(c, id))
            .setVisibility(Notification.VISIBILITY_PRIVATE);
    }
    private static boolean canNotify(Context c, NotificationManager nm) {
        return nm.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 33
            || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED);
    }
    private static void notify(Context c, int id, String title, String text, boolean answers, boolean medicine) {
        NotificationManager nm = manager(c);
        if (!canNotify(c, nm)) return;
        NotificationCompat.Builder builder = notification(c, id, title, text)
            .setOnlyAlertOnce(true).setAutoCancel(!answers);
        if (answers) {
            if (medicine) {
                long now = System.currentTimeMillis();
                ZoneId zone = ZoneId.systemDefault();
                builder.setTimeoutAfter(ReminderTiming.nextDayStart(now, zone) - now);
            } else {
                builder.setSilent(true);
            }
            builder.addAction(0, medicine ? "Lo tomé" : "Asistí", action(c, id, "care.answer", true));
            builder.addAction(0, medicine ? "No lo tomé" : "No asistí", action(c, id, "care.answer", false));
            builder.addAction(0, "Escuchar", action(c, id, "care.speak", false));
        }
        nm.notify("care", id, builder.build());
    }
    private static long time(JSONObject item) {
        return ReminderTiming.scheduledMillis(item.optString("fecha"), item.optString("hora"), ZoneId.systemDefault());
    }
    private static void cancel(Context c, int id) {
        AlarmManager alarms = c.getSystemService(AlarmManager.class);
        for (String alarm : new String[]{"care.alarm", PREVIOUS_DAY, SAME_DAY}) {
            PendingIntent intent = action(c, id, alarm, false, -1, PendingIntent.FLAG_NO_CREATE);
            if (intent != null) {
                alarms.cancel(intent);
                intent.cancel();
            }
        }
        NotificationManager nm = manager(c);
        nm.cancel("care", id);
        nm.cancel(APPOINTMENT_ALERT, id);
    }
    private static void schedule(Context c, JSONObject item) {
        int id = item.optInt("idRecordatorio");
        long when = time(item);
        if (id <= 0 || when < 0) return;
        long now = System.currentTimeMillis();
        if (when <= now) { deliver(c, id); return; }
        if ("TURNO".equals(item.optString("tipo"))) {
            ZoneId zone = ZoneId.systemDefault();
            long previous = ReminderTiming.appointmentAlertMillis(when, true, zone);
            long same = ReminderTiming.appointmentAlertMillis(when, false, zone);
            if (previous > now) setAlarm(c, id, PREVIOUS_DAY, previous);
            if (same > now) setAlarm(c, id, SAME_DAY, same);
        }
        setAlarm(c, id, "care.alarm", when);
    }
    private static void setAlarm(Context c, int id, String alarm, long when) {
        AlarmManager alarms = c.getSystemService(AlarmManager.class);
        PendingIntent intent = action(c, id, alarm, false, when, PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, intent);
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, intent);
        } catch (SecurityException e) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, intent); }
    }

    static synchronized void activate(Context c, JSONObject user) {
        JSONObject data = read(c);
        int owner = user.optInt("idUsuario");
        if (owner <= 0) return;
        if (data.optInt("owner") != owner || !BuildConfig.API_BASE_URL.equals(data.optString("origin"))) {
            clear(c);
            data = new JSONObject();
        }
        put(data, "owner", owner);
        put(data, "origin", BuildConfig.API_BASE_URL);
        if (!data.has("generation")) put(data, "generation", java.util.UUID.randomUUID().toString());
        write(c, data);
        restore(c);
        ReminderSyncService.schedule(c, true);
        ReminderSyncService.schedule(c, false);
    }

    static synchronized void clear(Context c) {
        ReminderSpeechService.stop(c);
        JSONObject items = object(read(c), "items");
        Iterator<String> keys = items.keys();
        while (keys.hasNext()) cancel(c, Integer.parseInt(keys.next()));
        file(c).delete();
        ReminderSyncService.cancel(c);
        manager(c).cancelAll();
    }

    static synchronized void update(Context c, JSONObject panel) {
        JSONObject data = read(c);
        if (data.optInt("owner") <= 0) return;
        JSONObject old = object(data, "items"), items = new JSONObject();
        JSONObject outbox = object(data, "outbox"), shown = object(data, "shown");
        JSONArray reminders = panel.optJSONArray("recordatorios");
        if (reminders == null) return;
        for (int i = 0; i < reminders.length(); i++) {
            JSONObject item = reminders.optJSONObject(i);
            if (item == null || item.optInt("idRecordatorio") <= 0) continue;
            String key = Integer.toString(item.optInt("idRecordatorio"));
            if (!item.isNull("cumplimiento") || "CANCELADO".equals(item.optString("estado"))) {
                outbox.remove(key); shown.remove(key);
            } else if ("MEDICAMENTO".equals(item.optString("tipo")) || "TURNO".equals(item.optString("tipo"))) {
                put(items, key, item);
            }
        }
        java.util.ArrayList<Integer> changed = new java.util.ArrayList<>();
        Iterator<String> keys = old.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!items.has(key)) outbox.remove(key);
            if (!items.has(key) || time(object(old, key)) != time(object(items, key))) {
                shown.remove(key);
                changed.add(Integer.parseInt(key));
            }
        }
        put(data, "items", items); put(data, "outbox", outbox); put(data, "shown", shown);
        if (!write(c, data)) return;
        for (int id : changed) cancel(c, id);
        restore(c);
    }

    static synchronized void restore(Context c) {
        JSONObject data = read(c);
        JSONObject items = object(data, "items");
        JSONObject outbox = object(data, "outbox");
        LocalDate today = LocalDate.now();
        Iterator<String> keys = items.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject item = object(items, key);
            if ("MEDICAMENTO".equals(item.optString("tipo"))
                && item.optString("fecha").compareTo(today.toString()) < 0) {
                if (!outbox.has(key)) cancel(c, item.optInt("idRecordatorio"));
                continue;
            }
            schedule(c, item);
        }
    }

    static synchronized void deliver(Context c, int id) {
        JSONObject data = read(c);
        String key = Integer.toString(id);
        JSONObject item = object(object(data, "items"), key);
        JSONObject shown = object(data, "shown");
        if (!item.has("idRecordatorio") || shown.has(key) || object(data, "outbox").has(key)
            || time(item) > System.currentTimeMillis()) return;
        // No vuelvo a avisar sobre tomas o turnos de días anteriores.
        if (!ReminderTiming.dueToday(item.optString("fecha"), item.optString("hora"),
            System.currentTimeMillis(), ZoneId.systemDefault())) return;
        NotificationManager nm = manager(c);
        if (!canNotify(c, nm)) return;
        boolean medicine = "MEDICAMENTO".equals(item.optString("tipo"));
        if (!medicine) nm.cancel(APPOINTMENT_ALERT, id);
        notify(c, id, item.optString("nombre"), item.optString("hora") + " · " + item.optString("detalle"),
            true, medicine);
        put(shown, key, true); put(data, "shown", shown); write(c, data);
        if (medicine && ReminderSpeechService.enabled(c)) readAloud(c, id);
    }

    static synchronized void deliverAppointmentAlert(Context c, int id, boolean previousDay, long expected) {
        JSONObject data = read(c);
        String key = Integer.toString(id);
        JSONObject item = object(object(data, "items"), key);
        if (!"TURNO".equals(item.optString("tipo")) || object(data, "outbox").has(key)) return;
        ZoneId zone = ZoneId.systemDefault();
        long appointment = time(item);
        long alert = ReminderTiming.appointmentAlertMillis(appointment, previousDay, zone);
        long now = System.currentTimeMillis();
        if (alert < 0 || expected != alert || now < alert || now >= appointment
            || now >= ReminderTiming.nextDayStart(alert, zone)) return;
        NotificationManager nm = manager(c);
        if (!canNotify(c, nm)) return;
        String title = previousDay ? "Mañana tenés un turno médico" : "Hoy tenés un turno médico";
        String text = item.optString("hora") + " · " + item.optString("nombre") + " · " + item.optString("detalle");
        nm.notify(APPOINTMENT_ALERT, id, notification(c, id, title, text)
            .setAutoCancel(true).setTimeoutAfter(appointment - now)
            .addAction(0, "Escuchar", action(c, id, "care.speak", false)).build());
        if (ReminderSpeechService.enabled(c)) readAloud(c, id);
    }

    static synchronized void readAloud(Context c, int id) {
        JSONObject data = read(c);
        String key = Integer.toString(id);
        JSONObject item = object(object(data, "items"), key);
        if (!item.has("idRecordatorio") || object(data, "outbox").has(key)) return;
        ZoneId zone = ZoneId.systemDefault();
        long now = System.currentTimeMillis();
        boolean medicine = "MEDICAMENTO".equals(item.optString("tipo"));
        LocalDate date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        boolean tomorrow = !medicine && date.plusDays(1).toString().equals(item.optString("fecha"));
        boolean today = !medicine && date.toString().equals(item.optString("fecha"));
        if (!tomorrow && !today && !ReminderTiming.dueToday(item.optString("fecha"), item.optString("hora"),
            now, zone)) return;
        ReminderSpeechService.play(c, ReminderSpeechText.format(medicine, item.optString("nombre"),
            item.optString("hora"), item.optString("detalle"), tomorrow));
    }

    static synchronized void answer(Context c, int id, boolean done) {
        JSONObject data = read(c);
        String key = Integer.toString(id);
        JSONObject item = object(object(data, "items"), key);
        JSONObject outbox = object(data, "outbox");
        if (!item.has("idRecordatorio") || outbox.has(key) || time(item) > System.currentTimeMillis()) return;
        if ("MEDICAMENTO".equals(item.optString("tipo"))
            && !CareVisibility.isToday(item.optString("fecha"), LocalDate.now())) {
            cancel(c, id);
            return;
        }
        ReminderSpeechService.stop(c);
        put(outbox, key, done ? "CUMPLIDO" : "NO_CUMPLIDO"); put(data, "outbox", outbox);
        put(data, "activityAt", System.currentTimeMillis());
        if (!write(c, data)) {
            notify(c, id, "No pudimos conservar la respuesta", "Abrí la app para volver a registrar tu respuesta.", false, false);
            return;
        }
        notify(c, id, "Respuesta pendiente de envío", "Tu respuesta quedó guardada en este teléfono. La app la enviará al servidor.", false, false);
        ReminderSyncService.scheduleAnswer(c);
    }

    static synchronized void completed(Context c, int id) {
        JSONObject data = read(c);
        String key = Integer.toString(id);
        for (String field : new String[]{"items", "outbox", "shown"}) {
            JSONObject map = object(data, field); map.remove(key); put(data, field, map);
        }
        write(c, data); cancel(c, id);
    }

    static synchronized boolean isPending(Context c, int id) {
        return object(read(c), "outbox").has(Integer.toString(id));
    }

    static synchronized boolean accepts(Context c, Intent intent) {
        String generation = read(c).optString("generation");
        return !generation.isEmpty() && generation.equals(intent.getStringExtra("generation"));
    }

    private static synchronized boolean isCurrent(Context c, JSONObject snapshot) {
        return snapshot.has("generation")
            && snapshot.optString("generation").equals(read(c).optString("generation"));
    }

    static boolean synchronize(Context c) {
        synchronized (NETWORK_LOCK) {
            AuthClient api = new AuthClient(c);
            JSONObject user = api.restoreSession();
            JSONObject snapshot;
            synchronized (ReminderNotifications.class) { snapshot = read(c); }
            if (user == null) {
                JSONObject queue = object(snapshot, "outbox");
                Iterator<String> keys = queue.keys();
                while (keys.hasNext()) notify(c, Integer.parseInt(keys.next()), "Ingresá para enviar tu respuesta",
                    "La respuesta sigue pendiente. Abrí la app e iniciá sesión con tu cuenta.", false, false);
                return false;
            }
            if (snapshot.optInt("owner") != user.optInt("idUsuario")
                || !BuildConfig.API_BASE_URL.equals(snapshot.optString("origin"))) return false;
            JSONObject queue = object(snapshot, "outbox");
            Iterator<String> keys = queue.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (!isCurrent(c, snapshot)) return false;
                try {
                    api.postWithActivity("/api/recordatorios/" + key + "/cumplimiento",
                        new JSONObject().put("estado", queue.getString(key)), snapshot.optLong("activityAt"));
                    synchronized (ReminderNotifications.class) {
                        if (!isCurrent(c, snapshot)) return false;
                        completed(c, Integer.parseInt(key));
                        notify(c, Integer.parseInt(key), "Respuesta guardada", "Tu respuesta quedó registrada.", false, false);
                    }
                } catch (AuthClient.ApiException e) {
                    if (!isCurrent(c, snapshot)) return false;
                    if (e.status == 401) {
                        notify(c, Integer.parseInt(key), "Ingresá para enviar tu respuesta",
                            "La sesión venció. Tu respuesta sigue pendiente.", false, false);
                        return false;
                    }
                    if (e.status == 409 || e.status == 404 || e.status == 403 || e.status == 400) {
                        synchronized (ReminderNotifications.class) {
                            if (!isCurrent(c, snapshot)) return false;
                            completed(c, Integer.parseInt(key));
                            notify(c, Integer.parseInt(key), "Revisá el recordatorio",
                                e.status == 409 ? "Ya se había registrado una respuesta. Abrí la app para consultar el resultado." : e.getMessage(),
                                false, false);
                        }
                    } else {
                        return retryAnswer(c, snapshot, key);
                    }
                } catch (Exception e) { return retryAnswer(c, snapshot, key); }
            }
            try {
                JSONObject panel = api.get("/api/mayor/panel");
                synchronized (ReminderNotifications.class) { if (isCurrent(c, snapshot)) update(c, panel); }
                return false;
            }
            catch (AuthClient.ApiException e) { return e.status != 401 && e.status != 403; }
            catch (Exception e) { return true; }
        }
    }

    private static synchronized boolean retryAnswer(Context c, JSONObject snapshot, String key) {
        if (!isCurrent(c, snapshot) || !object(read(c), "outbox").has(key)) return false;
        notify(c, Integer.parseInt(key), "Respuesta pendiente de envío",
            "No pudimos confirmar el envío con el servidor. La app volverá a intentarlo.", false, false);
        return true;
    }
}

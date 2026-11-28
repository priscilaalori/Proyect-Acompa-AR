package com.codenova.acompaar;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class ReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        boolean previousDay = ReminderNotifications.PREVIOUS_DAY.equals(action);
        boolean appointmentAlert = previousDay || ReminderNotifications.SAME_DAY.equals(action);
        if ((appointmentAlert || "care.answer".equals(action) || "care.alarm".equals(action) || "care.speak".equals(action))
            && !ReminderNotifications.accepts(context, intent)) return;
        if ("care.answer".equals(action)) {
            ReminderNotifications.answer(context, intent.getIntExtra("id", 0),
                intent.getBooleanExtra("done", false));
            return;
        } else if ("care.speak".equals(action)) {
            ReminderNotifications.readAloud(context, intent.getIntExtra("id", 0));
            return;
        } else if ("care.alarm".equals(action)) {
            ReminderNotifications.deliver(context, intent.getIntExtra("id", 0));
        } else if (appointmentAlert) {
            ReminderNotifications.deliverAppointmentAlert(context, intent.getIntExtra("id", 0),
                previousDay, intent.getLongExtra("when", -1));
        } else {
            ReminderNotifications.restore(context);
        }
        ReminderSyncService.schedule(context, false);
    }
}

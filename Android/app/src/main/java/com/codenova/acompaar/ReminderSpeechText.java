package com.codenova.acompaar;

final class ReminderSpeechText {
    private ReminderSpeechText() { }

    static String format(boolean medicine, String name, String time, String detail) {
        return format(medicine, name, time, detail, false);
    }

    static String format(boolean medicine, String name, String time, String detail, boolean tomorrow) {
        StringBuilder text = new StringBuilder(medicine
            ? "Es hora de tu medicamento"
            : (tomorrow ? "Mañana tenés un turno médico" : "Hoy tenés un turno médico"));
        if (present(name)) text.append(": ").append(name.trim());
        text.append('.');
        if (present(time)) text.append(" Horario: ").append(time.trim()).append('.');
        if (present(detail)) text.append(' ').append(detail.trim()).append('.');
        return text.toString();
    }

    private static boolean present(String value) {
        return value != null && !value.trim().isEmpty();
    }
}

package org.kleeui.gallery;

import android.content.Context;
import android.text.format.DateFormat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class MediaDates {
    static String label(Context context, int mode, long takenAt) {
        if (takenAt <= 0) return context.getString(R.string.unknown_date);
        LocalDate day = Instant.ofEpochMilli(takenAt).atZone(ZoneId.systemDefault()).toLocalDate();
        if (mode == TimelineGrid.DAY) {
            LocalDate today = LocalDate.now();
            if (day.equals(today)) return context.getString(R.string.today);
            if (day.equals(today.minusDays(1))) return context.getString(R.string.yesterday);
        }
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        String skeleton = mode == TimelineGrid.YEAR ? "y" : mode == TimelineGrid.MONTH ? "yM" : "yMd";
        String pattern = DateFormat.getBestDateTimePattern(locale, skeleton);
        return DateTimeFormatter.ofPattern(pattern, locale).format(day);
    }
}

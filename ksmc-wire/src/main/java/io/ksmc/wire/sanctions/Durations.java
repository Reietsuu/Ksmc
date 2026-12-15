package io.ksmc.wire.sanctions;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Durées saisies ({@code 30m}, {@code 12h}, {@code 1d12h}, {@code 2w}) et fin de sanction affichée. */
public final class Durations {
    private static final Pattern WHOLE = Pattern.compile("(\\d{1,6}[smhdw])+");
    private static final Pattern PART = Pattern.compile("(\\d{1,6})([smhdw])");

    private Durations() {
    }

    public static boolean isDuration(String text) {
        return text != null && WHOLE.matcher(text.toLowerCase(Locale.ROOT)).matches();
    }

    /** Millisecondes ; {@code null}, vide ou {@code perm} : 0 (définitif). */
    public static long parse(String text) {
        if (text == null || text.trim().isEmpty() || "perm".equalsIgnoreCase(text.trim())) {
            return 0;
        }
        if (!isDuration(text.trim())) {
            throw new IllegalArgumentException("durée invalide : " + text + " (ex. 30m, 12h, 7d, 2w ou perm)");
        }
        long total = 0;
        Matcher m = PART.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            long n = Long.parseLong(m.group(1));
            switch (m.group(2).charAt(0)) {
                case 's': total += n * 1000L; break;
                case 'm': total += n * 60000L; break;
                case 'h': total += n * 3600000L; break;
                case 'd': total += n * 86400000L; break;
                default: total += n * 604800000L;
            }
        }
        if (total <= 0) {
            throw new IllegalArgumentException("durée invalide : " + text);
        }
        return total;
    }

    /** Ex. {@code dans 2 j 3 h (17/12/2026 09:30 UTC)} ou {@code jamais}. */
    public static String end(long expiresAt, long now) {
        if (expiresAt == 0) {
            return "jamais";
        }
        long minutes = Math.max(1, (expiresAt - now + 59999) / 60000);
        long days = minutes / 1440;
        long hours = minutes / 60 % 24;
        String left = days > 0 ? days + " j" + (hours > 0 ? " " + hours + " h" : "")
                : hours > 0 ? hours + " h" + (minutes % 60 > 0 ? " " + minutes % 60 + " min" : "") : minutes + " min";
        SimpleDateFormat f = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return "dans " + left + " (" + f.format(new Date(expiresAt)) + " UTC)";
    }
}

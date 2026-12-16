package io.ksmc.wire.sanctions;

import io.ksmc.wire.Wire;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Sanctions actives et réglages, reconstruits depuis le bucket {@code sanctions}. L'expiration est évaluée à la lecture. */
public final class SanctionList {
    public static final String BUCKET = "sanctions";
    /** Nom du module dans les sujets de demande. */
    public static final String MODULE = "sanctions";
    public static final String SETTINGS_KEY = "settings";
    /** Préfixe des signalements à traiter : {@code report.<id>}. */
    public static final String REPORT_KEY = "report.";

    private final Map<String, Sanction> active = new ConcurrentHashMap<String, Sanction>();
    private final Map<String, Report> reports = new ConcurrentHashMap<String, Report>();
    private volatile SanctionSettings settings;

    /** Clé du bucket : {@code ban.<uuid>} ou {@code mute.<uuid>}. */
    public static String key(Sanction.Type type, String uuid) {
        return type.name().toLowerCase(Locale.ROOT) + "." + uuid;
    }

    /** Valeur publiée : ce dont un bridge a besoin, sans l'auteur (le bucket est lu par tous les services). */
    public static String published(Sanction s) {
        Sanction p = new Sanction();
        p.id = s.id;
        p.type = s.type;
        p.uuid = s.uuid;
        p.reason = s.reason;
        p.expiresAt = s.expiresAt;
        p.createdAt = s.createdAt;
        return Wire.toJson(p);
    }

    /** Signalement publié aux services, sans son auteur. */
    public static String published(Report r) {
        Report p = new Report();
        p.id = r.id;
        p.player = r.player;
        p.reason = r.reason;
        p.server = r.server;
        p.createdAt = r.createdAt;
        return Wire.toJson(p);
    }

    /** @param json valeur, ou {@code null} si l'entrée a disparu */
    public void apply(String key, String json) {
        if (SETTINGS_KEY.equals(key)) {
            settings = json == null ? null : Wire.fromJson(json, SanctionSettings.class);
            return;
        }
        if (key.startsWith(REPORT_KEY)) {
            if (json == null) {
                reports.remove(key);
            } else {
                reports.put(key, Wire.fromJson(json, Report.class));
            }
            return;
        }
        Sanction s = json == null ? null : Wire.fromJson(json, Sanction.class);
        if (s == null) {
            active.remove(key);
        } else {
            active.put(key, s);
        }
    }

    /** Réglages, ou {@code null} : module inactif. */
    public SanctionSettings settings() {
        return settings;
    }

    /** Sanction en vigueur à cet instant, ou {@code null}. */
    public Sanction active(Sanction.Type type, String uuid, long now) {
        Sanction s = settings == null ? null : active.get(key(type, uuid));
        return s != null && s.activeAt(now) ? s : null;
    }

    /** Signalement à traiter, ou {@code null}. @param key {@code report.<id>} */
    public Report report(String key) {
        return settings == null ? null : reports.get(key);
    }

    /** Signalements à traiter, les plus anciens d'abord. */
    public List<Report> reports() {
        List<Report> out = new ArrayList<Report>(settings == null ? Collections.<Report>emptyList() : reports.values());
        Collections.sort(out, new Comparator<Report>() {
            public int compare(Report a, Report b) {
                return Long.compare(a.createdAt, b.createdAt);
            }
        });
        return out;
    }

    /** Message à afficher au joueur sanctionné (codes {@code &}). */
    public String message(Sanction s, long now) {
        SanctionSettings current = settings;
        SanctionSettings texts = current == null ? new SanctionSettings() : current;
        String template = s.type == Sanction.Type.BAN ? texts.banMessage
                : s.type == Sanction.Type.WARN ? texts.warnMessage : texts.muteMessage;
        return template.replace("{end}", Durations.end(s.expiresAt, now)).replace("{id}", String.valueOf(s.id))
                .replace("{reason}", s.reason == null || s.reason.isEmpty() ? "non précisé" : s.reason);
    }

    /** Vrai si cette ligne de commande ({@code /msg Bob salut}) est interdite à un joueur mute. */
    public boolean mutedCommand(String line) {
        SanctionSettings current = settings;
        if (current == null || line == null) {
            return false;
        }
        String name = line.trim().replaceFirst("^/", "").split("\\s", 2)[0].toLowerCase(Locale.ROOT);
        return current.mutedCommands.contains(name.substring(name.indexOf(':') + 1));
    }
}

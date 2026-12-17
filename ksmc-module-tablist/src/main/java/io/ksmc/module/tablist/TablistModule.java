package io.ksmc.module.tablist;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.api.module.KsmcModule;
import io.ksmc.api.module.ModuleContext;
import io.ksmc.api.module.SignedMirror;
import io.ksmc.wire.Wire;
import io.ksmc.wire.tablist.TablistSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Liste des joueurs : transmet les réglages aux proxies, qui font l'affichage. */
public final class TablistModule implements KsmcModule {
    private final Map<String, String> entries = new ConcurrentHashMap<>();
    private SignedMirror mirror;

    @Override
    public void onEnable(ModuleContext context) {
        mirror = new SignedMirror(context, TablistSettings.BUCKET, () -> entries, () -> { });
        onConfigChanged(context.config());
        mirror.start();
    }

    @Override
    public void onDisable() {
        mirror.stop();
    }

    @Override
    public void onConfigChanged(JsonNode config) {
        entries.put(TablistSettings.SETTINGS_KEY, Wire.toJson(settings(config)));
        mirror.changed(TablistSettings.SETTINGS_KEY);
    }

    /** Une valeur invalide est refusée : les réglages précédents restent. */
    static TablistSettings settings(JsonNode config) {
        TablistSettings s = new TablistSettings();
        s.header = lines(config, "header", s.header);
        s.footer = lines(config, "footer", s.footer);
        s.playerFormat = config.path("playerFormat").asText(s.playerFormat);
        if (!s.playerFormat.isEmpty() && !s.playerFormat.contains("{player}")) {
            throw new IllegalArgumentException("playerFormat : {player} est obligatoire (ou vide pour ne pas changer les noms)");
        }
        s.otherServersFormat = config.path("otherServersFormat").asText(s.otherServersFormat);
        if (!s.otherServersFormat.isEmpty() && !s.otherServersFormat.contains("{player}")) {
            throw new IllegalArgumentException("otherServersFormat : {player} est obligatoire (ou vide pour ne montrer que le serveur du joueur)");
        }
        s.sortByGroup = config.path("sortByGroup").asBoolean(s.sortByGroup);
        s.refreshSeconds = config.path("refreshSeconds").asInt(s.refreshSeconds);
        if (s.refreshSeconds < 1 || s.refreshSeconds > 60) {
            throw new IllegalArgumentException("refreshSeconds : de 1 à 60");
        }
        s.sidebar = lines(config, "sidebar", s.sidebar);
        if (s.sidebar.size() > 15) {
            throw new IllegalArgumentException("sidebar : 15 lignes au plus");
        }
        s.sidebarTitle = config.path("sidebarTitle").asText(s.sidebarTitle);
        s.sidebarTasks = lines(config, "sidebarTasks", s.sidebarTasks);
        return s;
    }

    private static List<String> lines(JsonNode config, String name, List<String> defaults) {
        if (!config.has(name)) {
            return defaults;
        }
        if (!config.get(name).isArray()) {
            throw new IllegalArgumentException(name + " : liste de lignes attendue");
        }
        List<String> out = new ArrayList<>();
        config.get(name).forEach(line -> out.add(line.asText()));
        return out;
    }
}

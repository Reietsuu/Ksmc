package io.ksmc.bridge;

import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.permissions.PermissionGroup;
import io.ksmc.wire.tablist.TablistSettings;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Liste des joueurs (touche Tab) d'un proxy : textes communs au réseau. Sans le module {@code tablist}, rien n'est modifié. */
public final class NetworkTablist {
    static final long PLAYERS_REFRESH_MS = 10_000;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z]+)(?::([a-z0-9-]+))?\\}");

    /** Nom et place d'un joueur dans la liste. */
    public static final class Entry {
        public final String name;
        /** Plus grand : plus haut dans la liste. */
        public final int order;

        Entry(String name, int order) {
            this.name = name;
            this.order = order;
        }
    }

    /** Source des identifiants des joueurs du réseau. */
    interface Players {
        Set<String> uuids();
    }

    private final KsmcBridge bridge;
    private final BridgeEnv env;
    private final Platform platform;
    private final Players network;
    private volatile TablistSettings settings;
    private Set<String> known = Collections.emptySet();
    private long knownAt;
    private long lastRefresh;
    private boolean textShown;
    private boolean namesShown;
    final SignedEntries entries;

    NetworkTablist(KsmcBridge bridge, BridgeEnv env, Platform platform, Players network) {
        this.bridge = bridge;
        this.env = env;
        this.platform = platform;
        this.network = network;
        this.entries = new SignedEntries(TablistSettings.BUCKET, env.signingKey, new SignedEntries.Sink() {
            public void apply(String key, String json) {
                if (TablistSettings.SETTINGS_KEY.equals(key)) {
                    settings = json == null ? null : Wire.fromJson(json, TablistSettings.class);
                }
            }
        });
    }

    /** Appelée chaque seconde ; rafraîchit l'affichage de tous les joueurs à la période réglée. */
    void tick(long now) {
        TablistSettings s = settings;
        if (s != null && now - lastRefresh < s.refreshSeconds * 1000L) {
            return;
        }
        lastRefresh = now;
        List<Platform.OnlinePlayer> online = platform.onlinePlayers();
        boolean text = s != null && !(s.header.isEmpty() && s.footer.isEmpty());
        if (text || textShown) {
            for (Platform.OnlinePlayer p : online) {
                platform.tablistText(p.uuid, text ? render(s.header, p) : null, text ? render(s.footer, p) : null);
            }
            textShown = text;
        }
        boolean names = s != null && !s.playerFormat.isEmpty();
        if (names || namesShown) {
            Map<String, Entry> shown = names ? names(s, online, now) : Collections.<String, Entry>emptyMap();
            for (Platform.OnlinePlayer p : online) {
                platform.tablistNames(p.uuid, names ? shown : null, s != null && s.sortByGroup);
            }
            namesShown = names;
        }
    }

    /** Seulement les joueurs du réseau : les PNJ et les fausses lignes d'autres plugins gardent leur nom. */
    private Map<String, Entry> names(final TablistSettings s, List<Platform.OnlinePlayer> online, long now) {
        if (now - knownAt >= PLAYERS_REFRESH_MS) {
            knownAt = now;
            try {
                known = network.uuids();
            } catch (RuntimeException e) {
                platform.log("[ksmc] tablist : joueurs des autres proxies inconnus (" + e.getMessage() + ")");
            }
        }
        Set<String> uuids = new HashSet<String>(known);
        for (Platform.OnlinePlayer p : online) {
            uuids.add(p.uuid);
        }
        Map<String, Entry> out = new HashMap<String, Entry>();
        for (String uuid : uuids) {
            List<PermissionGroup> groups = bridge.permissions().resolver().groupsOf(uuid);
            String name = s.playerFormat.replace("{prefix}", bridge.permissions().resolver().prefix(uuid))
                    .replace("{suffix}", bridge.permissions().resolver().suffix(uuid));
            out.put(uuid, new Entry(name, groups.isEmpty() ? 0 : groups.get(0).priority));
        }
        return out;
    }

    private String render(List<String> lines, Platform.OnlinePlayer p) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            b.append(i == 0 ? "" : "\n").append(lines.get(i));
        }
        return replace(b.toString(), p);
    }

    /** Remplace les repères connus ; les autres restent visibles pour que l'erreur se voie. */
    String replace(String text, Platform.OnlinePlayer p) {
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String value = value(m.group(1), m.group(2), p);
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? m.group() : value));
        }
        return m.appendTail(out).toString();
    }

    private String value(String name, String task, Platform.OnlinePlayer p) {
        if (task != null) {
            if (!"online".equals(name)) {
                return null;
            }
            int players = 0;
            for (ServiceInfo s : bridge.registry().byTask(task)) {
                players += s.onlinePlayers;
            }
            return String.valueOf(players);
        }
        ServiceInfo server = p.server == null ? null : bridge.registry().get(p.server);
        switch (name) {
            case "player":
                return p.name;
            case "online":
                return String.valueOf(bridge.networkPlayers());
            case "max":
                return String.valueOf(bridge.networkMaxPlayers());
            case "server":
                return p.server == null ? "-" : p.server;
            case "task":
                return server == null ? "-" : server.task;
            case "serverOnline":
                return server == null ? "0" : String.valueOf(server.onlinePlayers);
            case "serverMax":
                return server == null ? "0" : String.valueOf(server.maxPlayers);
            case "proxy":
                return env.service;
            case "ping":
                return String.valueOf(Math.max(0, platform.ping(p.uuid)));
            case "prefix":
                return bridge.permissions().resolver().prefix(p.uuid);
            case "suffix":
                return bridge.permissions().resolver().suffix(p.uuid);
            default:
                return null;
        }
    }
}

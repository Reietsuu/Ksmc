package io.ksmc.bridge;

import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.permissions.PermissionGroup;
import io.ksmc.wire.permissions.PermissionResolver;
import io.ksmc.wire.tablist.TablistSettings;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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
    /** Lignes que Minecraft affiche au plus. */
    public static final int MAX_LINES = 80;
    /** Permission, donnée telle quelle, qui cache un joueur aux autres serveurs. */
    static final String HIDDEN = "ksmc.tablist.hidden";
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

    /** Joueur d'un autre serveur, ajouté à la liste. */
    public static final class Other {
        public final String uuid;
        public final String player;
        public final Entry entry;
        final String server;

        Other(PlayerInfo p, Entry entry) {
            this.uuid = p.uuid;
            this.player = p.name;
            this.server = p.server;
            this.entry = entry;
        }
    }

    /** Joueurs du réseau. */
    interface Players {
        List<PlayerInfo> all();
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
    private boolean othersShown;
    private boolean sidebarShown;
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
        if (!env.isProxy()) {
            sidebar(s);
            return;
        }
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
        boolean others = s != null && !s.otherServersFormat.isEmpty();
        if (others || othersShown) {
            List<Other> all = others ? others(s) : Collections.<Other>emptyList();
            for (Platform.OnlinePlayer p : online) {
                platform.tablistOthers(p.uuid, elsewhere(all, p), s != null && s.sortByGroup);
            }
            othersShown = others;
        }
    }

    /** Serveurs : seuls à connaître les tableaux des autres plugins, donc à pouvoir les laisser en place. */
    private void sidebar(TablistSettings s) {
        boolean show = s != null && !s.sidebar.isEmpty() && (s.sidebarTasks.isEmpty() || s.sidebarTasks.contains(env.task));
        if (!show && !sidebarShown) {
            return;
        }
        for (Platform.OnlinePlayer online : platform.onlinePlayers()) {
            Platform.OnlinePlayer p = new Platform.OnlinePlayer(online.uuid, online.name, env.service, online.protocolVersion);
            List<String> lines = new ArrayList<String>();
            for (String line : show ? s.sidebar : Collections.<String>emptyList()) {
                lines.add(replace(line, p));
            }
            platform.sidebar(p.uuid, show ? replace(s.sidebarTitle, p) : null, lines);
        }
        sidebarShown = show;
    }

    /** Places du réseau vues d'un serveur : celles annoncées par les proxies. */
    private int proxyMaxPlayers() {
        int max = 0;
        for (ServiceInfo i : bridge.registry().all()) {
            if ("proxy".equals(i.environment)) {
                max = Math.max(max, i.maxPlayers);
            }
        }
        return max;
    }

    /** Joueurs du réseau, par groupe puis par nom. */
    private List<Other> others(TablistSettings s) {
        List<Other> out = new ArrayList<Other>();
        for (PlayerInfo p : network.all()) {
            if (p.server == null || p.name == null || hidden(p.uuid)) {
                continue;
            }
            ServiceInfo server = bridge.registry().get(p.server);
            out.add(new Other(p, entry(s.otherServersFormat.replace("{server}", p.server)
                    .replace("{task}", server == null ? "-" : server.task), p.uuid)));
        }
        Collections.sort(out, new Comparator<Other>() {
            @Override
            public int compare(Other a, Other b) {
                int order = Integer.compare(b.entry.order, a.entry.order);
                return order != 0 ? order : a.player.compareToIgnoreCase(b.player);
            }
        });
        return out;
    }

    /** Une permission générale ({@code *}) ne cache personne : sinon tous les administrateurs disparaîtraient. */
    private boolean hidden(String uuid) {
        PermissionResolver.Decision d = bridge.permissions().resolver().check(uuid, HIDDEN);
        return d != null && d.value && HIDDEN.equals(d.matched);
    }

    /** Ceux du serveur de {@code viewer} sont déjà dans sa liste. */
    private static List<Other> elsewhere(List<Other> all, Platform.OnlinePlayer viewer) {
        List<Other> out = new ArrayList<Other>();
        for (Other o : all) {
            if (out.size() == MAX_LINES) {
                break;
            }
            if (viewer.server != null && !o.server.equals(viewer.server) && !o.uuid.equals(viewer.uuid)) {
                out.add(o);
            }
        }
        return out;
    }

    private Entry entry(String format, String uuid) {
        PermissionResolver resolver = bridge.permissions().resolver();
        List<PermissionGroup> groups = resolver.groupsOf(uuid);
        return new Entry(format.replace("{prefix}", resolver.prefix(uuid)).replace("{suffix}", resolver.suffix(uuid)),
                groups.isEmpty() ? 0 : groups.get(0).priority);
    }

    /** Seulement les joueurs du réseau : les PNJ et les fausses lignes d'autres plugins gardent leur nom. */
    private Map<String, Entry> names(final TablistSettings s, List<Platform.OnlinePlayer> online, long now) {
        if (now - knownAt >= PLAYERS_REFRESH_MS) {
            knownAt = now;
            try {
                Set<String> uuids = new HashSet<String>();
                for (PlayerInfo p : network.all()) {
                    uuids.add(p.uuid);
                }
                known = uuids;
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
            out.put(uuid, entry(s.playerFormat, uuid));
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
                return String.valueOf(env.isProxy() ? bridge.networkMaxPlayers() : proxyMaxPlayers());
            case "server":
                return p.server == null ? "-" : p.server;
            case "task":
                return server == null ? "-" : server.task;
            case "serverOnline":
                return server == null ? "0" : String.valueOf(server.onlinePlayers);
            case "serverMax":
                return server == null ? "0" : String.valueOf(server.maxPlayers);
            case "proxy":
                return env.isProxy() ? env.service : null;
            case "ping":
                return env.isProxy() ? String.valueOf(Math.max(0, platform.ping(p.uuid))) : null;
            case "prefix":
                return bridge.permissions().resolver().prefix(p.uuid);
            case "suffix":
                return bridge.permissions().resolver().suffix(p.uuid);
            default:
                return null;
        }
    }
}

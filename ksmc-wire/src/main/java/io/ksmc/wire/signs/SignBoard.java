package io.ksmc.wire.signs;

import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.ServiceInfo;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Panneaux d'une task et service affiché par chacun. Un panneau garde son service tant qu'il est proposé ; les services
 * libres vont aux panneaux libres, dans l'ordre de création des panneaux.
 */
public final class SignBoard {
    /** Bucket KV des panneaux, écrit par le seul controller. */
    public static final String BUCKET = "signs";
    public static final String SIGN_KEY = "sign.";
    public static final String NPC_KEY = "npc.";
    public static final String SETTINGS_KEY = "settings";
    /** Channel des demandes venant du jeu : {@code create} et {@code remove}, données {@link SignInfo}. */
    public static final String CHANNEL = "ksmc-signs";

    /** Ce qu'un panneau montre à un instant donné. */
    public static final class View {
        public final SignInfo sign;
        /** Service affiché, ou {@code null} : aucun à proposer. */
        public final ServiceInfo service;
        public final String situation;
        /** Quatre lignes, codes de couleur {@code &}. */
        public final List<String> lines;
        /** Couleur du bloc qui porte le panneau, ou {@code null} : inchangé. */
        public final String color;

        View(SignInfo sign, ServiceInfo service, String situation, List<String> lines, String color) {
            this.color = color;
            this.sign = sign;
            this.service = service;
            this.situation = situation;
            this.lines = lines;
        }
    }

    /** PNJ : texte, et service où mène un clic. */
    public static final class NpcView {
        public final NpcInfo npc;
        public final String text;
        /** Même forme qu'un panneau, pour partager les règles du clic. */
        public final View destination;

        NpcView(NpcInfo npc, String text, View destination) {
            this.npc = npc;
            this.text = text;
            this.destination = destination;
        }
    }

    private static final Comparator<SignInfo> BY_CREATION = new Comparator<SignInfo>() {
        public int compare(SignInfo a, SignInfo b) {
            return a.createdAt != b.createdAt ? Long.compare(a.createdAt, b.createdAt) : a.id.compareTo(b.id);
        }
    };
    /** bedwars-2 avant bedwars-10. */
    private static final Comparator<ServiceInfo> BY_NAME = new Comparator<ServiceInfo>() {
        public int compare(ServiceInfo a, ServiceInfo b) {
            return a.name.length() != b.name.length() ? Integer.compare(a.name.length(), b.name.length())
                    : a.name.compareTo(b.name);
        }
    };

    private final String task;
    private final String self;
    private final Map<String, SignInfo> signs = new HashMap<String, SignInfo>();
    private final Map<String, NpcInfo> npcs = new TreeMap<String, NpcInfo>();
    private SignSettings settings = new SignSettings();
    /** Panneau → service affiché au passage précédent. */
    private Map<String, String> shown = new HashMap<String, String>();

    /**
     * @param task task de ce serveur : seuls ses panneaux sont retenus
     * @param self service courant, jamais proposé
     */
    public SignBoard(String task, String self) {
        this.task = task;
        this.self = self;
    }

    /** Applique une entrée du bucket ; {@code json == null} : supprimée. */
    public synchronized void apply(String key, String json) {
        if (key.equals(SETTINGS_KEY)) {
            SignSettings s = json == null ? null : Wire.fromJson(json, SignSettings.class);
            settings = s == null ? new SignSettings() : s;
        } else if (key.startsWith(SIGN_KEY)) {
            String id = key.substring(SIGN_KEY.length());
            SignInfo s = json == null ? null : Wire.fromJson(json, SignInfo.class);
            if (s == null || s.world == null || s.target == null || !String.valueOf(task).equals(s.task)) {
                signs.remove(id);
            } else {
                s.id = id;
                signs.put(id, s);
            }
        } else if (key.startsWith(NPC_KEY)) {
            String id = key.substring(NPC_KEY.length());
            NpcInfo n = json == null ? null : Wire.fromJson(json, NpcInfo.class);
            if (n == null || n.world == null || n.target == null || !String.valueOf(task).equals(n.task)) {
                npcs.remove(id);
            } else {
                n.id = id;
                npcs.put(id, n);
            }
        }
    }

    /**
     * PNJ de cette task. Le clic mène au service le plus rempli qui a encore de la place, pour que les parties démarrent ; à défaut au
     * premier des autres, dont la situation explique le refus ou ouvre la file d'attente.
     */
    public synchronized List<NpcView> npcs(Collection<ServiceInfo> services) {
        List<NpcView> out = new ArrayList<NpcView>();
        for (NpcInfo n : npcs.values()) {
            Map<String, ServiceInfo> candidates = candidates(n.target, services);
            ServiceInfo best = null;
            int online = 0;
            for (ServiceInfo s : candidates.values()) {
                online += s.onlinePlayers;
                boolean open = SignSettings.ONLINE.equals(situation(s));
                if (best == null || open && s.onlinePlayers > best.onlinePlayers && SignSettings.ONLINE.equals(situation(best))) {
                    best = s;
                }
            }
            String text = String.valueOf(settings.npcText).replace("{task}", n.target).replace("{online}", String.valueOf(online))
                    .replace("{services}", String.valueOf(candidates.size()));
            out.add(new NpcView(n, text, new View(null, best, situation(best), Collections.<String>emptyList(), null)));
        }
        return out;
    }

    public synchronized boolean isEmpty() {
        return signs.isEmpty();
    }

    /** Répartit les services et rend le texte de chaque panneau. */
    public synchronized List<View> update(Collection<ServiceInfo> services) {
        Map<String, List<SignInfo>> byTarget = new TreeMap<String, List<SignInfo>>();
        for (SignInfo s : signs.values()) {
            List<SignInfo> list = byTarget.get(s.target);
            if (list == null) {
                list = new ArrayList<SignInfo>();
                byTarget.put(s.target, list);
            }
            list.add(s);
        }
        Map<String, String> next = new HashMap<String, String>();
        List<View> out = new ArrayList<View>();
        for (Map.Entry<String, List<SignInfo>> e : byTarget.entrySet()) {
            Collections.sort(e.getValue(), BY_CREATION);
            assign(e.getValue(), candidates(e.getKey(), services), next, out);
        }
        shown = next;
        return out;
    }

    private void assign(List<SignInfo> targetSigns, Map<String, ServiceInfo> candidates, Map<String, String> next, List<View> out) {
        Set<String> kept = new HashSet<String>();
        for (SignInfo s : targetSigns) {
            String previous = shown.get(s.id);
            if (previous != null && candidates.containsKey(previous) && kept.add(previous)) {
                next.put(s.id, previous);
            }
        }
        List<ServiceInfo> free = new ArrayList<ServiceInfo>();
        for (ServiceInfo c : candidates.values()) {
            if (!kept.contains(c.name)) {
                free.add(c);
            }
        }
        int i = 0;
        for (SignInfo s : targetSigns) {
            if (!next.containsKey(s.id) && i < free.size()) {
                next.put(s.id, free.get(i++).name);
            }
            ServiceInfo service = candidates.get(next.get(s.id));
            String situation = situation(service);
            List<String> lines = new ArrayList<String>();
            for (int l = 0; l < 4; l++) {
                lines.add(fill(settings.line(situation, l), s, service));
            }
            out.add(new View(s, service, situation, Collections.unmodifiableList(lines),
                    settings.blocks == null ? null : settings.blocks.get(situation)));
        }
    }

    /** Services proposés, ceux qu'on peut rejoindre d'abord, puis par nom. */
    private Map<String, ServiceInfo> candidates(String target, Collection<ServiceInfo> services) {
        List<ServiceInfo> open = new ArrayList<ServiceInfo>();
        List<ServiceInfo> others = new ArrayList<ServiceInfo>();
        for (ServiceInfo s : services) {
            boolean hidden = s.state != null && settings.hiddenStates != null && settings.hiddenStates.contains(s.state);
            if (target.equals(s.task) && s.isServer() && !s.prepared && !hidden && !s.name.equals(self)) {
                (SignSettings.ONLINE.equals(situation(s)) ? open : others).add(s);
            }
        }
        Collections.sort(open, BY_NAME);
        Collections.sort(others, BY_NAME);
        Map<String, ServiceInfo> out = new LinkedHashMap<String, ServiceInfo>();
        for (ServiceInfo s : open) {
            out.put(s.name, s);
        }
        for (ServiceInfo s : others) {
            out.put(s.name, s);
        }
        return out;
    }

    static String situation(ServiceInfo s) {
        if (s == null) {
            return SignSettings.SEARCHING;
        }
        if (s.maintenance) {
            return SignSettings.MAINTENANCE;
        }
        if (!s.isRunning()) {
            return SignSettings.STARTING;
        }
        return s.maxPlayers > 0 && s.onlinePlayers >= s.maxPlayers ? SignSettings.FULL : SignSettings.ONLINE;
    }

    private static String fill(String line, SignInfo sign, ServiceInfo s) {
        return line.replace("{task}", sign.target)
                .replace("{name}", s == null ? "" : s.name)
                .replace("{online}", s == null ? "" : String.valueOf(s.onlinePlayers))
                .replace("{max}", s == null ? "" : String.valueOf(s.maxPlayers))
                .replace("{state}", s == null || s.state == null ? "" : s.state)
                .replace("{motd}", s == null || s.motd == null ? "" : s.motd);
    }
}

package io.ksmc.module.party;

import io.ksmc.wire.party.Party;
import io.ksmc.wire.party.PartyRequest;
import io.ksmc.wire.party.PartyRequest.Reply;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Groupes et invitations. Un joueur est dans un seul groupe ; un groupe a au moins deux membres. */
final class PartyBook {
    static final long INVITE_MS = 60_000;

    /** Joueur en ligne désigné par son nom. */
    record Player(String uuid, String name) {
    }

    interface Online {
        /** {@code null} s'il n'est pas en ligne. */
        Player byName(String name);
    }

    private record Invite(Player from, long at) {
    }

    private final LongSupplier clock;
    private final Online online;
    /** Appelé avec l'UUID du chef à chaque changement d'un groupe. */
    private final Consumer<String> changed;
    /** Par UUID du chef. */
    private final Map<String, Party> parties = new TreeMap<>();
    /** Invitations par UUID de l'invité. */
    private final Map<String, List<Invite>> invites = new HashMap<>();
    private final Map<String, Long> offlineSince = new HashMap<>();
    private volatile int maxSize = 8;

    PartyBook(Collection<Party> saved, LongSupplier clock, Online online, Consumer<String> changed) {
        this.clock = clock;
        this.online = online;
        this.changed = changed;
        saved.forEach(p -> parties.put(p.leader, p));
    }

    void maxSize(int max) {
        maxSize = max;
    }

    synchronized List<Party> all() {
        return parties.values().stream().map(PartyBook::copy).toList();
    }

    private static Party copy(Party p) {
        Party c = new Party();
        c.leader = p.leader;
        c.members.putAll(p.members);
        return c;
    }

    private Party of(String uuid) {
        return parties.values().stream().filter(p -> p.members.containsKey(uuid)).findFirst().orElse(null);
    }

    /** @throws IllegalArgumentException demande refusée, avec le message à montrer */
    synchronized Reply handle(PartyRequest q) {
        if (q.action == null || q.uuid == null || q.name == null) {
            throw new IllegalArgumentException("demande incomplète");
        }
        Player who = new Player(q.uuid, q.name);
        Reply reply = new Reply();
        switch (q.action) {
            case INVITE -> invite(who, target(q), reply);
            case ACCEPT -> accept(who, q.target, reply);
            case LEAVE -> {
                if (of(who.uuid) == null) {
                    throw new IllegalArgumentException("Tu n'es dans aucun groupe.");
                }
                reply.lines.add("&eTu as quitté le groupe.");
                remove(who.uuid, "&e" + who.name + " a quitté le groupe.", reply);
            }
            default -> kick(who, target(q), reply);
        }
        return reply;
    }

    private static String target(PartyRequest q) {
        if (q.target == null || q.target.isBlank()) {
            throw new IllegalArgumentException("Quel joueur ?");
        }
        return q.target.trim();
    }

    private void invite(Player who, String name, Reply reply) {
        Party party = of(who.uuid);
        if (party != null && !party.leader.equals(who.uuid)) {
            throw new IllegalArgumentException("Seul le chef du groupe peut inviter.");
        }
        if (party != null && party.members.size() >= maxSize) {
            throw new IllegalArgumentException("Le groupe est complet (" + maxSize + " joueurs).");
        }
        Player guest = online.byName(name);
        if (guest == null) {
            throw new IllegalArgumentException(name + " n'est pas en ligne.");
        }
        if (guest.uuid.equals(who.uuid)) {
            throw new IllegalArgumentException("Tu ne peux pas t'inviter toi-même.");
        }
        if (of(guest.uuid) != null) {
            throw new IllegalArgumentException(guest.name + " est déjà dans un groupe.");
        }
        List<Invite> pending = pending(guest.uuid);
        if (pending.stream().anyMatch(i -> i.from.uuid.equals(who.uuid))) {
            throw new IllegalArgumentException(guest.name + " a déjà ton invitation.");
        }
        pending.add(new Invite(who, clock.getAsLong()));
        reply.lines.add("&aInvitation envoyée à " + guest.name + " (valable 1 minute).");
        reply.notify.put(guest.uuid, "&e" + who.name + " t'invite dans son groupe : &f/party accept " + who.name);
    }

    private List<Invite> pending(String uuid) {
        long now = clock.getAsLong();
        List<Invite> list = invites.computeIfAbsent(uuid, u -> new ArrayList<>());
        list.removeIf(i -> now - i.at > INVITE_MS);
        return list;
    }

    private void accept(Player who, String from, Reply reply) {
        List<Invite> pending = pending(who.uuid);
        Invite invite = null;
        for (Invite i : pending) {
            if (from == null || from.isBlank() || i.from.name.equalsIgnoreCase(from.trim())) {
                invite = i; // la plus récente
            }
        }
        if (invite == null) {
            throw new IllegalArgumentException("Aucune invitation en cours.");
        }
        if (of(who.uuid) != null) {
            throw new IllegalArgumentException("Quitte d'abord ton groupe : /party leave");
        }
        Player leader = invite.from;
        Party party = of(leader.uuid);
        if (party != null && (!party.leader.equals(leader.uuid) || party.members.size() >= maxSize)) {
            pending.remove(invite);
            throw new IllegalArgumentException("Ce groupe n'est plus disponible.");
        }
        if (party == null) {
            party = new Party();
            party.leader = leader.uuid;
            party.members.put(leader.uuid, leader.name);
            parties.put(leader.uuid, party);
        }
        invites.remove(who.uuid);
        tell(party, "&a" + who.name + " a rejoint le groupe.", reply);
        party.members.put(who.uuid, who.name);
        reply.lines.add("&aTu as rejoint le groupe de " + leader.name + ".");
        changed.accept(party.leader);
    }

    private void kick(Player who, String name, Reply reply) {
        Party party = of(who.uuid);
        if (party == null || !party.leader.equals(who.uuid)) {
            throw new IllegalArgumentException("Seul le chef du groupe peut retirer un joueur.");
        }
        String uuid = party.members.entrySet().stream().filter(e -> e.getValue().equalsIgnoreCase(name)).map(Map.Entry::getKey)
                .findFirst().orElse(null);
        if (uuid == null || uuid.equals(who.uuid)) {
            throw new IllegalArgumentException(name + " n'est pas un autre membre du groupe.");
        }
        String shown = party.members.get(uuid);
        reply.lines.add("&e" + shown + " a été retiré du groupe.");
        remove(uuid, "&e" + shown + " a été retiré du groupe.", reply);
        reply.notify.remove(who.uuid);
        reply.notify.put(uuid, "&eTu as été retiré du groupe.");
    }

    /** Retire un membre ; le plus ancien devient chef si besoin, et un joueur seul n'est plus un groupe. */
    private void remove(String uuid, String message, Reply reply) {
        Party party = of(uuid);
        String before = party.leader;
        party.members.remove(uuid);
        tell(party, message, reply);
        if (party.members.size() < 2) {
            parties.remove(before);
            party.members.keySet().forEach(last -> reply.notify.merge(last, "&eLe groupe est dissous.", (a, b) -> a + "\n" + b));
        } else if (before.equals(uuid)) {
            parties.remove(before);
            party.leader = party.members.keySet().iterator().next();
            parties.put(party.leader, party);
            tell(party, "&e" + party.members.get(party.leader) + " est maintenant le chef du groupe.", reply);
            changed.accept(party.leader);
        }
        changed.accept(before);
    }

    private static void tell(Party party, String message, Reply reply) {
        party.members.keySet().forEach(m -> reply.notify.merge(m, message, (a, b) -> a + "\n" + b));
    }

    /** Retire les membres hors ligne depuis plus de {@code graceMs}, et les invitations périmées. */
    synchronized void prune(Predicate<String> isOnline, long graceMs) {
        long now = clock.getAsLong();
        for (Iterator<String> it = invites.keySet().iterator(); it.hasNext(); ) {
            if (pending(it.next()).isEmpty()) {
                it.remove();
            }
        }
        List<String> members = parties.values().stream().flatMap(p -> p.members.keySet().stream()).toList();
        offlineSince.keySet().retainAll(members);
        for (String uuid : members) {
            if (isOnline.test(uuid)) {
                offlineSince.remove(uuid);
            } else if (now - offlineSince.computeIfAbsent(uuid, u -> now) >= graceMs && of(uuid) != null) {
                offlineSince.remove(uuid);
                remove(uuid, "", new Reply());
            }
        }
    }
}

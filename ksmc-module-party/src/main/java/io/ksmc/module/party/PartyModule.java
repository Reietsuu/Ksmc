package io.ksmc.module.party;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.api.module.CliCommand;
import io.ksmc.api.module.KnownPlayers;
import io.ksmc.api.module.KsmcModule;
import io.ksmc.api.module.ModuleContext;
import io.ksmc.api.module.RestRoutes.Method;
import io.ksmc.api.module.RestRoutes.Response;
import io.ksmc.api.module.ServiceRequest;
import io.ksmc.api.module.SignedMirror;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.party.Party;
import io.ksmc.wire.party.PartyRequest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Groupes d'amis : le module tient les groupes, les proxies envoient les membres là où va le chef. */
public final class PartyModule implements KsmcModule {
    static final String READ = "party.read";
    private static final String FILE = "parties.json";

    private ModuleContext ctx;
    private PartyBook book;
    private SignedMirror mirror;
    private final KnownPlayers known = new KnownPlayers();
    /** Contenu voulu du bucket signé. */
    private final Map<String, String> entries = new ConcurrentHashMap<>();
    private volatile long graceMs;
    private boolean requests;

    @Override
    public void onEnable(ModuleContext context) {
        ctx = context;
        mirror = new SignedMirror(ctx, Party.BUCKET, () -> entries, () -> {
            if (!requests) {
                ctx.serviceRequests(this::fromProxy);
                requests = true;
            }
            known.watch(ctx);
        });
        book = new PartyBook(load(), System::currentTimeMillis, this::online, this::changed);
        for (Party p : book.all()) {
            entries.put(Party.PARTY_KEY + p.leader, Wire.toJson(p));
        }
        onConfigChanged(ctx.config());
        ctx.rest().route(Method.GET, "parties", READ, r -> Response.ok(book.all().stream()
                .map(p -> Map.of("leader", p.members.get(p.leader), "members", List.copyOf(p.members.values()))).toList()));
        ctx.cliCommand(new CliCommand("list", "Groupes d'amis en cours", List.of(), "GET", "parties"));
        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("ksmc-party").factory());
        ctx.registry().onDisable(timer::shutdownNow);
        timer.scheduleWithFixedDelay(this::prune, 30, 15, TimeUnit.SECONDS);
        mirror.start();
    }

    @Override
    public void onDisable() {
        mirror.stop();
    }

    /** {@code maxSize}, {@code followToLobby} et {@code offlineSeconds} ; une erreur garde les réglages précédents. */
    @Override
    public void onConfigChanged(JsonNode config) {
        int max = config.path("maxSize").asInt(8);
        int offline = config.path("offlineSeconds").asInt(120);
        if (max < 2 || max > 100 || offline < 0) {
            throw new IllegalArgumentException("maxSize : de 2 à 100 ; offlineSeconds : 0 ou plus");
        }
        book.maxSize(max);
        graceMs = offline * 1000L;
        Party.Settings s = new Party.Settings();
        s.followToLobby = config.path("followToLobby").asBoolean(false);
        entries.put(Party.SETTINGS_KEY, Wire.toJson(s));
        mirror.changed(Party.SETTINGS_KEY);
    }

    private String fromProxy(ServiceRequest r) {
        PartyRequest.Reply reply = new PartyRequest.Reply();
        PartyRequest q = r.fromProxy() ? Wire.fromJson(r.body(), PartyRequest.class) : null;
        try {
            if (q == null) {
                throw new IllegalArgumentException("demande refusée");
            }
            reply = book.handle(q);
        } catch (IllegalArgumentException e) {
            reply.error = e.getMessage();
        }
        return Wire.toJson(reply);
    }

    private PartyBook.Player online(String name) {
        PlayerInfo p = known.byName(name);
        return p != null && ctx.kv(BridgeSubjects.PLAYERS_BUCKET).get(p.uuid) != null ? new PartyBook.Player(p.uuid, p.name) : null;
    }

    private void prune() {
        try {
            var players = ctx.kv(BridgeSubjects.PLAYERS_BUCKET);
            book.prune(uuid -> players.get(uuid) != null, graceMs);
        } catch (RuntimeException e) {
            ctx.logger().debug("Joueurs en ligne inconnus : {}", e.getMessage());
        }
    }

    private void changed(String leader) {
        List<Party> all = book.all();
        Party party = all.stream().filter(p -> p.leader.equals(leader)).findFirst().orElse(null);
        if (party == null) {
            entries.remove(Party.PARTY_KEY + leader);
        } else {
            entries.put(Party.PARTY_KEY + leader, Wire.toJson(party));
        }
        mirror.changed(Party.PARTY_KEY + leader);
        save(all);
    }

    // ---- Fichier : les groupes survivent au remplacement du controller ------------------------------

    private List<Party> load() {
        Path file = ctx.dataDirectory().resolve(FILE);
        try {
            Party[] saved = Files.exists(file) ? Wire.fromJson(Files.readString(file), Party[].class) : null;
            return saved == null ? List.of() : List.of(saved);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (RuntimeException unreadable) {
            ctx.logger().warn("{} illisible, groupes oubliés : {}", file, unreadable.getMessage());
            return List.of();
        }
    }

    private void save(List<Party> all) {
        Path file = ctx.dataDirectory().resolve(FILE);
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(FILE + ".tmp");
            Files.writeString(tmp, Wire.toJson(all));
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            ctx.logger().warn("Groupes non enregistrés : {}", e.getMessage());
        }
    }
}

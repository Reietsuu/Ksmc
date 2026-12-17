package io.ksmc.module.signs;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.module.CliCommand;
import io.ksmc.api.module.CliCommand.Argument;
import io.ksmc.api.module.DashboardPage;
import io.ksmc.api.module.KsmcModule;
import io.ksmc.api.module.ModuleContext;
import io.ksmc.api.module.RestRoutes.Method;
import io.ksmc.api.module.RestRoutes.Request;
import io.ksmc.api.module.RestRoutes.Response;
import io.ksmc.api.module.SignedMirror;
import io.ksmc.wire.Wire;
import io.ksmc.wire.messaging.ChannelMessage;
import io.ksmc.wire.signs.NpcInfo;
import io.ksmc.wire.signs.SignBoard;
import io.ksmc.wire.signs.SignInfo;
import io.ksmc.wire.signs.SignSettings;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Panneaux et PNJ de connexion. Les listes vivent dans {@code signs.json} et {@code npcs.json} (dossier du module) ; le bucket signé {@code signs} en est une
 * copie, avec les textes de la configuration, que les bridges affichent.
 */
public final class SignsModule implements KsmcModule {
    static final String READ = "signs.read";
    static final String WRITE = "signs.write";
    /** Garde-fou : un serveur de jeu peut demander la création de panneaux. */
    static final int MAX_SIGNS = 2000;

    private ModuleContext ctx;
    private SignedMirror mirror;
    private Path file;
    private Path npcFile;
    private final Map<String, NpcInfo> npcs = new TreeMap<>();
    private final Map<String, SignInfo> signs = new TreeMap<>();
    private volatile String settings = Wire.toJson(new SignSettings());
    private volatile boolean ingame = true;
    Predicate<String> taskExists = task -> ctx.kubernetes().resources(ServiceTask.class).inNamespace(ctx.namespace())
            .withName(task).get() != null;

    @Override
    public void onEnable(ModuleContext context) {
        ctx = context;
        file = ctx.dataDirectory().resolve("signs.json");
        try {
            Files.createDirectories(file.getParent());
            if (Files.exists(file)) {
                for (SignInfo s : Wire.fromJson(Files.readString(file), SignInfo[].class)) {
                    signs.put(s.id, s);
                }
            }
            npcFile = ctx.dataDirectory().resolve("npcs.json");
            if (Files.exists(npcFile)) {
                for (NpcInfo n : Wire.fromJson(Files.readString(npcFile), NpcInfo[].class)) {
                    npcs.put(n.id, n);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        mirror = new SignedMirror(ctx, SignBoard.BUCKET, this::entries,
                () -> ctx.messaging().channels().subscribe(SignBoard.CHANNEL, this::fromGame));
        onConfigChanged(ctx.config());
        routes();
        ctx.dashboardPage(new DashboardPage("Panneaux", "sign", "web/signs.js"));
        mirror.start();
    }

    @Override
    public void onDisable() {
        mirror.stop();
    }

    /** {@code layouts}, {@code blocks}, {@code hiddenStates}, {@code npcText} et {@code ingame} ; une erreur garde les réglages précédents. */
    @Override
    public void onConfigChanged(JsonNode config) {
        SignSettings s = new SignSettings();
        for (var e : config.path("layouts").properties()) {
            if (!SignSettings.situations().contains(e.getKey())) {
                throw new IllegalArgumentException("layouts : situation inconnue « " + e.getKey() + " » (attendu : "
                        + String.join(", ", SignSettings.situations()) + ")");
            }
            if (!e.getValue().isArray() || e.getValue().size() > 4) {
                throw new IllegalArgumentException("layouts." + e.getKey() + " : liste de 4 lignes au plus attendue");
            }
            List<String> lines = new ArrayList<>();
            e.getValue().forEach(l -> lines.add(l.asText()));
            s.layouts.put(e.getKey(), lines);
        }
        for (var e : config.path("blocks").properties()) {
            String color = e.getValue().asText();
            if (!SignSettings.situations().contains(e.getKey()) || !SignSettings.COLORS.contains(color)) {
                throw new IllegalArgumentException("blocks." + e.getKey() + " : " + color + " (situations : "
                        + String.join(", ", SignSettings.situations()) + " ; couleurs : " + String.join(", ", SignSettings.COLORS) + ")");
            }
            s.blocks.put(e.getKey(), color);
        }
        if (config.has("hiddenStates")) {
            s.hiddenStates = new ArrayList<>();
            config.get("hiddenStates").forEach(state -> s.hiddenStates.add(state.asText()));
        }
        s.npcText = config.path("npcText").asText(s.npcText);
        ingame = config.path("ingame").asBoolean(true);
        settings = Wire.toJson(s);
        mirror.changed(SignBoard.SETTINGS_KEY);
    }

    // ---- Panneaux --------------------------------------------------------------------------------

    private synchronized Map<String, String> entries() {
        Map<String, String> out = new LinkedHashMap<>();
        out.put(SignBoard.SETTINGS_KEY, settings);
        signs.forEach((id, s) -> out.put(SignBoard.SIGN_KEY + id, Wire.toJson(s)));
        npcs.forEach((id, n) -> out.put(SignBoard.NPC_KEY + id, Wire.toJson(n)));
        return out;
    }

    private synchronized List<SignInfo> list() {
        return signs.values().stream().sorted(Comparator.comparing((SignInfo s) -> s.task).thenComparing(s -> s.target)
                .thenComparingLong(s -> s.createdAt)).toList();
    }

    private void check(String in, String target, String world) {
        for (String task : Arrays.asList(in, target)) {
            if (task == null || !task.matches("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?") || !taskExists.test(task)) {
                throw new NoSuchElementException("task inconnue : " + task);
            }
        }
        if (world == null || world.isBlank() || world.length() > 128) {
            throw new IllegalArgumentException("monde invalide");
        }
    }

    private synchronized NpcInfo createNpc(NpcInfo n) {
        check(n.task, n.target, n.world);
        if (!(Math.abs(n.x) < 3e7 && Math.abs(n.y) < 1e5 && Math.abs(n.z) < 3e7 && Math.abs(n.yaw) <= 360)) {
            throw new IllegalArgumentException("position invalide");
        }
        n.type = n.type == null || n.type.isBlank() ? "VILLAGER" : n.type.trim().toUpperCase(Locale.ROOT);
        if (!n.type.matches("[A-Z_]{1,40}")) {
            throw new IllegalArgumentException("type d'entité invalide");
        }
        n.skin = n.skin == null || n.skin.isBlank() ? null : n.skin.trim();
        if (n.skin != null && !(n.type.equals("MANNEQUIN") && n.skin.matches("[A-Za-z0-9_]{1,16}"))) {
            throw new IllegalArgumentException("skin : pseudo d'un joueur, avec le type mannequin seulement");
        }
        n.id = n.computeId();
        n.createdAt = System.currentTimeMillis();
        Map<String, NpcInfo> next = new TreeMap<>(npcs);
        next.put(n.id, n);
        if (next.size() > MAX_SIGNS) {
            throw new IllegalArgumentException("limite de " + MAX_SIGNS + " PNJ atteinte");
        }
        saveNpcs(next);
        mirror.changed(SignBoard.NPC_KEY + n.id);
        return n;
    }

    private synchronized void removeNpc(String id) {
        Map<String, NpcInfo> next = new TreeMap<>(npcs);
        if (next.remove(id) == null) {
            throw new NoSuchElementException("PNJ inconnu");
        }
        saveNpcs(next);
        mirror.changed(SignBoard.NPC_KEY + id);
    }

    /** Écrit puis applique : rien n'est diffusé qui serait oublié au redémarrage. */
    private void saveNpcs(Map<String, NpcInfo> next) {
        try {
            Path tmp = npcFile.resolveSibling("npcs.json.tmp");
            Files.writeString(tmp, Wire.toJson(next.values()));
            Files.move(tmp, npcFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        npcs.clear();
        npcs.putAll(next);
    }

    private synchronized List<NpcInfo> npcList() {
        return List.copyOf(npcs.values());
    }

    private SignInfo create(SignInfo wanted) {
        check(wanted.task, wanted.target, wanted.world);
        // L'id est recalculé : celui d'une demande venue du jeu n'est pas fiable.
        SignInfo s = new SignInfo(wanted.task, wanted.world, wanted.x, wanted.y, wanted.z, wanted.target);
        synchronized (this) {
            SignInfo previous = signs.get(s.id);
            if (previous == null && signs.size() >= MAX_SIGNS) {
                throw new IllegalArgumentException("limite de " + MAX_SIGNS + " panneaux atteinte");
            }
            s.createdAt = previous == null ? System.currentTimeMillis() : previous.createdAt;
            signs.put(s.id, s);
            save(s.id, previous);
        }
        mirror.changed(SignBoard.SIGN_KEY + s.id);
        return s;
    }

    private void remove(String id) {
        synchronized (this) {
            SignInfo previous = signs.remove(id);
            if (previous == null) {
                throw new NoSuchElementException("panneau inconnu");
            }
            save(id, previous);
        }
        mirror.changed(SignBoard.SIGN_KEY + id);
    }

    /** Écrit la liste ; en cas d'échec, remet l'ancienne valeur pour ne pas diffuser ce qui serait oublié. */
    private void save(String id, SignInfo previous) {
        try {
            Path tmp = file.resolveSibling("signs.json.tmp");
            Files.writeString(tmp, Wire.toJson(signs.values()));
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            if (previous == null) {
                signs.remove(id);
            } else {
                signs.put(id, previous);
            }
            throw new UncheckedIOException(e);
        }
    }

    /** Demande d'un serveur de jeu, qui a déjà vérifié la permission du joueur. Réponse : {@code ok} ou un message d'erreur. */
    private ChannelMessage fromGame(ChannelMessage m) {
        if (!ingame) {
            return m.reply("gestion en jeu désactivée (config.ingame du module signs)");
        }
        try {
            if (m.message.equals("createNpc")) {
                createNpc(m.data(NpcInfo.class));
                return m.reply("ok");
            }
            if (m.message.equals("removeNpc")) {
                removeNpc(m.data(NpcInfo.class).computeId());
                return m.reply("ok");
            }
            SignInfo s = m.data(SignInfo.class);
            switch (m.message) {
                case "create" -> create(s);
                case "remove" -> remove(SignInfo.id(s.task, s.world, s.x, s.y, s.z));
                default -> throw new IllegalArgumentException("action inconnue : " + m.message);
            }
            return m.reply("ok");
        } catch (RuntimeException e) {
            return m.reply(e.getMessage() == null ? "erreur : " + e : e.getMessage());
        }
    }

    // ---- API et CLI ------------------------------------------------------------------------------

    private interface Action {
        Object run(Request r);
    }

    private void routes() {
        route(Method.GET, "signs", READ, r -> list());
        route(Method.POST, "signs", WRITE, r -> create(new SignInfo(r.queryParam("task"), r.queryParam("world"),
                integer(r, "x"), integer(r, "y"), integer(r, "z"), r.queryParam("target"))));
        route(Method.DELETE, "signs/{id}", WRITE, r -> {
            remove(r.pathParam("id"));
            return null;
        });
        route(Method.GET, "npcs", READ, r -> npcList());
        route(Method.POST, "npcs", WRITE, r -> {
            NpcInfo n = new NpcInfo();
            n.task = r.queryParam("task");
            n.target = r.queryParam("target");
            n.world = r.queryParam("world");
            n.x = number(r, "x");
            n.y = number(r, "y");
            n.z = number(r, "z");
            n.yaw = r.queryParam("yaw") == null ? 0 : (float) number(r, "yaw");
            n.type = r.queryParam("type");
            n.skin = r.queryParam("skin");
            return createNpc(n);
        });
        route(Method.DELETE, "npcs/{id}", WRITE, r -> {
            removeNpc(r.pathParam("id"));
            return null;
        });
        command("npcs", "Liste les PNJ", "GET", "npcs");
        command("npc-create", "Place un PNJ", "POST", "npcs",
                new Argument("task", "task des serveurs où il se trouve", true), new Argument("target", "task où il envoie", true),
                new Argument("world", "monde", true), new Argument("x", "x", true), new Argument("y", "y", true),
                new Argument("z", "z", true), new Argument("yaw", "direction du regard, en degrés", false),
                new Argument("type", "entité, VILLAGER par défaut", false),
                new Argument("skin", "pseudo dont un MANNEQUIN prend l'apparence", false));
        command("npc-delete", "Supprime un PNJ", "DELETE", "npcs/{id}", new Argument("id", "voir npcs", true));
        command("list", "Liste les panneaux", "GET", "signs");
        command("create", "Déclare un panneau existant du monde", "POST", "signs",
                new Argument("task", "task des serveurs où il se trouve", true), new Argument("target", "task affichée", true),
                new Argument("world", "monde", true), new Argument("x", "x", true), new Argument("y", "y", true),
                new Argument("z", "z", true));
        command("delete", "Supprime un panneau", "DELETE", "signs/{id}", new Argument("id", "voir list", true));
    }

    /** Erreurs de saisie en 400, objets inconnus en 404 ; {@code null} : 204. */
    private void route(Method method, String path, String permission, Action action) {
        ctx.rest().route(method, path, permission, r -> {
            try {
                Object body = action.run(r);
                return body == null ? Response.status(204, null) : Response.ok(body);
            } catch (IllegalArgumentException e) {
                return Response.status(400, Map.of("error", e.getMessage()));
            } catch (NoSuchElementException e) {
                return Response.status(404, Map.of("error", e.getMessage()));
            }
        });
    }

    private static double number(Request r, String name) {
        try {
            return Double.parseDouble(String.valueOf(r.queryParam(name)).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " : nombre attendu");
        }
    }

    private static int integer(Request r, String name) {
        try {
            return Integer.parseInt(String.valueOf(r.queryParam(name)).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " : nombre entier attendu");
        }
    }

    private void command(String name, String description, String method, String path, Argument... args) {
        ctx.cliCommand(new CliCommand(name, description, List.of(args), method, path));
    }
}

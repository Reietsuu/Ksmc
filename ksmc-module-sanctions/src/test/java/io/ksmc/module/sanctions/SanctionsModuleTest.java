package io.ksmc.module.sanctions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.ksmc.api.module.CliCommand;
import io.ksmc.api.module.ModuleContext;
import io.ksmc.api.module.ModuleDescriptor;
import io.ksmc.api.module.Registry;
import io.ksmc.api.module.RestRoutes;
import io.ksmc.api.module.RestRoutes.Method;
import io.ksmc.api.module.RestRoutes.Response;
import io.ksmc.api.module.ServiceRequest;
import io.ksmc.wire.Wire;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.sanctions.Sanction;
import io.ksmc.wire.sanctions.SanctionRequest;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class SanctionsModuleTest {
    static final String BOB = "11111111-1111-1111-1111-111111111111";
    static final String MOD = "22222222-2222-2222-2222-222222222222";
    static final String ADMIN = "33333333-3333-3333-3333-333333333333";
    static final String PLAYER = "44444444-4444-4444-4444-444444444444";
    @TempDir
    Path dir;
    private final Map<String, String> bucket = new ConcurrentHashMap<>();
    private final Map<String, RestRoutes.Handler> routes = new HashMap<>();
    private final Map<String, String> required = new HashMap<>();
    private final List<CliCommand> commands = new ArrayList<>();
    private volatile Function<ServiceRequest, String> requests;

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, BiFunction<String, Object[], Object> answer) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (p, m, args) -> answer.apply(m.getName(), args));
    }

    @SuppressWarnings("unchecked")
    private SanctionsModule enable() throws Exception {
        ModuleDescriptor descriptor = new ModuleDescriptor();
        descriptor.id = "sanctions";
        KeyValueApi signed = fake(KeyValueApi.class, (m, a) -> switch (m) {
            case "get" -> bucket.containsKey(a[0]) ? new KeyValueApi.Entry((String) a[0],
                    bucket.get(a[0]).getBytes(StandardCharsets.UTF_8), 1) : null;
            case "put" -> {
                bucket.put((String) a[0], new String((byte[]) a[1], StandardCharsets.UTF_8));
                yield 1L;
            }
            case "delete" -> {
                bucket.remove(a[0]);
                yield null;
            }
            default -> null;
        });
        KeyValueApi players = fake(KeyValueApi.class, (m, a) -> {
            if (m.equals("watchWithCurrent")) {
                ((KeyValueApi.Watcher) a[1]).changed(new KeyValueApi.Entry(BOB,
                        ("{\"uuid\":\"" + BOB + "\",\"name\":\"Bob\"}").getBytes(StandardCharsets.UTF_8), 1));
            }
            return null;
        });
        SanctionsModule module = new SanctionsModule();
        module.onEnable(fake(ModuleContext.class, (m, a) -> switch (m) {
            case "descriptor" -> descriptor;
            case "registry" -> fake(Registry.class, (n, b) -> null);
            case "dataDirectory" -> dir;
            case "logger" -> LoggerFactory.getLogger("test");
            case "config" -> config();
            case "signedKv" -> a[0].equals("permissions") ? groups() : signed;
            case "kv" -> players;
            case "serviceRequests" -> {
                requests = (Function<ServiceRequest, String>) a[0];
                yield null;
            }
            case "rest" -> (RestRoutes) (method, path, permission, handler) -> {
                routes.put(method + " " + path, handler);
                required.put(method + " " + path, permission);
            };
            case "cliCommand" -> {
                commands.add((CliCommand) a[0]);
                yield null;
            }
            case "dashboardPage" -> null;
            default -> throw new IllegalStateException(m);
        }));
        await(() -> requests != null && bucket.containsKey("settings"));
        return module;
    }

    private static com.fasterxml.jackson.databind.JsonNode config() {
        try {
            return new ObjectMapper().readTree("{\"warnSteps\": [{\"warnings\": 2, \"action\": \"mute\", \"duration\": \"1h\"}]}");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Bob est modérateur (rang 10), MOD aussi, ADMIN au-dessus. */
    private static KeyValueApi groups() {
        return fake(KeyValueApi.class, (m, a) -> {
            if (m.equals("watchWithCurrent")) {
                KeyValueApi.Watcher w = (KeyValueApi.Watcher) a[1];
                Map<String, String> entries = new java.util.LinkedHashMap<>();
                entries.put("group.joueur", "{\"name\":\"joueur\",\"priority\":0,\"isDefault\":true}");
                entries.put("group.mod", "{\"name\":\"mod\",\"priority\":10}");
                entries.put("group.admin", "{\"name\":\"admin\",\"priority\":20}");
                entries.put("player." + BOB, "{\"uuid\":\"" + BOB + "\",\"groups\":[{\"group\":\"mod\"}]}");
                entries.put("player." + MOD, "{\"uuid\":\"" + MOD + "\",\"groups\":[{\"group\":\"mod\"}]}");
                entries.put("player." + ADMIN, "{\"uuid\":\"" + ADMIN + "\",\"groups\":[{\"group\":\"admin\"}]}");
                entries.forEach((k, v) -> w.changed(new KeyValueApi.Entry(k, v.getBytes(StandardCharsets.UTF_8), 1)));
            }
            return null;
        });
    }

    private SanctionRequest.Reply from(String issuerUuid, SanctionRequest.Action action, Sanction.Type type, String player, String reason) {
        SanctionRequest q = new SanctionRequest();
        q.action = action;
        q.type = type;
        q.player = player;
        q.reason = reason;
        q.issuer = "Eve";
        q.issuerUuid = issuerUuid;
        q.server = "lobby-1";
        return Wire.fromJson(requests.apply(new ServiceRequest("gate-1", "gate", "proxy", Wire.toJson(q))), SanctionRequest.Reply.class);
    }

    @Test
    void staffCannotSanctionTheirPeers() throws Exception {
        SanctionsModule module = enable();
        for (SanctionRequest.Action action : List.of(SanctionRequest.Action.ADD, SanctionRequest.Action.REVOKE)) {
            assertThat(from(MOD, action, Sanction.Type.BAN, "Bob", "x").error).contains("rang");
            assertThat(from(PLAYER, action, Sanction.Type.BAN, "Bob", "x").error).contains("rang");
        }
        assertThat(from(MOD, SanctionRequest.Action.ADD, Sanction.Type.BAN, PLAYER, "x").error).as("joueur ordinaire").isNull();
        assertThat(from(ADMIN, SanctionRequest.Action.ADD, Sanction.Type.BAN, "Bob", "x").error).isNull();
        assertThat(from(null, SanctionRequest.Action.REVOKE, Sanction.Type.BAN, "Bob", null).error).as("console").isNull();
        module.onDisable();
    }

    @Test
    void warningsAddUpAndTriggerTheConfiguredSanction() throws Exception {
        SanctionsModule module = enable();
        assertThat(from(null, SanctionRequest.Action.ADD, Sanction.Type.WARN, "Bob", " ").error).contains("motif");
        assertThat(from(null, SanctionRequest.Action.ADD, Sanction.Type.WARN, "Bob", "spam").sanctions).hasSize(1);
        await(() -> bucket.containsKey("warn." + BOB));
        assertThat(from(null, SanctionRequest.Action.ADD, Sanction.Type.WARN, "Bob", "insultes").sanctions).extracting(s -> s.type)
                .containsExactly(Sanction.Type.WARN, Sanction.Type.MUTE);
        await(() -> bucket.containsKey("mute." + BOB));
        assertThat(bucket.get("mute." + BOB)).contains("2 avertissements").contains("insultes");

        assertThat(call(Method.DELETE, "warnings/{player}", Map.of("player", "Bob"), Map.of()).status()).isEqualTo(200);
        // la clé disparaît un instant avant que l'avertissement précédent la reprenne
        await(() -> bucket.getOrDefault("warn." + BOB, "").contains("spam"));
        assertThat((List<?>) call(Method.GET, "sanctions", Map.of(), Map.of("active", "true")).body()).hasSize(2);
        assertThat(call(Method.DELETE, "warnings/{player}", Map.of("player", "Bob"), Map.of()).status()).isEqualTo(200);
        await(() -> !bucket.containsKey("warn." + BOB));
        assertThat(call(Method.DELETE, "warnings/{player}", Map.of("player", "Bob"), Map.of()).status()).isEqualTo(404);
        module.onDisable();
    }

    @Test
    void reportsReachTheStaffWithoutTheirAuthor() throws Exception {
        SanctionsModule module = enable();
        assertThat(from(null, SanctionRequest.Action.REPORT, null, "Bob", "triche").error).contains("joueurs");
        assertThat(from(BOB, SanctionRequest.Action.REPORT, null, "Bob", "triche").error).contains("toi-même");
        assertThat(from(PLAYER, SanctionRequest.Action.REPORT, null, "Bob", "").error).contains("motif");
        assertThat(from(PLAYER, SanctionRequest.Action.REPORT, null, "bob", "triche").error).isNull();
        assertThat(from(PLAYER, SanctionRequest.Action.REPORT, null, "bob", "encore").error).contains("Attends");
        await(() -> bucket.keySet().stream().anyMatch(k -> k.startsWith("report.")));
        String key = bucket.keySet().stream().filter(k -> k.startsWith("report.")).findFirst().orElseThrow();
        assertThat(bucket.get(key)).contains("Bob", "triche", "lobby-1").doesNotContain("Eve", PLAYER);
        module.onDisable();
        bucket.clear();

        module = enable(); // conservé au redémarrage
        await(() -> bucket.containsKey(key));
        String id = key.substring("report.".length());
        assertThat(call(Method.DELETE, "reports/{id}", Map.of("id", id), Map.of()).status()).isEqualTo(200);
        await(() -> !bucket.containsKey(key));
        assertThat(call(Method.DELETE, "reports/{id}", Map.of("id", id), Map.of()).status()).isEqualTo(404);
        assertThat((List<?>) call(Method.GET, "reports", Map.of(), Map.of()).body()).isEmpty();
        assertThat((List<?>) call(Method.GET, "reports", Map.of(), Map.of("open", "false")).body()).hasSize(1);
        module.onDisable();
    }

    private Response call(Method method, String route, Map<String, String> path, Map<String, String> query) throws Exception {
        Map<String, List<String>> q = new HashMap<>();
        query.forEach((k, v) -> q.put(k, List.of(v)));
        return routes.get(method + " " + route).handle(new RestRoutes.Request(method, route, path, q, Map.of(), "", "admin"));
    }

    private SanctionRequest.Reply ask(String environment, SanctionRequest.Action action, String duration) {
        SanctionRequest q = new SanctionRequest();
        q.action = action;
        q.type = Sanction.Type.BAN;
        q.player = "bob";
        q.duration = duration;
        q.reason = "triche";
        q.issuer = "Alice";
        return Wire.fromJson(requests.apply(new ServiceRequest("gate-1", "gate", environment, Wire.toJson(q))),
                SanctionRequest.Reply.class);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    @Test
    void onlyProxiesMaySanctionAndHistoryRemembersWho() throws Exception {
        SanctionsModule module = enable();
        assertThat(ask("server", SanctionRequest.Action.ADD, null).error).contains("proxy");
        assertThat(ask("proxy", SanctionRequest.Action.ADD, "7x").error).contains("durée");
        assertThat(bucket).containsOnlyKeys("settings");

        SanctionRequest.Reply banned = ask("proxy", SanctionRequest.Action.ADD, "7d");
        assertThat(banned.error).isNull();
        assertThat(banned.sanctions).singleElement().satisfies(s -> assertThat(s.issuer).isEqualTo("Alice (gate-1)"));
        await(() -> bucket.containsKey("ban." + BOB));
        assertThat(bucket.get("ban." + BOB)).contains("triche").doesNotContain("Alice");

        assertThat(ask("proxy", SanctionRequest.Action.REVOKE, null).error).isNull();
        await(() -> !bucket.containsKey("ban." + BOB));
        assertThat(ask("proxy", SanctionRequest.Action.REVOKE, null).error).contains("pas banni");
        assertThat(ask("proxy", SanctionRequest.Action.HISTORY, null).sanctions).singleElement()
                .satisfies(s -> assertThat(s.revokedBy).isEqualTo("Alice (gate-1)"));
        module.onDisable();
    }

    @Test
    void apiManagesSanctionsThatSurviveARestart() throws Exception {
        SanctionsModule module = enable();
        assertThat(call(Method.POST, "mutes", Map.of(), Map.of("player", "inconnu")).status()).isEqualTo(404);
        assertThat(call(Method.POST, "mutes", Map.of(), Map.of("player", "Bob", "duration", "x")).status()).isEqualTo(400);
        assertThat(call(Method.POST, "mutes", Map.of(), Map.of("player", "Bob", "duration", "perm", "reason", "spam")).status())
                .isEqualTo(200);
        module.onDisable();
        bucket.clear();

        module = enable();
        await(() -> bucket.containsKey("mute." + BOB));
        assertThat((List<?>) call(Method.GET, "sanctions", Map.of(), Map.of("player", "BOB", "active", "true")).body()).hasSize(1);
        assertThat(call(Method.DELETE, "mutes/{player}", Map.of("player", BOB), Map.of()).status()).isEqualTo(200);
        assertThat(call(Method.DELETE, "mutes/{player}", Map.of("player", BOB), Map.of()).status()).isEqualTo(404);
        assertThat((List<?>) call(Method.GET, "sanctions", Map.of(), Map.of()).body()).hasSize(1);
        module.onDisable();
    }

    @Test
    void writesNeedTheWritePermissionAndCommandsMatchRoutes() throws Exception {
        SanctionsModule module = enable();
        required.forEach((route, permission) -> assertThat(permission).as(route)
                .isEqualTo(route.startsWith("GET ") ? "sanctions.read" : "sanctions.write"));
        assertThat(commands).hasSize(9).allSatisfy(c -> assertThat(routes).containsKey(c.httpMethod() + " " + c.path()));
        module.onDisable();
    }

    @Test
    void storeReplacesExpiresAndRepairsATornFile() throws Exception {
        AtomicLong now = new AtomicLong(1000);
        List<String> changed = new CopyOnWriteArrayList<>();
        SanctionStore store = new SanctionStore(dir, now::get, changed::add);
        UUID bob = UUID.fromString(BOB);
        Sanction first = store.add(Sanction.Type.BAN, bob, "Bob", 500, "a", "x");
        Sanction second = store.add(Sanction.Type.BAN, bob, null, 1000, "b", "y");
        assertThat(second.player).isEqualTo("Bob");
        assertThat(store.list(bob, true, 10)).extracting(s -> s.id).containsExactly(second.id);
        assertThat(store.list(bob, false, 10)).hasSize(2);
        assertThat(store.published()).containsOnlyKeys("ban." + BOB);

        Files.writeString(dir.resolve(SanctionStore.FILE), "{\"id\":\"coup", StandardOpenOption.APPEND);
        store = new SanctionStore(dir, now::get, changed::add);
        assertThat(store.list(null, false, 10)).extracting(s -> s.id).containsExactlyInAnyOrder(first.id, second.id);
        assertThat(store.uuidOf("BOB")).isEqualTo(bob);

        now.set(2000);
        changed.clear();
        store.expire();
        assertThat(changed).containsExactly("ban." + BOB);
        assertThat(store.published()).isEmpty();
        assertThat(Files.readAllLines(dir.resolve(SanctionStore.FILE))).hasSize(2);
        assertThat(new SanctionStore(dir, now::get, changed::add).published()).isEmpty();
    }
}

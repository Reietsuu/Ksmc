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
            case "config" -> new ObjectMapper().createObjectNode();
            case "signedKv" -> signed;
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
        assertThat(commands).hasSize(5).allSatisfy(c -> assertThat(routes).containsKey(c.httpMethod() + " " + c.path()));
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

package io.ksmc.module.permissions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.ksmc.api.module.CliCommand;
import io.ksmc.api.module.ModuleContext;
import io.ksmc.api.module.ModuleDescriptor;
import io.ksmc.api.module.Registry;
import io.ksmc.api.module.RestRoutes;
import io.ksmc.api.module.RestRoutes.Method;
import io.ksmc.api.module.RestRoutes.Response;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.messaging.MessagingException;
import io.ksmc.wire.messaging.Subscription;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class PermissionsModuleTest {
    private static final String ALICE = "11111111-1111-1111-1111-111111111111";

    @TempDir
    Path dir;
    private final Bucket permissions = new Bucket();
    private final Bucket players = new Bucket();
    private final Map<String, RestRoutes.Handler> routes = new HashMap<>();
    private final Map<String, String> required = new HashMap<>();
    private final List<CliCommand> commands = new ArrayList<>();
    private volatile boolean natsUp = true;

    /** Bucket en mémoire prévenant ses observateurs. */
    static final class Bucket implements KeyValueApi {
        final Map<String, String> values = new ConcurrentHashMap<>();
        final List<Watcher> watchers = new CopyOnWriteArrayList<>();

        void set(String key, String value) {
            if (value == null) {
                values.remove(key);
            } else {
                values.put(key, value);
            }
            watchers.forEach(w -> w.changed(entry(key)));
        }

        private Entry entry(String key) {
            String v = values.get(key);
            return new Entry(key, v == null ? null : v.getBytes(StandardCharsets.UTF_8), 1);
        }

        public Entry get(String key) {
            return values.containsKey(key) ? entry(key) : null;
        }

        public long put(String key, byte[] value) {
            set(key, new String(value, StandardCharsets.UTF_8));
            return 1;
        }

        public long update(String key, byte[] value, long expectedRevision) {
            throw new UnsupportedOperationException();
        }

        public void delete(String key) {
            set(key, null);
        }

        public Subscription watch(String pattern, Watcher watcher) {
            watchers.add(watcher);
            return () -> watchers.remove(watcher);
        }

        public Subscription watchWithCurrent(String pattern, Watcher watcher) {
            values.keySet().forEach(k -> watcher.changed(entry(k)));
            return watch(pattern, watcher);
        }
    }

    /** Seules les méthodes utilisées répondent ; {@code kubernetes()} est absent : arrêt du module sans certitude. */
    private ModuleContext context() {
        ModuleDescriptor descriptor = new ModuleDescriptor();
        descriptor.id = "permissions";
        Registry registry = (Registry) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Registry.class},
                (p, m, args) -> null);
        return (ModuleContext) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {ModuleContext.class},
                (p, m, args) -> switch (m.getName()) {
                    case "descriptor" -> descriptor;
                    case "registry" -> registry;
                    case "dataDirectory" -> dir;
                    case "logger" -> LoggerFactory.getLogger("test");
                    case "namespace" -> "prod";
                    case "signedKv", "kv" -> {
                        if (!natsUp) {
                            throw new MessagingException("Unavailable", "nats");
                        }
                        yield args[0].equals("permissions") ? permissions : players;
                    }
                    case "rest" -> (RestRoutes) (method, path, permission, handler) -> {
                        routes.put(method + " " + path, handler);
                        required.put(method + " " + path, permission);
                    };
                    case "cliCommand" -> commands.add((CliCommand) args[0]) ? null : null;
                    case "dashboardPage" -> null;
                    default -> throw new IllegalStateException(m.getName());
                });
    }

    private Response call(Method method, String route, Map<String, String> path, Map<String, String> query) throws Exception {
        Map<String, List<String>> q = new HashMap<>();
        query.forEach((k, v) -> q.put(k, List.of(v)));
        return routes.get(method + " " + route).handle(new RestRoutes.Request(method, route, path, q, Map.of(), "", "admin"));
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 200 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    @Test
    void groupsAndPlayersArePublishedAndExplained() throws Exception {
        PermissionsModule module = new PermissionsModule();
        module.onEnable(context());
        await(() -> !players.watchers.isEmpty());
        players.set(ALICE, "{\"uuid\":\"" + ALICE + "\",\"name\":\"Alice\"}");
        assertThat(call(Method.PUT, "groups/{group}", Map.of("group", "mod"), Map.of("priority", "10")).status()).isEqualTo(200);
        call(Method.POST, "groups/{group}/permissions", Map.of("group", "mod"), Map.of("permission", "essentials.*"));
        call(Method.POST, "players/{player}/groups/{group}", Map.of("player", "alice", "group", "mod"), Map.of("duration", "1d"));
        await(() -> permissions.values.containsKey("player." + ALICE) && permissions.values.get("group.mod").contains("essentials"));

        JsonNode check = new ObjectMapper().valueToTree(call(Method.GET, "players/{player}/check", Map.of("player", "Alice"),
                Map.of("permission", "essentials.kick")).body());
        assertThat(check.path("result").asText()).isEqualTo("allowed");
        assertThat(check.path("source").asText()).isEqualTo("groupe mod");
        assertThat(check.path("matched").asText()).isEqualTo("essentials.*");

        assertThat(call(Method.POST, "players/{player}/groups/{group}", Map.of("player", "alice", "group", "x"), Map.of()).status())
                .isEqualTo(404);
        assertThat(call(Method.GET, "players/{player}", Map.of("player", "inconnu"), Map.of()).status()).isEqualTo(404);
        assertThat(call(Method.POST, "groups/{group}/permissions", Map.of("group", "mod"), Map.of("permission", "a b")).status())
                .isEqualTo(400);
        module.onDisable();
    }

    @Test
    void alteredEntriesAreRestored() throws Exception {
        PermissionsModule module = new PermissionsModule();
        permissions.values.put("group.old", "{\"name\":\"old\"}"); // reste d'une ancienne installation
        module.onEnable(context());
        call(Method.PUT, "groups/{group}", Map.of("group", "mod"), Map.of());
        await(() -> permissions.values.containsKey("group.mod") && !permissions.values.containsKey("group.old"));
        String genuine = permissions.values.get("group.mod");
        permissions.set("group.mod", null);
        await(() -> genuine.equals(permissions.values.get("group.mod")));
        permissions.set("group.mod", "{\"name\":\"mod\",\"priority\":1000}");
        await(() -> genuine.equals(permissions.values.get("group.mod")));
        module.onDisable();
    }

    @Test
    void stoppingTheControllerKeepsPermissionsOnTheServers() throws Exception {
        PermissionsModule module = new PermissionsModule();
        module.onEnable(context());
        call(Method.PUT, "groups/{group}", Map.of("group", "mod"), Map.of());
        await(() -> permissions.values.containsKey("group.mod"));
        module.onDisable();
        assertThat(permissions.values).containsKey("group.mod");
    }

    @Test
    void aChangeMadeWithoutNatsIsPublishedLater() throws Exception {
        natsUp = false;
        PermissionsModule module = new PermissionsModule();
        module.onEnable(context());
        assertThat(call(Method.PUT, "groups/{group}", Map.of("group", "mod"), Map.of()).status()).isEqualTo(200);
        assertThat(permissions.values).isEmpty();
        natsUp = true;
        await(() -> permissions.values.containsKey("group.mod"));
        module.onDisable();
    }

    @Test
    void writesNeedTheWritePermissionAndCommandsMatchRoutes() {
        PermissionsModule module = new PermissionsModule();
        module.onEnable(context());
        required.forEach((route, permission) -> assertThat(permission).as(route)
                .isEqualTo(route.startsWith("GET ") ? "permissions.read" : "permissions.write"));
        assertThat(commands).isNotEmpty().allSatisfy(c -> assertThat(routes).containsKey(c.httpMethod() + " " + c.path()));
        module.onDisable();
    }
}

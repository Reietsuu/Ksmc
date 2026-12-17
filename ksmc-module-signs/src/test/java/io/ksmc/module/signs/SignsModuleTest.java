package io.ksmc.module.signs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.ksmc.api.module.CliCommand;
import io.ksmc.api.module.ModuleContext;
import io.ksmc.api.module.ModuleDescriptor;
import io.ksmc.api.module.Registry;
import io.ksmc.api.module.RestRoutes;
import io.ksmc.api.module.RestRoutes.Method;
import io.ksmc.api.module.RestRoutes.Response;
import io.ksmc.wire.messaging.ChannelApi;
import io.ksmc.wire.messaging.ChannelMessage;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.messaging.MessagingTransport;
import io.ksmc.wire.signs.NpcInfo;
import io.ksmc.wire.signs.SignInfo;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class SignsModuleTest {
    @TempDir
    Path dir;
    /** Contenu du bucket signé. */
    private final Map<String, String> bucket = new ConcurrentHashMap<>();
    private final Map<String, RestRoutes.Handler> routes = new HashMap<>();
    private final Map<String, String> required = new HashMap<>();
    private final List<CliCommand> commands = new ArrayList<>();
    private volatile ChannelApi.Handler channel;
    private JsonNode config = json("{}");

    private static JsonNode json(String text) {
        try {
            return new ObjectMapper().readTree(text);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, java.util.function.BiFunction<String, Object[], Object> answer) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (p, m, args) -> answer.apply(m.getName(), args));
    }

    private SignsModule enable() {
        ModuleDescriptor descriptor = new ModuleDescriptor();
        descriptor.id = "signs";
        KeyValueApi kv = fake(KeyValueApi.class, (m, a) -> switch (m) {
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
        MessagingTransport messaging = fake(MessagingTransport.class, (m, a) -> fake(ChannelApi.class, (n, b) -> {
            channel = (ChannelApi.Handler) b[1];
            return null;
        }));
        SignsModule module = new SignsModule();
        module.taskExists = List.of("lobby", "bedwars")::contains;
        module.onEnable(fake(ModuleContext.class, (m, a) -> switch (m) {
            case "descriptor" -> descriptor;
            case "registry" -> fake(Registry.class, (n, b) -> null);
            case "dataDirectory" -> dir;
            case "logger" -> LoggerFactory.getLogger("test");
            case "config" -> config;
            case "signedKv" -> kv;
            case "messaging" -> messaging;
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
        return module;
    }

    private Response call(Method method, String route, Map<String, String> path, Map<String, String> query) throws Exception {
        Map<String, List<String>> q = new HashMap<>();
        query.forEach((k, v) -> q.put(k, List.of(v)));
        return routes.get(method + " " + route).handle(new RestRoutes.Request(method, route, path, q, Map.of(), "", "admin"));
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    private String ask(String action, SignInfo sign) {
        return channel.handle(ChannelMessage.of("ksmc-signs", action).data(sign)).message;
    }

    @Test
    void npcsComeFromTheGameOrTheApiAndSurviveARestart() throws Exception {
        SignsModule module = enable();
        await(() -> channel != null && bucket.containsKey("settings"));
        NpcInfo npc = new NpcInfo();
        npc.task = "lobby";
        npc.target = "bedwars";
        npc.world = "world";
        npc.x = 1.5;
        npc.y = 64;
        npc.z = -2.5;
        assertThat(channel.handle(ChannelMessage.of("ksmc-signs", "createNpc").data(npc)).message).isEqualTo("ok");
        String key = "npc." + npc.computeId();
        await(() -> bucket.containsKey(key));
        assertThat(bucket.get(key)).contains("VILLAGER");
        Map<String, String> query = new HashMap<>(Map.of("task", "lobby", "target", "bedwars", "world", "world", "x", "8.5", "y", "64",
                "z", "0", "type", "iron_golem"));
        assertThat(call(Method.POST, "npcs", Map.of(), query).status()).isEqualTo(200);
        query.put("skin", "Notch");
        assertThat(call(Method.POST, "npcs", Map.of(), query).status()).as("skin sans mannequin").isEqualTo(400);
        query.put("type", "mannequin");
        assertThat(call(Method.POST, "npcs", Map.of(), query).status()).isEqualTo(200);
        await(() -> bucket.values().stream().anyMatch(v -> v.contains("Notch")));
        query.put("skin", "pas un pseudo");
        assertThat(call(Method.POST, "npcs", Map.of(), query).status()).isEqualTo(400);
        query.remove("skin");
        query.put("type", "x; y");
        assertThat(call(Method.POST, "npcs", Map.of(), query).status()).isEqualTo(400);
        query.put("x", "NaN");
        assertThat(call(Method.POST, "npcs", Map.of(), query).status()).isEqualTo(400);
        query.put("target", "inconnue");
        assertThat(call(Method.POST, "npcs", Map.of(), query).status()).isEqualTo(404);
        module.onDisable();

        channel = null;
        module = enable();
        await(() -> channel != null);
        assertThat((List<?>) call(Method.GET, "npcs", Map.of(), Map.of()).body()).hasSize(2);
        assertThat(channel.handle(ChannelMessage.of("ksmc-signs", "removeNpc").data(npc)).message).isEqualTo("ok");
        await(() -> !bucket.containsKey(key));
        assertThat(call(Method.DELETE, "npcs/{id}", Map.of("id", npc.computeId()), Map.of()).status()).isEqualTo(404);
        module.onDisable();
    }

    @Test
    void signsComeFromTheGameOrTheApiAndSurviveARestart() throws Exception {
        SignsModule module = enable();
        await(() -> channel != null && bucket.containsKey("settings"));
        SignInfo sign = new SignInfo("lobby", "world", 1, 64, -3, "bedwars");
        String key = "sign." + sign.id;
        assertThat(ask("create", sign)).isEqualTo("ok");
        await(() -> bucket.containsKey(key));
        assertThat(ask("create", new SignInfo("lobby", "world", 1, 64, -3, "inconnue"))).contains("task inconnue");
        Response created = call(Method.POST, "signs", Map.of(),
                Map.of("task", "lobby", "target", "bedwars", "world", "world", "x", "2", "y", "64", "z", "-3"));
        assertThat(created.status()).isEqualTo(200);
        assertThat(call(Method.POST, "signs", Map.of(), Map.of("task", "lobby", "target", "bedwars", "world", "w", "x", "a",
                "y", "1", "z", "1")).status()).isEqualTo(400);
        module.onDisable();
        assertThat(bucket).as("arrêt du controller : panneaux conservés").containsKey(key);

        channel = null;
        module = enable();
        await(() -> channel != null);
        assertThat((List<?>) call(Method.GET, "signs", Map.of(), Map.of()).body()).hasSize(2);
        assertThat(ask("remove", sign)).isEqualTo("ok");
        await(() -> !bucket.containsKey(key));
        assertThat(ask("remove", sign)).contains("inconnu");
        assertThat(call(Method.DELETE, "signs/{id}", Map.of("id", ((SignInfo) created.body()).id), Map.of()).status())
                .isEqualTo(204);
        assertThat(call(Method.DELETE, "signs/{id}", Map.of("id", "x"), Map.of()).status()).isEqualTo(404);
        module.onDisable();
    }

    @Test
    void theIdOfAGameRequestIsNotTrusted() throws Exception {
        SignsModule module = enable();
        await(() -> channel != null);
        SignInfo sign = new SignInfo("lobby", "world", 1, 2, 3, "bedwars");
        String genuine = sign.id;
        sign.id = "../settings";
        assertThat(ask("create", sign)).isEqualTo("ok");
        assertThat((List<?>) call(Method.GET, "signs", Map.of(), Map.of()).body()).singleElement()
                .satisfies(s -> assertThat(((SignInfo) s).id).isEqualTo(genuine));
        module.onDisable();
    }

    @Test
    void settingsAreValidatedAndReloaded() throws Exception {
        config = json("{\"ingame\": false}");
        SignsModule module = enable();
        await(() -> channel != null);
        assertThat(ask("create", new SignInfo("lobby", "world", 1, 2, 3, "bedwars"))).contains("désactivée");
        module.onConfigChanged(json("{\"layouts\": {\"online\": [\"{name}\"]}, \"hiddenStates\": [\"END\"]}"));
        await(() -> bucket.getOrDefault("settings", "").contains("END"));
        assertThat(bucket.get("settings")).contains("{name}").doesNotContain("INGAME");
        module.onConfigChanged(json("{\"blocks\": {\"online\": \"lime\"}}"));
        await(() -> bucket.get("settings").contains("lime"));
        for (String bad : new String[] {"{\"blocks\": {\"open\": \"lime\"}}", "{\"blocks\": {\"online\": \"vert\"}}"}) {
            assertThatThrownBy(() -> module.onConfigChanged(json(bad))).hasMessageContaining("blocks.");
        }
        assertThatThrownBy(() -> module.onConfigChanged(json("{\"layouts\": {\"open\": []}}"))).hasMessageContaining("open");
        assertThatThrownBy(() -> module.onConfigChanged(json("{\"layouts\": {\"full\": [1,2,3,4,5]}}"))).hasMessageContaining("4 lignes");
        module.onDisable();
    }

    @Test
    void writesNeedTheWritePermissionAndCommandsMatchRoutes() {
        SignsModule module = enable();
        required.forEach((route, permission) -> assertThat(permission).as(route)
                .isEqualTo(route.startsWith("GET ") ? "signs.read" : "signs.write"));
        assertThat(commands).isNotEmpty().allSatisfy(c -> assertThat(routes).containsKey(c.httpMethod() + " " + c.path()));
        module.onDisable();
    }
}

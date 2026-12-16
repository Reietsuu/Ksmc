package io.ksmc.module.queue;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.api.module.CliCommand;
import io.ksmc.api.module.DashboardPage;
import io.ksmc.api.module.KsmcModule;
import io.ksmc.api.module.ModuleContext;
import io.ksmc.api.module.RestRoutes.Method;
import io.ksmc.api.module.RestRoutes.Response;
import io.ksmc.api.module.ServiceRequest;
import io.ksmc.api.module.SignedMirror;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.queue.QueueReply;
import io.ksmc.wire.queue.QueueRequest;
import io.ksmc.wire.queue.QueueRequest.Waiting;
import io.ksmc.wire.queue.QueueSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** File d'attente des services pleins : les proxies annoncent leurs joueurs en attente, le module répond qui part et où. */
public final class QueueModule implements KsmcModule {
    static final String READ = "queue.read";

    /** Ligne de l'API et de la CLI. */
    record Place(String task, int position, String player, String uuid, boolean priority, int size, long waitingSeconds) {
    }

    private final QueueBoard board = new QueueBoard(System::currentTimeMillis);
    /** Contenu voulu du bucket signé. */
    private final Map<String, String> entries = new ConcurrentHashMap<>();
    private ModuleContext ctx;
    private SignedMirror mirror;
    private boolean requests;

    @Override
    public void onEnable(ModuleContext context) {
        ctx = context;
        mirror = new SignedMirror(ctx, QueueSettings.BUCKET, () -> entries, () -> {
            if (!requests) {
                ctx.serviceRequests(this::fromProxy);
                requests = true;
            }
            ctx.kv(BridgeSubjects.SERVICES_BUCKET).watchWithCurrent(">", e -> board.service(e.key,
                    e.valueAsString() == null ? null : Wire.fromJson(e.valueAsString(), ServiceInfo.class)));
        });
        onConfigChanged(ctx.config());
        ctx.rest().route(Method.GET, "queues", READ, r -> Response.ok(places()));
        ctx.dashboardPage(new DashboardPage("File d'attente", "users", "web/queue.js"));
        ctx.cliCommand(new CliCommand("list", "Joueurs en attente", List.of(), "GET", "queues"));
        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("ksmc-queue").factory());
        ctx.registry().onDisable(timer::shutdownNow);
        timer.scheduleWithFixedDelay(this::publishWaiting, 5, 5, TimeUnit.SECONDS); // file d'un proxy disparu
        mirror.start();
    }

    @Override
    public void onDisable() {
        mirror.stop();
    }

    /** {@code positionMessage}, {@code sendingMessage}, {@code closedStates} et {@code waitingTask} ; une erreur garde les réglages précédents. */
    @Override
    public void onConfigChanged(JsonNode config) {
        QueueSettings s = new QueueSettings();
        s.positionMessage = config.path("positionMessage").asText(s.positionMessage);
        s.sendingMessage = config.path("sendingMessage").asText(s.sendingMessage);
        s.waitingTask = config.path("waitingTask").asText("").isBlank() ? null : config.get("waitingTask").asText().trim();
        if (config.has("closedStates")) {
            if (!config.get("closedStates").isArray()) {
                throw new IllegalArgumentException("closedStates : liste attendue");
            }
            s.closedStates = new ArrayList<>();
            config.get("closedStates").forEach(state -> s.closedStates.add(state.asText()));
        }
        board.settings(s);
        entries.put(QueueSettings.SETTINGS_KEY, Wire.toJson(s));
        mirror.changed(QueueSettings.SETTINGS_KEY);
    }

    private String fromProxy(ServiceRequest r) {
        QueueRequest q = r.fromProxy() ? Wire.fromJson(r.body(), QueueRequest.class) : null;
        if (q == null || q.waiting == null) {
            return Wire.toJson(new QueueReply());
        }
        QueueReply reply = board.update(r.service(), q);
        publishWaiting();
        return Wire.toJson(reply);
    }

    /** Signale aux proxies les tasks qui ont une file ; écrit seulement quand une file apparaît ou disparaît. */
    private synchronized void publishWaiting() {
        Set<String> waiting = board.waitingTasks();
        for (String key : List.copyOf(entries.keySet())) {
            if (key.startsWith(QueueSettings.WAITING_KEY)
                    && !waiting.contains(key.substring(QueueSettings.WAITING_KEY.length()))) {
                entries.remove(key);
                mirror.changed(key);
            }
        }
        for (String task : waiting) {
            if (entries.putIfAbsent(QueueSettings.WAITING_KEY + task, "true") == null) {
                mirror.changed(QueueSettings.WAITING_KEY + task);
            }
        }
    }

    private List<Place> places() {
        long now = System.currentTimeMillis();
        List<Place> out = new ArrayList<>();
        board.queues().forEach((task, queue) -> {
            for (int i = 0; i < queue.size(); i++) {
                Waiting w = queue.get(i);
                out.add(new Place(task, i + 1, w.name, w.uuid, w.priority, Math.max(1, w.size), Math.max(0, (now - w.since) / 1000)));
            }
        });
        return out;
    }
}

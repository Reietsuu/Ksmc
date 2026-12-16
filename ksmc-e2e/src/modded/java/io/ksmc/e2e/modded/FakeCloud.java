package io.ksmc.e2e.modded;

import io.ksmc.messaging.nats.NatsMessaging;
import io.ksmc.wire.messaging.Identity;
import io.ksmc.wire.messaging.SignedValue;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;

/** NATS et données signées que le controller publierait : Bob modérateur, Admin opérateur sans {@code /gamemode}, Eve muette. */
final class FakeCloud implements AutoCloseable {
    private static final String BOB = "00000000-0000-0000-0000-000000000001";
    private static final String ADMIN = "00000000-0000-0000-0000-000000000002";
    private static final String EVE = "00000000-0000-0000-0000-000000000003";

    private final GenericContainer<?> nats = new GenericContainer<>("nats:2.11-alpine").withCommand("-js").withExposedPorts(4222);
    private final KeyPair keys;
    private final NatsMessaging controller;
    private final String url;
    private long at = System.currentTimeMillis();

    FakeCloud() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        keys = g.generateKeyPair();
        nats.start();
        url = "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222);
        controller = NatsMessaging.connect(Identity.controller("prod"), url, null, null);
        for (String bucket : List.of("services", "players", "permissions", "signs", "sanctions", "queue", "tablist", "party")) {
            controller.ensureBucket(bucket, Duration.ZERO);
        }
        put("permissions", "group.modo", group("modo", "minecraft.command.kick", true, "minecraft.command.execute", true,
                "minecraft.command.teleport", true, "minecraft.command.me", false, "ksmctest.a.home", true, "ksmctest.a.home.x", true,
                "ksmctest.a.secret", false, "ksmctest.a.secret.x", false));
        put("permissions", "group.admin", group("admin", "minecraft.command.op", true, "minecraft.command.gamemode", false));
        put("permissions", "player." + BOB, player(BOB, "Bob", "{\"group\":\"modo\",\"expiresAt\":0}"));
        put("permissions", "player." + ADMIN, player(ADMIN, "Admin", "{\"group\":\"admin\",\"expiresAt\":0}"));
        put("sanctions", "settings", "{}");
        put("sanctions", "mute." + EVE, "{\"id\":\"abc\",\"type\":\"MUTE\",\"uuid\":\"" + EVE + "\",\"reason\":\"MOTIF-TEST\",\"expiresAt\":0}");
    }

    Map<String, String> environment() {
        return Map.of("KSMC_NAMESPACE", "prod", "KSMC_SERVICE", "mod-1", "KSMC_TASK", "mod", "KSMC_ENVIRONMENT", "server",
                "KSMC_NATS_URL", url, "KSMC_SIGNING_KEY", Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
    }

    void removeBobFromGroup() throws Exception {
        at++;
        put("permissions", "player." + BOB, player(BOB, "Bob", ""));
    }

    private void put(String bucket, String key, String json) throws Exception {
        controller.keyValue(bucket).put(key, SignedValue.sign(keys.getPrivate(), bucket, key, json, at).getBytes(StandardCharsets.UTF_8));
    }

    private static String group(String name, Object... permissions) {
        StringBuilder out = new StringBuilder("{\"name\":\"" + name + "\",\"priority\":10,\"inherits\":[],\"permissions\":[");
        for (int i = 0; i < permissions.length; i += 2) {
            out.append(i == 0 ? "" : ",").append("{\"permission\":\"").append(permissions[i]).append("\",\"value\":")
                    .append(permissions[i + 1]).append(",\"expiresAt\":0}");
        }
        return out.append("]}").toString();
    }

    private static String player(String uuid, String name, String groups) {
        return "{\"uuid\":\"" + uuid + "\",\"name\":\"" + name + "\",\"groups\":[" + groups + "],\"permissions\":[]}";
    }

    @Override
    public void close() {
        controller.close();
        nats.stop();
    }
}

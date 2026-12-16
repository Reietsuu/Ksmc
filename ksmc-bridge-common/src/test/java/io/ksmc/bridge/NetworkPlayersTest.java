package io.ksmc.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import io.ksmc.wire.messaging.KeyValueApi;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class NetworkPlayersTest {
    private final AtomicLong now = new AtomicLong();
    private final NetworkPlayers players = new NetworkPlayers(now::get);

    private void put(String uuid, String json) {
        players.apply(new KeyValueApi.Entry(uuid, json == null ? null : json.getBytes(StandardCharsets.UTF_8), 1));
    }

    @Test
    void followsTheBucketAndDropsEntriesNobodyRefreshes() {
        put("u1", "{\"uuid\":\"u1\",\"name\":\"Ana\",\"proxy\":\"proxy-1\"}");
        put("u2", "{\"uuid\":\"u2\",\"name\":\"Bob\",\"proxy\":\"proxy-2\"}");
        put("u3", "pas du JSON {");
        assertThat(players.all()).extracting(p -> p.name).containsExactlyInAnyOrder("Ana", "Bob");

        now.addAndGet(TimeUnit.SECONDS.toNanos(20));
        put("u1", "{\"uuid\":\"u1\",\"name\":\"Ana\",\"proxy\":\"proxy-1\",\"server\":\"lobby-1\"}");
        now.addAndGet(TimeUnit.SECONDS.toNanos(11)); // proxy-2 a disparu : le cloud n'annonce pas l'expiration
        assertThat(players.all()).extracting(p -> p.server).containsExactly("lobby-1");

        put("u1", null);
        assertThat(players.all()).isEmpty();
    }
}

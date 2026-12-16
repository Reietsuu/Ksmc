package io.ksmc.controller.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ksmc.api.spi.ResolverContext;
import java.io.IOException;
import java.time.Clock;
import org.junit.jupiter.api.Test;

class GeyserPluginsTest {

    @Test
    void installsGeyserAndFloodgateForTheProxyFamily() throws Exception {
        ResolverContext http = url -> url.contains("/geyser/")
                ? "{\"version\":\"2.12.2\",\"build\":1338,\"downloads\":{\"bungeecord\":{\"name\":\"Geyser-BungeeCord.jar\",\"sha256\":\"aa\"}}}"
                : "{\"version\":\"2.2.5\",\"build\":141,\"downloads\":{\"bungee\":{\"name\":\"floodgate-bungee.jar\",\"sha256\":\"bb\"}}}";
        GeyserPlugins plugins = new GeyserPlugins(http, Clock.systemUTC());
        assertThat(plugins.forFamily("bungeecord")).extracting(p -> p.target() + " " + p.sha256())
                .containsExactly("plugins/Geyser-BungeeCord.jar aa", "plugins/floodgate-bungee.jar bb");
        assertThat(plugins.forFamily("bungeecord").getFirst().url())
                .isEqualTo(GeyserPlugins.API + "/geyser/versions/2.12.2/builds/1338/downloads/bungeecord");
        assertThat(plugins.forFamily("paper")).isEmpty();
        assertThatThrownBy(() -> plugins.forFamily("velocity")).isInstanceOf(IOException.class);
    }
}

package io.ksmc.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class MetricsRegistryTest {
    final List<String> warnings = new CopyOnWriteArrayList<>();
    final MetricsRegistry registry = new MetricsRegistry(warnings::add);

    @Test
    void counterIncrementedThreeTimes() {
        Metrics.Counter games = registry.forPlugin("bedwars").counter("games");
        games.increment();
        games.increment();
        games.increment();
        MetricsRegistry.Sample s = registry.samples().get(0);
        assertThat(s.name).isEqualTo("ksmc_plugin_bedwars_games");
        assertThat(s.type).isEqualTo(MetricsRegistry.Type.COUNTER);
        assertThat(s.value).isEqualTo(3);
    }

    @Test
    void sameNameAndTagsGiveTheSameInstance() {
        Metrics m = registry.forPlugin("bedwars");
        assertThat(registry.forPlugin("bedwars")).isSameAs(m);
        assertThat(m.counter("kills", "map", "a", "team", "red")).isSameAs(m.counter("kills", "team", "red", "map", "a"));
        assertThat(m.counter("kills", "map", "b")).isNotSameAs(m.counter("kills", "map", "a"));
        assertThat(m.timer("round")).isSameAs(m.timer("round"));
    }

    @Test
    void invalidNamesAreRefusedWithTheExpectedFormat() {
        assertThatThrownBy(() -> registry.forPlugin("bedwars").counter("Games-Played"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("[a-z][a-z0-9_]*");
        assertThatThrownBy(() -> registry.forPlugin("Bed-Wars")).hasMessageContaining("[a-z][a-z0-9_]*");
        assertThatThrownBy(() -> registry.forPlugin("p").counter("c", "map")).hasMessageContaining("paires");
        assertThatThrownBy(() -> registry.forPlugin("p").counter("c", "service", "x")).hasMessageContaining("étiquette invalide");
        assertThatThrownBy(() -> registry.forPlugin("p").counter("c", "a", "1", "a", "2")).hasMessageContaining("double");
        assertThatThrownBy(() -> registry.forPlugin("p").counter("c").increment(-1)).hasMessageContaining("augmenter");
    }

    @Test
    void oneTypePerName() {
        registry.forPlugin("p").counter("x");
        assertThatThrownBy(() -> registry.forPlugin("p").timer("x", "a", "b")).hasMessageContaining("COUNTER");
    }

    @Test
    void timersCountAndSumSeconds() {
        Metrics.Timer t = registry.forPlugin("p").timer("load", "world", "lobby");
        t.record(Duration.ofMillis(1500));
        t.record(500, TimeUnit.MILLISECONDS);
        MetricsRegistry.Sample s = registry.samples().get(0);
        assertThat(s.count).isEqualTo(2);
        assertThat(s.sum).isEqualTo(2.0);
        assertThat(s.tags).isEqualTo(Map.of("world", "lobby"));
    }

    @Test
    void gaugesAreReadAtSampleTimeAndAFailingGaugeIsSkippedAndLoggedOnce() {
        int[] players = {4};
        Metrics m = registry.forPlugin("p");
        m.gauge("players", () -> players[0]);
        m.gauge("broken", () -> {
            throw new IllegalStateException("boom");
        });
        m.gauge("unknown", () -> null);
        players[0] = 7;
        assertThat(registry.samples()).extracting(s -> s.name + "=" + s.value).containsExactly("ksmc_plugin_p_players=7.0");
        registry.samples();
        assertThat(warnings).hasSize(1).first().asString().contains("ksmc_plugin_p_broken").contains("boom");
        m.gauge("players", () -> 9);
        assertThat(registry.samples().get(0).value).isEqualTo(9);
    }

    @Test
    void samplesAreSortedByNameThenTagsAndTagValuesCannotCollide() {
        Metrics m = registry.forPlugin("p");
        m.counter("b").increment();
        m.counter("a", "k", "2").increment();
        m.counter("a", "k", "1").increment();
        m.counter("c", "k", "1, l=2").increment();
        m.counter("c", "k", "1", "l", "2").increment(2);
        assertThat(registry.samples()).extracting(s -> s.name + s.tags + s.value).containsExactly(
                "ksmc_plugin_p_a{k=1}1.0", "ksmc_plugin_p_a{k=2}1.0", "ksmc_plugin_p_b{}1.0",
                "ksmc_plugin_p_c{k=1, l=2}2.0", "ksmc_plugin_p_c{k=1, l=2}1.0");
        assertThat(registry.samples().get(3).tags).hasSize(2);
        assertThat(registry.samples().get(4).tags).isEqualTo(Map.of("k", "1, l=2"));
    }

    @Test
    void oldBridgesAnswerWithAnExplicitError() {
        KsmcPluginApi old = (KsmcPluginApi) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {KsmcPluginApi.class}, (proxy, method, args) -> {
                    if (method.isDefault()) {
                        return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, args);
                    }
                    throw new AssertionError(method.getName());
                });
        assertThatThrownBy(() -> old.metrics("p")).isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("1.1.0");
    }
}

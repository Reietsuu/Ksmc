package io.ksmc.plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Registre des métriques de plugins d'un service. Réservé au bridge Ksmc : les plugins passent par
 * {@link KsmcPluginApi#metrics(String)}. Thread-safe.
 */
public final class MetricsRegistry {
    /** Préfixe de tous les noms. */
    public static final String PREFIX = "ksmc_plugin_";
    static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]*");
    static final Pattern TAG = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");
    /** Étiquettes ajoutées à l'exposition par le service : interdites aux plugins. */
    static final List<String> RESERVED_TAGS = java.util.Arrays.asList("namespace", "service", "task");

    public enum Type { COUNTER, GAUGE, TIMER }

    /** Valeur d'une série à un instant ; {@code count}/{@code sum} (secondes) pour les timers, sinon {@code value}. */
    public static final class Sample {
        /** Nom complet sans suffixe ({@code ksmc_plugin_<plugin>_<name>}). */
        public final String name;
        public final Type type;
        /** Étiquettes triées par clé. */
        public final Map<String, String> tags;
        public final double value;
        public final long count;
        public final double sum;

        Sample(String name, Type type, Map<String, String> tags, double value, long count, double sum) {
            this.name = name;
            this.type = type;
            this.tags = tags;
            this.value = value;
            this.count = count;
            this.sum = sum;
        }
    }

    private final Consumer<String> warn;
    private final ConcurrentMap<String, Metrics> plugins = new ConcurrentHashMap<String, Metrics>();
    private final ConcurrentMap<String, Type> types = new ConcurrentHashMap<String, Type>();
    private final ConcurrentMap<String, Series> series = new ConcurrentHashMap<String, Series>();
    private final ConcurrentMap<String, Boolean> warned = new ConcurrentHashMap<String, Boolean>();

    /** @param warn reçoit les avertissements (jauge qui échoue), une fois par série */
    public MetricsRegistry(Consumer<String> warn) {
        this.warn = warn;
    }

    /** Métriques du plugin {@code plugin} (même instance à chaque appel). */
    public Metrics forPlugin(String plugin) {
        if (plugin == null || !NAME.matcher(plugin).matches()) {
            throw new IllegalArgumentException("identifiant de plugin invalide « " + plugin
                    + " » : attendu [a-z][a-z0-9_]* (ex. bedwars)");
        }
        Metrics m = plugins.get(plugin);
        if (m == null) {
            Metrics created = new PluginMetrics(PREFIX + plugin + "_");
            m = plugins.putIfAbsent(plugin, created);
            if (m == null) {
                m = created;
            }
        }
        return m;
    }

    /** Valeurs actuelles, triées par nom puis étiquettes ; les jauges sont lues maintenant. */
    public List<Sample> samples() {
        List<Sample> out = new ArrayList<Sample>();
        for (Series s : new TreeMap<String, Series>(series).values()) {
            Sample sample = s.sample();
            if (sample != null) {
                out.add(sample);
            }
        }
        return out;
    }

    private abstract class Series {
        final String name;
        final Map<String, String> tags;
        final String key;

        Series(String name, Map<String, String> tags, String key) {
            this.name = name;
            this.tags = tags;
            this.key = key;
        }

        abstract Sample sample();
    }

    private final class CounterSeries extends Series implements Metrics.Counter {
        private final DoubleAdder total = new DoubleAdder();

        CounterSeries(String name, Map<String, String> tags, String key) {
            super(name, tags, key);
        }

        public void increment() {
            increment(1);
        }

        public void increment(double amount) {
            if (!(amount >= 0) || Double.isInfinite(amount)) {
                throw new IllegalArgumentException("un compteur ne peut qu'augmenter : " + amount);
            }
            total.add(amount);
        }

        Sample sample() {
            return new Sample(name, Type.COUNTER, tags, total.sum(), 0, 0);
        }
    }

    private final class GaugeSeries extends Series {
        volatile Supplier<? extends Number> value;

        GaugeSeries(String name, Map<String, String> tags, String key, Supplier<? extends Number> value) {
            super(name, tags, key);
            this.value = value;
        }

        Sample sample() {
            double v;
            try {
                Number n = value.get();
                if (n == null) {
                    return null;
                }
                v = n.doubleValue();
            } catch (RuntimeException e) {
                if (warned.putIfAbsent(key, Boolean.TRUE) == null) {
                    warn.accept("[ksmc] jauge " + name + tags + " ignorée : " + e);
                }
                return null;
            }
            return Double.isNaN(v) ? null : new Sample(name, Type.GAUGE, tags, v, 0, 0);
        }
    }

    private final class TimerSeries extends Series implements Metrics.Timer {
        private long count;
        private double sum;

        TimerSeries(String name, Map<String, String> tags, String key) {
            super(name, tags, key);
        }

        public void record(Duration duration) {
            if (duration.isNegative()) {
                throw new IllegalArgumentException("durée négative : " + duration);
            }
            add(duration.getSeconds() + duration.getNano() / 1e9);
        }

        public void record(long amount, TimeUnit unit) {
            if (amount < 0) {
                throw new IllegalArgumentException("durée négative : " + amount + " " + unit);
            }
            add(unit.toNanos(amount) / 1e9);
        }

        private synchronized void add(double seconds) {
            count++;
            sum += seconds;
        }

        synchronized Sample sample() {
            return new Sample(name, Type.TIMER, tags, 0, count, sum);
        }
    }

    private final class PluginMetrics implements Metrics {
        private final String prefix;

        PluginMetrics(String prefix) {
            this.prefix = prefix;
        }

        public Counter counter(String name, String... tags) {
            return (CounterSeries) register(name, Type.COUNTER, tags, null);
        }

        public void gauge(String name, Supplier<? extends Number> value, String... tags) {
            if (value == null) {
                throw new IllegalArgumentException("jauge " + name + " : fournisseur de valeur absent");
            }
            register(name, Type.GAUGE, tags, value);
        }

        public Timer timer(String name, String... tags) {
            return (TimerSeries) register(name, Type.TIMER, tags, null);
        }

        private Series register(String name, Type type, String[] tags, Supplier<? extends Number> gauge) {
            if (name == null || !NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("nom de métrique invalide « " + name
                        + " » : attendu [a-z][a-z0-9_]* (ex. games_played)");
            }
            String full = prefix + name;
            Map<String, String> sorted = tags(full, tags);
            Type known = types.putIfAbsent(full, type);
            if (known != null && known != type) {
                throw new IllegalArgumentException("métrique " + full + " déjà déclarée comme " + known);
            }
            String key = key(full, sorted);
            Series s = series.get(key);
            if (s == null) {
                Series created = type == Type.COUNTER ? new CounterSeries(full, sorted, key)
                        : type == Type.TIMER ? new TimerSeries(full, sorted, key)
                        : new GaugeSeries(full, sorted, key, gauge);
                s = series.putIfAbsent(key, created);
                if (s == null) {
                    return created;
                }
            }
            if (gauge != null) {
                ((GaugeSeries) s).value = gauge;
            }
            return s;
        }
    }

    /** Clé de série sans ambiguïté (les valeurs d'étiquettes peuvent contenir n'importe quel caractère imprimable). */
    static String key(String name, Map<String, String> tags) {
        StringBuilder b = new StringBuilder(name);
        for (Map.Entry<String, String> e : tags.entrySet()) {
            b.append('\0').append(e.getKey()).append('\0').append(e.getValue());
        }
        return b.toString();
    }

    static Map<String, String> tags(String metric, String[] tags) {
        if (tags == null || tags.length == 0) {
            return Collections.emptyMap();
        }
        if (tags.length % 2 != 0) {
            throw new IllegalArgumentException("métrique " + metric + " : étiquettes en paires clé/valeur attendues");
        }
        TreeMap<String, String> out = new TreeMap<String, String>();
        for (int i = 0; i < tags.length; i += 2) {
            String k = tags[i];
            String v = tags[i + 1];
            if (k == null || !TAG.matcher(k).matches() || k.startsWith("__") || RESERVED_TAGS.contains(k)) {
                throw new IllegalArgumentException("métrique " + metric + " : étiquette invalide « " + k
                        + " » (attendu [a-zA-Z_][a-zA-Z0-9_]*, ni __*, ni namespace/service/task)");
            }
            if (v == null) {
                throw new IllegalArgumentException("métrique " + metric + " : valeur absente pour l'étiquette " + k);
            }
            if (out.put(k, v) != null) {
                throw new IllegalArgumentException("métrique " + metric + " : étiquette " + k + " en double");
            }
        }
        return Collections.unmodifiableMap(out);
    }
}

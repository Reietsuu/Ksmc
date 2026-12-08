package io.ksmc.wrapper;

import io.ksmc.wire.bridge.MetricSample;
import io.ksmc.wire.bridge.ServiceReport;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Métriques Prometheus du service ({@code /metrics} du port de santé), écrites à la main (wrapper Java 8 sans
 * dépendance) : état du process, uptime, et — si le bridge est installé — joueurs, TPS, mémoire et GC de la JVM du
 * serveur d'après le dernier rapport du bridge, ainsi que les métriques des plugins ({@code ksmc_plugin_*}).
 */
final class ServiceMetrics {
    /** Au-delà, le rapport du bridge est jugé périmé et ses valeurs ne sont plus exposées. */
    static final long STALE_MILLIS = 60000;
    /** Séries de plugins exposées au plus (les suivantes, dans l'ordre nom puis étiquettes, sont écartées). */
    static final int MAX_PLUGIN_SERIES = 1000;
    static final Pattern PLUGIN_NAME = Pattern.compile("ksmc_plugin_[a-z][a-z0-9_]*");
    static final Pattern TAG = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

    private final String labels;
    private final String baseLabels;
    private final long startedAt;
    private volatile ServiceReport last;
    private volatile long lastAt;

    ServiceMetrics(String namespace, String service, String task, long startedAt) {
        this.labels = "{" + baseLabels(namespace, service, task) + "}";
        this.baseLabels = baseLabels(namespace, service, task);
        this.startedAt = startedAt;
    }

    void update(ServiceReport report, long now) {
        last = report;
        lastAt = now;
    }

    String render(boolean alive, long now) {
        StringBuilder out = new StringBuilder();
        gauge(out, "ksmc_service_up", "1 si le process du serveur tourne", alive ? 1 : 0);
        gauge(out, "ksmc_service_uptime_seconds", "Temps depuis le lancement du serveur",
                (now - startedAt) / 1000.0);
        ServiceReport r = last;
        boolean fresh = r != null && now - lastAt <= STALE_MILLIS;
        gauge(out, "ksmc_service_bridge_connected", "1 si un rapport récent du bridge est disponible", fresh ? 1 : 0);
        if (!fresh) {
            return out.toString();
        }
        gauge(out, "ksmc_service_players", "Joueurs connectés", r.onlinePlayers);
        gauge(out, "ksmc_service_max_players", "Joueurs maximum", r.maxPlayers);
        if (r.tps != null) {
            gauge(out, "ksmc_service_tps", "Ticks par seconde du serveur", r.tps);
        }
        if (r.heapUsedBytes != null) {
            gauge(out, "ksmc_service_jvm_heap_used_bytes", "Tas JVM utilisé", r.heapUsedBytes);
        }
        if (r.heapMaxBytes != null) {
            gauge(out, "ksmc_service_jvm_heap_max_bytes", "Tas JVM maximal", r.heapMaxBytes);
        }
        if (r.gcCount != null) {
            counter(out, "ksmc_service_jvm_gc_collections_total", "Collectes GC", r.gcCount);
        }
        if (r.gcTimeMillis != null) {
            counter(out, "ksmc_service_jvm_gc_seconds_total", "Temps passé en GC", r.gcTimeMillis / 1000.0);
        }
        plugins(out, r);
        return out.toString();
    }

    private void gauge(StringBuilder out, String name, String help, double value) {
        metric(out, name, help, "gauge", value);
    }

    private void counter(StringBuilder out, String name, String help, double value) {
        metric(out, name, help, "counter", value);
    }

    private void metric(StringBuilder out, String name, String help, String type, double value) {
        out.append("# HELP ").append(name).append(' ').append(help).append('\n');
        out.append("# TYPE ").append(name).append(' ').append(type).append('\n');
        out.append(name).append(labels).append(' ').append(format(value)).append('\n');
    }

    static String baseLabels(String namespace, String service, String task) {
        return "namespace=\"" + escape(namespace) + "\",service=\"" + escape(service) + "\",task=\"" + escape(task) + "\"";
    }

    /** Une série prête à écrire : famille (nom exposé, sans {@code _count}/{@code _sum}), type et étiquettes. */
    private static final class Series {
        final String family;
        final String type;
        final String labels;
        final MetricSample sample;

        Series(String family, String type, String labels, MetricSample sample) {
            this.family = family;
            this.type = type;
            this.labels = labels;
            this.sample = sample;
        }
    }

    /**
     * Métriques des plugins : compteurs {@code <nom>_total}, jauges {@code <nom>}, timers en résumé
     * {@code <nom>_seconds_count}/{@code _sum}. Les séries mal formées (bridge modifié) sont ignorées.
     */
    private void plugins(StringBuilder out, ServiceReport r) {
        TreeMap<String, Series> sorted = new TreeMap<String, Series>();
        int invalid = 0;
        if (r.metrics != null) {
            for (MetricSample m : r.metrics) {
                Series s = series(m);
                if (s == null || sorted.put(s.family + '\0' + s.labels, s) != null) {
                    invalid++;
                }
            }
        }
        Map<String, String> familyTypes = new HashMap<String, String>();
        List<Series> kept = new ArrayList<Series>();
        int dropped = Math.max(0, r.metricsDropped);
        for (Series s : sorted.values()) {
            String known = familyTypes.get(s.family);
            if (known != null && !known.equals(s.type)) {
                invalid++;
            } else if (kept.size() >= MAX_PLUGIN_SERIES) {
                dropped++;
            } else {
                familyTypes.put(s.family, s.type);
                kept.add(s);
            }
        }
        if (r.metrics == null && dropped == 0) {
            return;
        }
        gauge(out, "ksmc_service_plugin_series_dropped", "Séries de plugins écartées au-delà de la limite", dropped);
        if (invalid > 0) {
            gauge(out, "ksmc_service_plugin_series_invalid", "Séries de plugins mal formées ignorées", invalid);
        }
        String family = null;
        for (Series s : kept) {
            if (!s.family.equals(family)) {
                family = s.family;
                out.append("# HELP ").append(family).append(" Métrique de plugin\n");
                out.append("# TYPE ").append(family).append(' ').append(s.type).append('\n');
            }
            MetricSample m = s.sample;
            if ("summary".equals(s.type)) {
                out.append(family).append("_count{").append(s.labels).append("} ").append(exact(m.count)).append('\n');
                out.append(family).append("_sum{").append(s.labels).append("} ").append(exact(m.sum)).append('\n');
            } else {
                out.append(family).append('{').append(s.labels).append("} ").append(exact(m.value)).append('\n');
            }
        }
    }

    private Series series(MetricSample m) {
        if (m == null || m.name == null || !PLUGIN_NAME.matcher(m.name).matches()) {
            return null;
        }
        String family;
        String type;
        if (MetricSample.COUNTER.equals(m.type) && m.value != null) {
            family = m.name + "_total";
            type = "counter";
        } else if (MetricSample.GAUGE.equals(m.type) && m.value != null) {
            family = m.name;
            type = "gauge";
        } else if (MetricSample.TIMER.equals(m.type) && m.count != null && m.sum != null) {
            family = m.name + "_seconds";
            type = "summary";
        } else {
            return null;
        }
        StringBuilder labels = new StringBuilder(baseLabels);
        Map<String, String> tags = m.tags == null ? Collections.<String, String>emptyMap() : new TreeMap<String, String>(m.tags);
        for (Map.Entry<String, String> t : tags.entrySet()) {
            String k = t.getKey();
            if (k == null || !TAG.matcher(k).matches() || k.startsWith("__") || "namespace".equals(k)
                    || "service".equals(k) || "task".equals(k) || t.getValue() == null) {
                return null;
            }
            labels.append(',').append(k).append("=\"").append(escape(t.getValue())).append('"');
        }
        return new Series(family, type, labels.toString(), m);
    }

    /** Valeur exacte au format texte Prometheus (pas d'arrondi : les sommes de timers peuvent être petites). */
    static String exact(double v) {
        if (Double.isNaN(v)) {
            return "NaN";
        }
        if (Double.isInfinite(v)) {
            return v > 0 ? "+Inf" : "-Inf";
        }
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            return String.valueOf((long) v);
        }
        return String.valueOf(v);
    }

    static String format(double v) {
        if (v == Math.rint(v) && !Double.isInfinite(v) && Math.abs(v) < 1e15) {
            return String.valueOf((long) v);
        }
        return String.format(Locale.ROOT, "%.3f", v);
    }

    static String escape(String v) {
        return v == null ? "" : v.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }
}

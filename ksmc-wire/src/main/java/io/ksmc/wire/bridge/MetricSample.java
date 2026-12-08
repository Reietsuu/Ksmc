package io.ksmc.wire.bridge;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Valeur d'une métrique de plugin dans un {@link ServiceReport}. {@code name} est complet et sans suffixe
 * ({@code ksmc_plugin_<plugin>_<name>}) ; {@code value} pour {@code counter}/{@code gauge}, {@code count} et
 * {@code sum} (secondes) pour {@code timer}.
 */
public class MetricSample {
    public static final String COUNTER = "counter";
    public static final String GAUGE = "gauge";
    public static final String TIMER = "timer";

    public String name;
    public String type;
    public Map<String, String> tags = new LinkedHashMap<String, String>();
    public Double value;
    public Long count;
    public Double sum;
}

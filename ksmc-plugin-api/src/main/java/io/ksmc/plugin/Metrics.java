package io.ksmc.plugin;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Métriques d'un plugin, publiées sur {@code /metrics} du service (port 8090) avec le préfixe
 * {@code ksmc_plugin_<plugin>_}. Noms en minuscules ({@code [a-z][a-z0-9_]*}) ; {@code tags} = paires clé/valeur.
 * Les valeurs partent avec le rapport du bridge (toutes les 5 s) ; elles restent comptées si le cloud est
 * injoignable et sont envoyées à la reconnexion. Éviter les étiquettes à valeurs illimitées (une par joueur…) :
 * au-delà de 1000 séries par service, les suivantes sont écartées.
 */
public interface Metrics {

    /** Compteur {@code ksmc_plugin_<plugin>_<name>_total}. Même nom et mêmes étiquettes : même instance. */
    Counter counter(String name, String... tags);

    /** Jauge lue à chaque envoi ; une nouvelle déclaration avec le même nom et les mêmes étiquettes la remplace. */
    void gauge(String name, Supplier<? extends Number> value, String... tags);

    /** Durées ({@code ksmc_plugin_<plugin>_<name>_seconds}, nombre et somme). */
    Timer timer(String name, String... tags);

    interface Counter {
        void increment();

        /** @throws IllegalArgumentException si {@code amount} est négatif */
        void increment(double amount);
    }

    interface Timer {
        void record(Duration duration);

        void record(long amount, TimeUnit unit);
    }
}

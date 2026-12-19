package io.ksmc.client;

import java.util.Map;

/** Filtre des événements : type ({@code service.*}, {@code >} pour tout), task, environnement, reprise. */
public final class EventFilter {
    private String type;
    private String task;
    private String environment;
    private Long since;

    public static EventFilter all() {
        return new EventFilter();
    }

    /** Types voulus, par exemple {@code service.*} ou {@code player.joined}. */
    public EventFilter type(String type) {
        this.type = type;
        return this;
    }

    public EventFilter task(String task) {
        this.task = task;
        return this;
    }

    public EventFilter environment(String environment) {
        this.environment = environment;
        return this;
    }

    /** Rejoue les événements conservés à partir de ce numéro de séquence. */
    public EventFilter since(long sequence) {
        this.since = sequence;
        return this;
    }

    Map<String, String> query(boolean withSince) {
        return KsmcClient.query("type", type, "task", task, "environment", environment,
                "since", withSince ? since : null);
    }
}

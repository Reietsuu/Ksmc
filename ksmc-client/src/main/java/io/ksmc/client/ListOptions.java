package io.ksmc.client;

import java.util.Map;

/** Filtres et pagination des listes de ressources. */
public final class ListOptions {
    private Integer limit;
    private String continueToken;
    private String labelSelector;
    private String task;

    public static ListOptions create() {
        return new ListOptions();
    }

    /** Nombre maximal d'éléments par page. */
    public ListOptions limit(int limit) {
        this.limit = limit;
        return this;
    }

    /** Page suivante ({@link Page#continueToken}). */
    public ListOptions continueFrom(String token) {
        this.continueToken = token;
        return this;
    }

    /** Sélecteur d'étiquettes Kubernetes, par exemple {@code env=prod}. */
    public ListOptions labelSelector(String selector) {
        this.labelSelector = selector;
        return this;
    }

    /** Seulement les ressources de cette task. */
    public ListOptions task(String task) {
        this.task = task;
        return this;
    }

    ListOptions copy() {
        ListOptions o = new ListOptions();
        o.limit = limit;
        o.continueToken = continueToken;
        o.labelSelector = labelSelector;
        o.task = task;
        return o;
    }

    Map<String, String> query() {
        return KsmcClient.query("limit", limit, "continue", continueToken, "labelSelector", labelSelector, "task", task);
    }
}

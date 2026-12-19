package io.ksmc.client;

import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.List;

/** Page d'une liste : éléments et curseur de la suivante. */
public final class Page {
    private final List<JsonObject> items;
    private final String continueToken;

    Page(List<JsonObject> items, String continueToken) {
        this.items = Collections.unmodifiableList(items);
        this.continueToken = continueToken;
    }

    public List<JsonObject> items() {
        return items;
    }

    /** Curseur à passer à {@link ListOptions#continueFrom}, ou {@code null} sur la dernière page. */
    public String continueToken() {
        return continueToken;
    }

    public boolean hasMore() {
        return continueToken != null;
    }
}

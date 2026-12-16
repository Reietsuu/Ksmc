package io.ksmc.controller.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ResolverContext;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Plugins Geyser et Floodgate des proxies qui acceptent les joueurs Bedrock ({@code expose.bedrock}). */
public final class GeyserPlugins {
    static final String API = "https://download.geysermc.org/v2/projects";
    private static final Duration CACHE_TTL = Duration.ofMinutes(30);
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Famille du proxy → nom du téléchargement chez Geyser et chez Floodgate. */
    private static final Map<String, List<String>> NAMES = Map.of(
            "velocity", List.of("velocity", "velocity"),
            "bungeecord", List.of("bungeecord", "bungee"));

    private final ResolverContext http;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(List<ArtifactPlan.Download> plans, Instant expires) {
    }

    public GeyserPlugins(ResolverContext http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    /** Derniers Geyser et Floodgate pour cette famille de proxy ; liste vide si elle n'est pas gérée. */
    public List<ArtifactPlan.Download> forFamily(String family) throws IOException {
        List<String> names = NAMES.get(family);
        if (names == null) {
            return List.of();
        }
        Instant now = clock.instant();
        Cached c = cache.get(family);
        if (c == null || !c.expires().isAfter(now)) {
            c = new Cached(List.of(latest("geyser", names.get(0)), latest("floodgate", names.get(1))), now.plus(CACHE_TTL));
            cache.put(family, c);
        }
        return c.plans();
    }

    private ArtifactPlan.Download latest(String project, String name) throws IOException {
        JsonNode build = JSON.readTree(http.getString(API + "/" + project + "/versions/latest/builds/latest"));
        JsonNode file = build.path("downloads").path(name);
        String version = build.path("version").asText();
        String id = build.path("build").asText();
        // Nom officiel : un template qui contient le même fichier le remplace, donc choisit sa version.
        String jar = file.path("name").asText();
        String sha = file.path("sha256").asText(null);
        if (!jar.matches("[A-Za-z0-9._-]+\\.jar") || !version.matches("[0-9A-Za-z._-]+") || !id.matches("\\d+") || sha == null) {
            throw new IOException("unexpected answer from " + API + " for " + project);
        }
        return new ArtifactPlan.Download(API + "/" + project + "/versions/" + version + "/builds/" + id + "/downloads/" + name, sha,
                "plugins/" + jar, "geyser/" + project + "/" + version + "/" + id + "/" + jar);
    }
}

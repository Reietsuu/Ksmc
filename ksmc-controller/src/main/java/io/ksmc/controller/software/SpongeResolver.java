package io.ksmc.controller.software;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ResolvedSoftware;
import io.ksmc.api.spi.ResolverContext;
import io.ksmc.api.spi.SoftwareResolver;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Résolveur {@code sponge} : API de téléchargement de SpongePowered (SpongeVanilla par défaut, paramètre {@code artifact}).
 * Version = version de Minecraft ; build = version de l'artefact ({@code 1.21.10-17.0.0}). Une version recommandée est
 * préférée ; à défaut, la plus récente.
 */
public final class SpongeResolver implements SoftwareResolver {
    static final String DEFAULT_API = "https://dl-api.spongepowered.org/v2/groups/org.spongepowered/artifacts";
    private static final String SAFE = "[0-9][0-9A-Za-z._-]*";

    @Override
    public String type() {
        return "sponge";
    }

    private static String base(SoftwareDefinition def) {
        String artifact = Resolvers.param(def, "artifact", "spongevanilla");
        if (!artifact.matches("[a-z][a-z0-9-]*")) {
            throw new IllegalArgumentException("invalid sponge artifact: " + artifact);
        }
        return Resolvers.param(def, "api", DEFAULT_API) + "/" + artifact;
    }

    @Override
    public List<String> versions(SoftwareDefinition def, ResolverContext ctx) throws IOException {
        List<String> out = new ArrayList<>();
        Json.parse(ctx.getString(base(def))).path("tags").path("minecraft").forEach(v -> {
            if (v.asText().matches("\\d+(\\.\\d+)+")) {
                out.add(v.asText());
            }
        });
        return out;
    }

    @Override
    public ResolvedSoftware resolve(SoftwareDefinition def, String requested, ResolverContext ctx) throws IOException {
        String base = base(def);
        String[] parts = requested.split("@", 2);
        String build;
        if (parts.length == 2) {
            build = parts[1].matches(SAFE) && parts[0].matches(SAFE) ? parts[1] : null;
        } else if ("latest".equals(requested)) {
            build = first(ctx, base + "/versions?recommended=true&limit=1");
        } else {
            String filter = parts[0].matches(SAFE) ? base + "/versions?tags=minecraft:" + parts[0] + "&limit=1" : null;
            build = filter == null ? null : first(ctx, filter + "&recommended=true");
            build = build != null || filter == null ? build : first(ctx, filter);
        }
        String body = build == null ? null : ctx.getStringOrNull(base + "/versions/" + build);
        JsonNode version = body == null ? null : Json.parse(body);
        String minecraft = version == null ? "" : version.path("tags").path("minecraft").asText("");
        if (minecraft.isEmpty() || (!"latest".equals(requested) && !minecraft.equals(parts[0]))) {
            throw new VersionNotFoundException(def.getMetadata().getName() + " version not found: " + requested);
        }
        String url = jar(version);
        if (url == null) {
            throw new VersionNotFoundException(def.getMetadata().getName() + " " + build + " has no server jar");
        }
        return new ResolvedSoftware(minecraft, build, new ArtifactPlan.Download(url, null, "server.jar",
                "sponge/" + base.substring(base.lastIndexOf('/') + 1) + "/" + build + "/server.jar"), 0, ResolvedSoftware.jarLaunch());
    }

    private static String first(ResolverContext ctx, String url) throws IOException {
        Iterator<String> names = Json.parse(ctx.getString(url)).path("artifacts").fieldNames();
        return names.hasNext() ? names.next() : null;
    }

    /** Le JAR {@code universal} se lance seul ; les anciennes versions (1.12.2) n'ont que le JAR principal. */
    private static String jar(JsonNode version) {
        String main = null;
        for (JsonNode a : version.path("assets")) {
            if (!"jar".equals(a.path("extension").asText())) {
                continue;
            }
            String classifier = a.path("classifier").asText("");
            if ("universal".equals(classifier)) {
                return a.path("downloadUrl").asText();
            }
            if (classifier.isEmpty()) {
                main = a.path("downloadUrl").asText();
            }
        }
        return main;
    }
}

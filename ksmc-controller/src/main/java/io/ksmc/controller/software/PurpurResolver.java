package io.ksmc.controller.software;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ResolvedSoftware;
import io.ksmc.api.spi.ResolverContext;
import io.ksmc.api.spi.SoftwareResolver;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Résolveur {@code purpur} : API v2 de PurpurMC. {@code latest} = version annoncée comme courante par le projet. */
public final class PurpurResolver implements SoftwareResolver {
    static final String DEFAULT_API = "https://api.purpurmc.org/v2/purpur";

    @Override
    public String type() {
        return "purpur";
    }

    private static String api(SoftwareDefinition def) {
        return Resolvers.param(def, "api", DEFAULT_API);
    }

    @Override
    public List<String> versions(SoftwareDefinition def, ResolverContext ctx) throws IOException {
        List<String> out = new ArrayList<>();
        Json.parse(ctx.getString(api(def))).path("versions").forEach(v -> out.addFirst(v.asText()));
        return out;
    }

    @Override
    public ResolvedSoftware resolve(SoftwareDefinition def, String requested, ResolverContext ctx) throws IOException {
        String version = requested;
        if ("latest".equals(requested)) {
            JsonNode project = Json.parse(ctx.getString(api(def)));
            version = project.path("metadata").path("current").asText("");
            if (version.isEmpty()) {
                version = project.path("versions").path(Math.max(0, project.path("versions").size() - 1)).asText("");
            }
        }
        String[] parts = version.split("@", 2);
        String wanted = parts.length == 2 ? parts[1] : "latest";
        String body = !parts[0].matches("[0-9][0-9A-Za-z._-]*") || !wanted.matches("latest|\\d+") ? null
                : ctx.getStringOrNull(api(def) + "/" + parts[0] + "/" + wanted);
        String build = body == null ? "" : Json.parse(body).path("build").asText("");
        if (build.isEmpty()) {
            throw new VersionNotFoundException(def.getMetadata().getName() + " version not found: " + requested);
        }
        return new ResolvedSoftware(parts[0], build,
                new ArtifactPlan.Download(api(def) + "/" + parts[0] + "/" + build + "/download", null, "server.jar",
                        "purpur/" + parts[0] + "/" + build + "/server.jar"), 0, ResolvedSoftware.jarLaunch());
    }
}

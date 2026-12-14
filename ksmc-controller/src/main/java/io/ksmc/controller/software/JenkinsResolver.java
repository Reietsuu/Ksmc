package io.ksmc.controller.software;

import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ResolvedSoftware;
import io.ksmc.api.spi.ResolverContext;
import io.ksmc.api.spi.SoftwareResolver;
import java.io.IOException;
import java.util.List;

/**
 * Résolveur {@code jenkins} : artefact d'un job Jenkins, version = numéro de build.
 * Paramètres : {@code url} (job) et {@code artifact} (chemin relatif).
 */
public final class JenkinsResolver implements SoftwareResolver {
    @Override
    public String type() {
        return "jenkins";
    }

    @Override
    public List<String> versions(SoftwareDefinition def, ResolverContext ctx) throws IOException {
        return List.of(lastSuccessful(def, ctx));
    }

    private static String lastSuccessful(SoftwareDefinition def, ResolverContext ctx) throws IOException {
        return ctx.getString(required(def, "url") + "/lastSuccessfulBuild/buildNumber").trim();
    }

    @Override
    public ResolvedSoftware resolve(SoftwareDefinition def, String requested, ResolverContext ctx) throws IOException {
        String job = required(def, "url");
        String build = "latest".equals(requested) ? lastSuccessful(def, ctx) : requested;
        if (!build.matches("\\d+")) {
            throw new VersionNotFoundException("jenkins versions are build numbers, got: " + requested);
        }
        String url = job + "/" + build + "/artifact/" + required(def, "artifact");
        String cacheKey = "jenkins/" + def.getMetadata().getName() + "/" + build + "/server.jar";
        return new ResolvedSoftware(build, build, new ArtifactPlan.Download(url, null, "server.jar", cacheKey), 0,
                ResolvedSoftware.jarLaunch());
    }

    private static String required(SoftwareDefinition def, String param) throws IOException {
        String value = Resolvers.param(def, param, "");
        if (value.isEmpty()) {
            throw new IOException("jenkins requires params." + param
                    + " (BungeeCord left Jenkins: use the github-releases resolver)");
        }
        return value;
    }
}

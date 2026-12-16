package io.ksmc.controller.software;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ResolvedSoftware;
import io.ksmc.api.spi.ResolverContext;
import io.ksmc.api.spi.SoftwareResolver;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Résolveur {@code jenkins} : artefact d'un job Jenkins, version = numéro de build.
 * Paramètres : {@code url} (job) et {@code artifact} (chemin relatif).
 *
 * <p>Projets qui ont un job par ligne de Minecraft : {@code lines} (ex. {@code 1.21,1.20}, la plus récente d'abord), {@code {line}} dans
 * {@code url}, et {@code artifactPattern} (expression régulière du nom de fichier, groupe 1 = version de Minecraft). Les versions sont alors
 * celles de Minecraft, avec {@code @build} facultatif.
 */
public final class JenkinsResolver implements SoftwareResolver {
    @Override
    public String type() {
        return "jenkins";
    }

    @Override
    public List<String> versions(SoftwareDefinition def, ResolverContext ctx) throws IOException {
        List<String> lines = lines(def);
        if (lines.isEmpty()) {
            return List.of(lastSuccessful(def, ctx));
        }
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            out.add(byLine(def, line, line, "lastSuccessfulBuild", ctx).version());
        }
        return out;
    }

    private static String lastSuccessful(SoftwareDefinition def, ResolverContext ctx) throws IOException {
        return ctx.getString(required(def, "url") + "/lastSuccessfulBuild/buildNumber").trim();
    }

    @Override
    public ResolvedSoftware resolve(SoftwareDefinition def, String requested, ResolverContext ctx) throws IOException {
        List<String> lines = lines(def);
        if (!lines.isEmpty()) {
            String[] parts = ("latest".equals(requested) ? lines.getFirst() : requested).split("@", 2);
            String build = parts.length == 2 ? parts[1] : "lastSuccessfulBuild";
            for (String line : lines) {
                if ((parts[0] + ".").startsWith(line + ".") && build.matches("lastSuccessfulBuild|\\d+")) {
                    return byLine(def, line, parts[0], build, ctx);
                }
            }
            throw new VersionNotFoundException(def.getMetadata().getName() + " version not found: " + requested);
        }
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

    private static List<String> lines(SoftwareDefinition def) {
        return Arrays.stream(Resolvers.param(def, "lines", "").split(",")).map(String::trim).filter(l -> !l.isEmpty()).toList();
    }

    /** Fichier d'un build du job de cette ligne ; {@code version} est la ligne elle-même ou une version précise. */
    private static ResolvedSoftware byLine(SoftwareDefinition def, String line, String version, String build, ResolverContext ctx)
            throws IOException {
        String job = required(def, "url").replace("{line}", line);
        Pattern pattern = Pattern.compile(required(def, "artifactPattern"));
        String body = ctx.getStringOrNull(job + "/" + build + "/api/json?tree=number,artifacts%5BrelativePath%5D");
        if (body != null) {
            JsonNode json = Json.parse(body);
            for (JsonNode artifact : json.path("artifacts")) {
                String path = artifact.path("relativePath").asText();
                Matcher m = pattern.matcher(path.substring(path.lastIndexOf('/') + 1));
                if (m.matches() && (version.equals(line) || version.equals(m.group(1)))) {
                    String number = json.path("number").asText();
                    return new ResolvedSoftware(m.group(1), number,
                            new ArtifactPlan.Download(job + "/" + number + "/artifact/" + path, null, "server.jar",
                                    "jenkins/" + def.getMetadata().getName() + "/" + line + "/" + number + "/server.jar"), 0,
                            ResolvedSoftware.jarLaunch());
                }
            }
        }
        throw new VersionNotFoundException(def.getMetadata().getName() + " version not found: " + version
                + " (only the last version of each line is published: " + String.join(", ", lines(def)) + ")");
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

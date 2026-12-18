package io.ksmc.controller.software;

import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ResolvedSoftware;
import io.ksmc.api.spi.ResolverContext;
import io.ksmc.api.spi.SoftwareResolver;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Résolveur {@code git} : fork construit depuis son dépôt dans un Job (image JDK + git), une fois par ref.
 * Paramètres : {@code url} (requis), {@code ref} (modèle, défaut {@code {version}}), {@code versions} (liste, la première =
 * latest), {@code command}, {@code artifact} (glob, défaut {@code build/libs/*.jar}), {@code secretRef}, {@code memory}.
 * La clé de cache dépend de la ref et des paramètres de construction ; une branche qui avance se reconstruit sur demande
 * ({@code ksmc software rebuild}).
 */
public final class GitResolver implements SoftwareResolver {
    public static final String TYPE = "git";
    static final String MAIN = "io.ksmc.wrapper.GitBuild";

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public List<String> versions(SoftwareDefinition def, ResolverContext ctx) {
        String list = def.getSpec().resolver.params.get("versions");
        return list == null ? List.of() : Arrays.stream(list.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    @Override
    public ResolvedSoftware resolve(SoftwareDefinition def, String requested, ResolverContext ctx) throws IOException {
        Map<String, String> params = def.getSpec().resolver.params;
        String url = params.get("url");
        if (url == null || url.isBlank()) {
            throw new IOException("resolver 'git' requires params.url");
        }
        String version = requested;
        if ("latest".equals(requested)) {
            List<String> known = versions(def, ctx);
            if (known.isEmpty()) {
                throw new VersionNotFoundException("resolver 'git' needs params.versions to resolve 'latest'");
            }
            version = known.getFirst();
        }
        if (!UploadResolver.validVersion(version)) {
            throw new VersionNotFoundException("invalid version: " + version);
        }
        String ref = params.getOrDefault("ref", "{version}").replace("{version}", version);
        String command = params.getOrDefault("command", "");
        String artifact = params.getOrDefault("artifact", "");
        String key = "git/" + def.getMetadata().getNamespace() + "/" + def.getMetadata().getName() + "/" + version + "-"
                + hash(url, ref, command, artifact) + "/server.zip";
        int java = Resolvers.javaFor(def, version);
        ArtifactPlan plan = new ArtifactPlan.BuildJob(java, Map.of(),
                List.of("-cp", BuildJobRunner.WRAPPER_JAR, MAIN, url, ref, command, artifact), "out", key, true);
        return new ResolvedSoftware(version, ref, plan, java, ResolvedSoftware.jarLaunch());
    }

    private static String hash(String... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String p : parts) {
                md.update(p.getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0);
            }
            return HexFormat.of().formatHex(md.digest()).substring(0, 10);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

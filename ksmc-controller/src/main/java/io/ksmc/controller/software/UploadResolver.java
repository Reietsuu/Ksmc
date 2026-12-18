package io.ksmc.controller.software;

import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ArtifactStorage;
import io.ksmc.api.spi.ResolvedSoftware;
import io.ksmc.api.spi.ResolverContext;
import io.ksmc.api.spi.SoftwareResolver;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Résolveur {@code upload} : JAR envoyés au controller ({@code PUT /api/v1/software/{ns}/{name}/uploads/{version}}),
 * par exemple un Spigot compilé localement ou un fork. Les versions sont celles envoyées ; {@code latest} = la plus récente.
 */
public final class UploadResolver implements SoftwareResolver {
    public static final String TYPE = "upload";
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}");
    private static final String JAR = "/server.jar";

    private final ArtifactStorage storage;

    public UploadResolver(ArtifactStorage storage) {
        this.storage = storage;
    }

    @Override
    public String type() {
        return TYPE;
    }

    public static boolean validVersion(String version) {
        return version != null && VERSION.matcher(version).matches();
    }

    /** Clé de cache (sans le préfixe {@code artifacts/}). */
    public static String cacheKey(String namespace, String name, String version) {
        return "upload/" + namespace + "/" + name + "/" + version + JAR;
    }

    /** Préfixe de stockage des envois d'une définition. */
    public static String prefix(String namespace, String name) {
        return "artifacts/upload/" + namespace + "/" + name + "/";
    }

    /** Versions envoyées, de la plus récente à la plus ancienne. */
    public static List<String> uploaded(ArtifactStorage storage, String namespace, String name) throws IOException {
        String prefix = prefix(namespace, name);
        record Entry(String version, long modified) {
        }
        List<Entry> out = new ArrayList<>();
        for (String key : storage.list(prefix)) {
            String rest = key.substring(prefix.length());
            if (rest.endsWith(JAR) && rest.indexOf('/') == rest.length() - JAR.length()) {
                out.add(new Entry(rest.substring(0, rest.length() - JAR.length()), storage.lastModified(key)));
            }
        }
        out.sort(Comparator.comparingLong(Entry::modified).reversed().thenComparing(Entry::version));
        return out.stream().map(Entry::version).toList();
    }

    @Override
    public List<String> versions(SoftwareDefinition def, ResolverContext ctx) throws IOException {
        return uploaded(storage, def.getMetadata().getNamespace(), def.getMetadata().getName());
    }

    @Override
    public ResolvedSoftware resolve(SoftwareDefinition def, String requested, ResolverContext ctx) throws IOException {
        List<String> known = versions(def, ctx);
        String version = "latest".equals(requested) ? (known.isEmpty() ? null : known.getFirst()) : requested;
        if (version == null || !known.contains(version)) {
            throw new VersionNotFoundException("no uploaded jar for " + def.getMetadata().getName() + " version " + requested
                    + " (ksmc software upload)");
        }
        String ns = def.getMetadata().getNamespace();
        String name = def.getMetadata().getName();
        String key = cacheKey(ns, name, version);
        return new ResolvedSoftware(version, null,
                new ArtifactPlan.Download("upload://" + ns + "/" + name + "/" + version, null, "server.jar", key),
                0, ResolvedSoftware.jarLaunch());
    }
}

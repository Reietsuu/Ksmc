package io.ksmc.controller.software;

import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ResolvedSoftware;
import io.ksmc.api.spi.ResolverContext;
import io.ksmc.api.spi.SoftwareResolver;
import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Résolveur {@code github-releases} : fichier joint aux releases d'un dépôt GitHub (BungeeCord), version = tag sans
 * {@code tagPrefix}. Paramètres : {@code repo} ({@code propriétaire/dépôt}), {@code asset} (nom du fichier),
 * {@code tagPrefix} (seuls les tags qui commencent ainsi comptent). Lit le flux Atom : l'API GitHub est limitée à
 * 60 requêtes par heure et par adresse.
 */
public final class GitHubReleasesResolver implements SoftwareResolver {
    private static final Pattern TAG = Pattern.compile("/releases/tag/([^\"<]+)\"");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]*");

    @Override
    public String type() {
        return "github-releases";
    }

    /** Versions récentes (les 10 dernières releases du flux), de la plus récente à la plus ancienne. */
    @Override
    public List<String> versions(SoftwareDefinition def, ResolverContext ctx) throws IOException {
        String prefix = Resolvers.param(def, "tagPrefix", "");
        List<String> out = new ArrayList<>();
        Matcher m = TAG.matcher(ctx.getString(repository(def) + "/releases.atom"));
        while (m.find()) {
            String tag = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
            if (tag.startsWith(prefix) && VERSION.matcher(tag.substring(prefix.length())).matches()) {
                out.add(tag.substring(prefix.length()));
            }
        }
        if (out.isEmpty()) {
            throw new IOException("no release found in " + repository(def));
        }
        return out;
    }

    @Override
    public ResolvedSoftware resolve(SoftwareDefinition def, String requested, ResolverContext ctx) throws IOException {
        String version = "latest".equals(requested) ? versions(def, ctx).getFirst() : requested;
        if (!VERSION.matcher(version).matches()) {
            throw new VersionNotFoundException("invalid release: " + requested);
        }
        String url = repository(def) + "/releases/download/"
                + URLEncoder.encode(Resolvers.param(def, "tagPrefix", "") + version, StandardCharsets.UTF_8) + "/"
                + required(def, "asset");
        String cacheKey = "github/" + def.getMetadata().getName() + "/" + version + "/server.jar";
        return new ResolvedSoftware(version, version, new ArtifactPlan.Download(url, null, "server.jar", cacheKey), 0,
                ResolvedSoftware.jarLaunch());
    }

    private static String repository(SoftwareDefinition def) throws IOException {
        return "https://github.com/" + required(def, "repo");
    }

    private static String required(SoftwareDefinition def, String param) throws IOException {
        String value = Resolvers.param(def, param, "");
        if (value.isEmpty()) {
            throw new IOException("github-releases requires params." + param);
        }
        return value;
    }
}

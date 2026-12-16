package io.ksmc.controller.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Connexion unique par un fournisseur OpenID Connect (valeurs {@code auth.oidc} du chart).
 *
 * @param roles groupe du fournisseur → rôle Ksmc ; vide : les rôles se gèrent dans Ksmc
 * @param defaultRole rôle d'un utilisateur sans groupe reconnu ; vide : connexion refusée
 */
public record OidcSettings(String name, String issuer, String clientId, String clientSecret, String publicUrl, String scopes,
        String usernameClaim, String groupsClaim, Map<String, String> roles, String defaultRole) {

    public OidcSettings {
        requireHttps("issuer", issuer);
        requireHttps("publicUrl", publicUrl);
        publicUrl = publicUrl.replaceAll("/+$", "");
        if (clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("auth.oidc.clientId est requis");
        }
        if (!(" " + scopes + " ").contains(" openid ")) {
            throw new IllegalArgumentException("auth.oidc.scopes doit contenir openid");
        }
        if (roles.isEmpty() && defaultRole.isEmpty()) {
            throw new IllegalArgumentException("auth.oidc : indiquer roles (groupe → rôle), defaultRole, ou les deux");
        }
    }

    /** Vide si la connexion unique n'est pas configurée. */
    public static Optional<OidcSettings> fromEnv(Map<String, String> env) {
        if (env.getOrDefault("KSMC_OIDC_ISSUER", "").isBlank()) {
            return Optional.empty();
        }
        Map<String, String> roles;
        try {
            roles = new ObjectMapper().readValue(env.getOrDefault("KSMC_OIDC_ROLES", "{}"), new TypeReference<LinkedHashMap<String, String>>() { });
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("auth.oidc.roles illisible : " + e.getMessage(), e);
        }
        return Optional.of(new OidcSettings(env.getOrDefault("KSMC_OIDC_NAME", "SSO"), env.get("KSMC_OIDC_ISSUER").trim(),
                env.get("KSMC_OIDC_CLIENT_ID"), env.get("KSMC_OIDC_CLIENT_SECRET"), env.get("KSMC_OIDC_PUBLIC_URL"),
                env.getOrDefault("KSMC_OIDC_SCOPES", "openid profile email"),
                env.getOrDefault("KSMC_OIDC_USERNAME_CLAIM", "preferred_username"),
                env.getOrDefault("KSMC_OIDC_GROUPS_CLAIM", "groups"), roles, env.getOrDefault("KSMC_OIDC_DEFAULT_ROLE", "")));
    }

    public String redirectUri() {
        return publicUrl + "/api/v1/auth/oidc/callback";
    }

    public boolean secure() {
        return publicUrl.startsWith("https://");
    }

    /** HTTPS obligatoire : c'est lui qui garantit l'identité du fournisseur. HTTP seulement vers la machine elle-même (essais). */
    static void requireHttps(String what, String url) {
        try {
            URI u = URI.create(url == null ? "" : url);
            if (u.getHost() != null && ("https".equals(u.getScheme())
                    || "http".equals(u.getScheme()) && Set.of("localhost", "127.0.0.1").contains(u.getHost()))) {
                return;
            }
        } catch (IllegalArgumentException invalid) {
            // signalé ci-dessous
        }
        throw new IllegalArgumentException("auth.oidc." + what + " doit être une adresse https : " + url);
    }
}

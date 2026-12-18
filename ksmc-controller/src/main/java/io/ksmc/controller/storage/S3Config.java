package io.ksmc.controller.storage;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

/** Stockage compatible S3 (AWS, MinIO, OVH, Cloudflare R2...), adressé par {@code endpoint/bucket/clé}. */
public record S3Config(URI endpoint, String bucket, String region, String prefix, String accessKey, String secretKey) {

    public S3Config {
        if (!"http".equals(endpoint.getScheme()) && !"https".equals(endpoint.getScheme()) || endpoint.getHost() == null) {
            throw new IllegalArgumentException("endpoint S3 invalide : " + endpoint + " (attendu : https://hôte)");
        }
        if (endpoint.getPath() != null && !endpoint.getPath().isEmpty() && !endpoint.getPath().equals("/")) {
            throw new IllegalArgumentException("endpoint S3 sans chemin attendu (le bucket est un réglage à part) : " + endpoint);
        }
        prefix = prefix == null ? "" : prefix.replaceAll("^/+|/+$", "");
        prefix = prefix.isEmpty() ? "" : prefix + "/";
    }

    /** Copie des sauvegardes ({@code KSMC_BACKUP_S3_*}) ; vide si aucun bucket n'est configuré. */
    public static Optional<S3Config> backups(Map<String, String> env) {
        String bucket = env.getOrDefault("KSMC_BACKUP_S3_BUCKET", "");
        if (bucket.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new S3Config(URI.create(required(env, "KSMC_BACKUP_S3_ENDPOINT")), bucket,
                env.getOrDefault("KSMC_BACKUP_S3_REGION", "us-east-1"), env.get("KSMC_BACKUP_S3_PREFIX"),
                required(env, "KSMC_BACKUP_S3_ACCESS_KEY"), required(env, "KSMC_BACKUP_S3_SECRET_KEY")));
    }

    /** Stockage principal des templates, artefacts et sauvegardes ({@code KSMC_STORAGE_S3_*}) ; vide : le volume du controller. */
    public static Optional<S3Config> primary(Map<String, String> env) {
        String bucket = env.getOrDefault("KSMC_STORAGE_S3_BUCKET", "");
        if (bucket.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new S3Config(URI.create(required(env, "KSMC_STORAGE_S3_ENDPOINT")), bucket,
                env.getOrDefault("KSMC_STORAGE_S3_REGION", "us-east-1"), env.get("KSMC_STORAGE_S3_PREFIX"),
                required(env, "KSMC_STORAGE_S3_ACCESS_KEY"), required(env, "KSMC_STORAGE_S3_SECRET_KEY")));
    }

    private static String required(Map<String, String> env, String name) {
        String v = env.get(name);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException(name + " manquant");
        }
        return v.trim();
    }

    /** Sans les clés d'accès : un record les écrirait dans les logs. */
    @Override
    public String toString() {
        return endpoint + "/" + bucket + "/" + prefix;
    }
}

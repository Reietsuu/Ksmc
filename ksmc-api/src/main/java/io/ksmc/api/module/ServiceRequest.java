package io.ksmc.api.module;

/**
 * Demande d'un service à un module. {@code service} est garanti par NATS, {@code task} et {@code environment} par Kubernetes ;
 * seul {@code body} vient du service.
 *
 * @param environment {@code proxy} ou {@code server}
 */
public record ServiceRequest(String service, String task, String environment, String body) {

    public boolean fromProxy() {
        return "proxy".equals(environment);
    }
}

package io.ksmc.controller.software;

import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.api.model.batch.v1.JobBuilder;
import io.fabric8.kubernetes.api.model.batch.v1.JobCondition;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ArtifactStorage;
import io.ksmc.controller.ControllerConfig;
import io.ksmc.controller.internal.InternalApi;
import io.ksmc.controller.internal.PodAuthenticator;
import io.ksmc.controller.template.Digests;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lance (une seule fois par artefact) les Jobs de construction des logiciels non téléchargeables directement.
 * Le nom du Job dérive de la clé de cache : deux services qui demandent le même artefact partagent le même Job.
 */
public final class BuildJobRunner {
    public static final String LABEL_BUILD = Ksmc.GROUP + "/build";
    private static final Logger LOG = LoggerFactory.getLogger(BuildJobRunner.class);
    static final String WRAPPER_JAR = "/opt/ksmc/ksmc-wrapper.jar";

    public enum State { READY, BUILDING, FAILED }

    public record Status(State state, String message) {
    }

    private final KubernetesClient client;
    private final ArtifactStorage storage;
    private final ControllerConfig config;
    private final Clock clock;
    /** Échecs consécutifs par Job, pour espacer les essais ; oubliés au redémarrage du controller. */
    private final Map<String, Failures> failures = new ConcurrentHashMap<>();

    private record Failures(String jobUid, int count) {
    }

    public BuildJobRunner(KubernetesClient client, ArtifactStorage storage, ControllerConfig config) {
        this(client, storage, config, Clock.systemUTC());
    }

    BuildJobRunner(KubernetesClient client, ArtifactStorage storage, ControllerConfig config, Clock clock) {
        this.clock = clock;
        this.client = client;
        this.storage = storage;
        this.config = config;
    }

    public static String jobName(ArtifactPlan.BuildJob plan) {
        return "ksmc-build-" + Digests.sha256(plan.cacheKey()).substring(0, 12);
    }

    /**
     * Réglages du Job lus dans la définition : Secret d'identifiants git ({@code username}/{@code password}, exposés en
     * {@code GIT_USERNAME}/{@code GIT_PASSWORD}) et limite de mémoire.
     */
    public record Options(String secretRef, String memory) {
        public static final Options DEFAULT = new Options(null, null);

        public static Options of(io.ksmc.api.model.SoftwareDefinition def) {
            var params = def.getSpec().resolver.params;
            return new Options(blankToNull(params.get("secretRef")), blankToNull(params.get("memory")));
        }

        private static String blankToNull(String s) {
            return s == null || s.isBlank() ? null : s.trim();
        }
    }

    /** État de l'artefact ; démarre le Job s'il n'existe ni artefact ni Job. */
    public Status ensure(String namespace, ArtifactPlan.BuildJob plan) throws IOException {
        return ensure(namespace, plan, Options.DEFAULT);
    }

    /** Comme {@link #ensure(String, ArtifactPlan.BuildJob)}, avec les réglages du Job. */
    public Status ensure(String namespace, ArtifactPlan.BuildJob plan, Options options) throws IOException {
        if (storage.exists("artifacts/" + plan.cacheKey())) {
            failures.remove(jobName(plan));
            return new Status(State.READY, null);
        }
        String name = jobName(plan);
        Job job = client.batch().v1().jobs().inNamespace(namespace).withName(name).get();
        if (job == null) {
            try {
                client.batch().v1().jobs().inNamespace(namespace).resource(build(name, plan, options)).create();
            } catch (KubernetesClientException e) {
                if (e.getCode() != 409) {
                    throw e;
                }
            }
            return new Status(State.BUILDING, "build job " + name + " started");
        }
        var status = job.getStatus();
        if (status != null && status.getFailed() != null && status.getFailed() > 0 && (status.getActive() == null
                || status.getActive() == 0)) {
            Instant retryAt = retryAt(job);
            if (retryAt != null && !clock.instant().isBefore(retryAt)) {
                // Panne passagère possible (site de téléchargement) : nouveau Job à la prochaine réconciliation.
                LOG.info("Construction {} : nouvel essai après échec", name);
                client.batch().v1().jobs().inNamespace(namespace).withName(name).delete();
                return new Status(State.BUILDING, "retrying failed build job " + name);
            }
            return new Status(State.FAILED, "build job " + name + " failed (kubectl logs job/" + name + ")"
                    + (retryAt == null ? "" : ", next attempt at " + retryAt));
        }
        if (status != null && status.getSucceeded() != null && status.getSucceeded() > 0) {
            // Job terminé mais artefact absent (stockage perdu) : on relance.
            client.batch().v1().jobs().inNamespace(namespace).withName(name).delete();
            return new Status(State.BUILDING, "artifact missing after build, restarting " + name);
        }
        return new Status(State.BUILDING, "build job " + name + " running");
    }

    /** Date du prochain essai : 5 min après l'échec, puis 10, 20, 40 et 60 min ; {@code null} si le Job n'a pas abandonné. */
    private Instant retryAt(Job job) {
        if (job.getStatus().getConditions() == null) {
            return null;
        }
        String failedAt = job.getStatus().getConditions().stream()
                .filter(c -> "Failed".equals(c.getType()) && "True".equals(c.getStatus()) && c.getLastTransitionTime() != null)
                .map(JobCondition::getLastTransitionTime).findFirst().orElse(null);
        if (failedAt == null) {
            return null;
        }
        String uid = String.valueOf(job.getMetadata().getUid());
        int count = failures.compute(job.getMetadata().getName(), (n, f) -> f == null ? new Failures(uid, 1)
                : f.jobUid.equals(uid) ? f : new Failures(uid, f.count + 1)).count;
        return Instant.parse(failedAt).plus(Duration.ofMinutes(Math.min(60, 5L << Math.min(count - 1, 4))));
    }

    Job build(String name, ArtifactPlan.BuildJob plan) {
        return build(name, plan, Options.DEFAULT);
    }

    Job build(String name, ArtifactPlan.BuildJob plan, Options options) {
        String memory = options.memory() == null ? "3Gi" : options.memory();
        List<io.fabric8.kubernetes.api.model.EnvVar> secretEnv = new java.util.ArrayList<>();
        if (options.secretRef() != null) {
            for (String[] kv : new String[][] {{"GIT_USERNAME", "username"}, {"GIT_PASSWORD", "password"}}) {
                secretEnv.add(new io.fabric8.kubernetes.api.model.EnvVarBuilder().withName(kv[0]).withNewValueFrom()
                        .withNewSecretKeyRef().withName(options.secretRef()).withKey(kv[1]).withOptional(true)
                        .endSecretKeyRef().endValueFrom().build());
            }
        }
        String spec = Json.MAPPER.valueToTree(Map.of(
                "downloads", plan.downloads(),
                "javaArgs", plan.javaArgs(),
                "outputDir", plan.outputDir(),
                "cacheKey", plan.cacheKey())).toString();
        return new JobBuilder()
                .withNewMetadata().withName(name)
                    .addToLabels(Ksmc.LABEL_MANAGED_BY, Ksmc.MANAGED_BY).addToLabels(LABEL_BUILD, "true")
                    .addToAnnotations(Ksmc.GROUP + "/artifact", plan.cacheKey())
                .endMetadata()
                .withNewSpec()
                    .withBackoffLimit(1)
                    .withTtlSecondsAfterFinished(3600)
                    .withActiveDeadlineSeconds(3600L)
                    .withNewTemplate()
                        .withNewMetadata().addToLabels(LABEL_BUILD, "true").endMetadata()
                        .withNewSpec()
                            .withRestartPolicy("Never")
                            .withServiceAccountName(InternalApi.BUILDER_SA)
                            .addNewVolume().withName("work").withNewEmptyDir().endEmptyDir().endVolume()
                            .addNewVolume().withName("ksmc-token").withNewProjected().addNewSource()
                                .withNewServiceAccountToken().withAudience(PodAuthenticator.AUDIENCE)
                                .withExpirationSeconds(3600L).withPath("token").endServiceAccountToken()
                            .endSource().endProjected().endVolume()
                            .addNewContainer()
                                .withName("build")
                                .withImage(plan.jdk() ? config.buildImageFor(plan.javaVersion())
                                        : config.runtimeImageFor(plan.javaVersion()))
                                .withCommand("java", "-jar", WRAPPER_JAR, "build")
                                .withWorkingDir("/work")
                                .addNewEnv().withName("KSMC_BUILD").withValue(spec).endEnv()
                                .addNewEnv().withName("KSMC_CONTROLLER_URL").withValue(config.internalUrl()).endEnv()
                                .addNewEnv().withName("KSMC_TOKEN_FILE").withValue("/var/run/ksmc/token").endEnv()
                                .addAllToEnv(secretEnv)
                                .addNewVolumeMount().withName("work").withMountPath("/work").endVolumeMount()
                                .addNewVolumeMount().withName("ksmc-token").withMountPath("/var/run/ksmc")
                                    .withReadOnly(true).endVolumeMount()
                                .withNewResources()
                                    .addToRequests("memory", new io.fabric8.kubernetes.api.model.Quantity("1Gi"))
                                    .addToLimits("memory", new io.fabric8.kubernetes.api.model.Quantity(memory))
                                .endResources()
                            .endContainer()
                        .endSpec()
                    .endTemplate()
                .endSpec()
                .build();
    }
}

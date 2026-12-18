package io.ksmc.controller;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.javaoperatorsdk.operator.Operator;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.KsmcModule;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.spi.ArtifactStorage;
import io.ksmc.controller.bridge.BridgeHub;
import io.ksmc.controller.health.HealthRegistry;
import io.ksmc.controller.health.KubernetesHealthCheck;
import io.ksmc.controller.http.HttpServer;
import io.ksmc.controller.messaging.NatsConnector;
import io.ksmc.controller.messaging.SigningKey;
import io.ksmc.controller.metrics.ControllerMetrics;
import io.ksmc.controller.reconciler.CloudServiceReconciler;
import io.ksmc.controller.reconciler.EventRecorder;
import io.ksmc.controller.reconciler.ServiceGroupReconciler;
import io.ksmc.controller.reconciler.ServiceTaskReconciler;
import io.ksmc.controller.reconciler.SoftwareDefinitionReconciler;
import io.ksmc.controller.service.ArtifactCache;
import io.ksmc.controller.service.PodFactory;
import io.ksmc.controller.service.ServiceSoftware;
import io.ksmc.controller.shard.Membership;
import io.ksmc.controller.software.BuildJobRunner;
import io.ksmc.controller.software.JdkResolverContext;
import io.ksmc.controller.software.SoftwareCatalog;
import io.ksmc.controller.storage.FileArtifactStorage;
import io.ksmc.controller.storage.S3ArtifactStorage;
import io.ksmc.controller.storage.S3Config;
import io.ksmc.controller.task.ScalingStrategies;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Controller « worker » ({@code KSMC_ROLE=worker}) : réconcilie sa part des services, tasks, groupes et définitions de logiciels.
 * L'API, les modules, les sauvegardes et le registre des joueurs restent au coordinateur.
 */
public final class KsmcWorker {
    private static final Logger LOG = LoggerFactory.getLogger(KsmcWorker.class);

    private KsmcWorker() {
    }

    static void run(ControllerConfig config) throws Exception {
        Clock clock = Clock.systemUTC();
        LOG.info("Démarrage d'un controller worker (namespace {})", config.namespace());
        KubernetesClient client = new KubernetesClientBuilder().build();
        Membership membership = new Membership(client, config.namespace(), config.podName(), clock, Membership.Timing.DEFAULT,
                () -> Runtime.getRuntime().halt(1)).start();
        HealthRegistry health = new HealthRegistry();
        health.register(new KubernetesHealthCheck(client, clock));
        SigningKey signingKey = SigningKey.load(client, config.namespace());
        NatsConnector nats = new NatsConnector(config, null, signingKey);
        health.register(nats);

        var s3 = S3Config.primary(System.getenv());
        ArtifactStorage storage = s3.isPresent() ? new S3ArtifactStorage(s3.get(), clock) : new FileArtifactStorage(Path.of(config.dataDir()));
        HttpClient httpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
        SoftwareCatalog catalog = new SoftwareCatalog(new JdkResolverContext(), clock);
        catalog.register(new io.ksmc.controller.software.UploadResolver(storage));
        ServiceSoftware software = new ServiceSoftware(client, catalog, new ArtifactCache(storage, httpClient),
                new BuildJobRunner(client, storage, config), config);
        EventRecorder events = new EventRecorder(client);
        BridgeHub bridges = new BridgeHub(client, config.namespace(), nats, clock).withOwnership(membership, false);
        nats.onReady(m -> {
            try {
                bridges.attach(m);
            } catch (Exception e) {
                throw new IllegalStateException("bridge hub: " + e.getMessage(), e);
            }
        });
        nats.connectAsync();

        ControllerMetrics metrics = new ControllerMetrics(new ControllerMetrics.ClusterView() {
            public List<CloudService> services() {
                return List.of();
            }

            public List<ServiceTask> tasks() {
                return List.of();
            }

            public List<KsmcModule> modules() {
                return List.of();
            }
        }, clock);
        Operator operator = new Operator(o -> o.withKubernetesClient(client).withCloseClientOnStop(false)
                .withUseSSAToPatchPrimaryResource(false).withMetrics(metrics));
        register(operator, config, new SoftwareDefinitionReconciler(catalog).withOwnership(membership));
        register(operator, config, new CloudServiceReconciler(client, software,
                new PodFactory(config, List::of).withSigningKey(signingKey.encodedPublicKey), events, nats, bridges, clock)
                .withOwnership(membership));
        register(operator, config, new ServiceTaskReconciler(client, new ScalingStrategies(), events, nats, bridges, clock)
                .withOwnership(membership));
        register(operator, config, new ServiceGroupReconciler().withOwnership(membership));
        operator.start();
        HttpServer http = new HttpServer(health, List.of(), metrics).start(config.httpPort());
        LOG.info("Worker prêt (sondes sur le port {})", http.port());

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            LOG.info("Arrêt du worker");
            operator.stop();
            membership.close(); // les autres membres reprennent aussitôt sa part
            http.close();
            nats.close();
            client.close();
        }, "ksmc-worker-shutdown"));
    }

    private static void register(Operator operator, ControllerConfig config, Reconciler<?> reconciler) {
        operator.register(reconciler, o -> o.settingNamespace(config.namespace()));
    }
}

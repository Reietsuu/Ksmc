package io.ksmc.controller;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.javaoperatorsdk.operator.Operator;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.KsmcModule;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.module.ExtensionRegistry;
import io.ksmc.api.spi.AuditSink;
import io.ksmc.api.spi.ScalingStrategy;
import io.ksmc.api.spi.ServicePodCustomizer;
import io.ksmc.api.spi.SoftwareResolver;
import io.ksmc.api.spi.TemplateSourceProvider;
import io.ksmc.controller.leader.Leadership;
import io.ksmc.controller.leader.StandbyServer;
import io.ksmc.controller.backup.BackupManager;
import io.ksmc.controller.backup.BackupScheduler;
import io.ksmc.controller.backup.NetworkBackupScheduler;
import io.ksmc.controller.backup.NetworkBackups;
import io.ksmc.controller.http.BackupApi;
import io.ksmc.controller.auth.AccountStore;
import io.ksmc.controller.auth.Jwt;
import io.ksmc.controller.auth.LoginRateLimiter;
import io.ksmc.controller.auth.OidcClient;
import io.ksmc.controller.auth.OidcSettings;
import io.ksmc.controller.bridge.BridgeHub;
import io.ksmc.controller.bridge.PlayerService;
import io.ksmc.controller.health.HealthRegistry;
import io.ksmc.controller.health.KubernetesHealthCheck;
import io.ksmc.controller.http.ActionApi;
import io.ksmc.controller.http.ApiSupport;
import io.ksmc.controller.http.AuditLog;
import io.ksmc.controller.http.AuthApi;
import io.ksmc.controller.http.ConsoleApi;
import io.ksmc.controller.http.EventsApi;
import io.ksmc.controller.http.OpenApiDocs;
import io.ksmc.controller.http.HttpServer;
import io.ksmc.controller.http.LogLevelApi;
import io.ksmc.controller.metrics.ControllerMetrics;
import io.ksmc.controller.http.ModuleApi;
import io.ksmc.controller.http.NetworkBackupApi;
import io.ksmc.controller.http.ResourceApi;
import io.ksmc.controller.http.OidcApi;
import io.ksmc.controller.http.SessionAuthenticator;
import io.ksmc.controller.http.TemplateFilesApi;
import io.ksmc.controller.internal.InternalApi;
import io.ksmc.controller.internal.PodAuthenticator;
import io.ksmc.controller.messaging.NatsAuthCallout;
import io.ksmc.controller.messaging.NatsConnector;
import io.ksmc.controller.messaging.SigningKey;
import io.ksmc.controller.module.DefaultModuleContext;
import io.ksmc.controller.module.ModuleHost;
import io.ksmc.controller.module.ModuleSources;
import io.ksmc.controller.reconciler.CloudServiceReconciler;
import io.ksmc.controller.reconciler.EventRecorder;
import io.ksmc.controller.reconciler.KsmcModuleReconciler;
import io.ksmc.controller.reconciler.ServiceDeletionWatcher;
import io.ksmc.controller.reconciler.ServiceGroupReconciler;
import io.ksmc.controller.reconciler.ServiceTaskReconciler;
import io.ksmc.controller.reconciler.SoftwareDefinitionReconciler;
import io.ksmc.controller.service.ArtifactCache;
import io.ksmc.controller.service.GeyserPlugins;
import io.ksmc.controller.service.ModrinthMods;
import io.ksmc.controller.service.PodFactory;
import io.ksmc.controller.service.ServiceManifestBuilder;
import io.ksmc.controller.service.ServiceSoftware;
import io.ksmc.controller.software.BuildJobRunner;
import io.ksmc.controller.software.JdkResolverContext;
import io.ksmc.controller.software.SoftwareCatalog;
import io.ksmc.controller.storage.FileArtifactStorage;
import io.ksmc.controller.storage.MirroredStorage;
import io.ksmc.controller.storage.S3ArtifactStorage;
import io.ksmc.controller.storage.S3Config;
import io.ksmc.controller.task.ScalingStrategies;
import io.ksmc.controller.template.ConfigMapTemplateSource;
import io.ksmc.controller.template.GitTemplateSource;
import io.ksmc.controller.template.HttpTemplateSource;
import io.ksmc.controller.template.StorageTemplateSource;
import io.ksmc.controller.template.TemplateResolver;
import io.ksmc.wire.messaging.MessagingTransport;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Point d'entrée du controller Ksmc : opérateur Kubernetes + serveur HTTP + connexion NATS. */
public final class KsmcController {
    private static final Logger LOG = LoggerFactory.getLogger(KsmcController.class);

    public static void main(String[] args) throws Exception {
        if ("worker".equals(System.getenv("KSMC_ROLE"))) {
            KsmcWorker.run(ControllerConfig.fromEnv(System.getenv()));
            return;
        }
        if (args.length > 0 && args[0].equals("gateway")) {
            io.ksmc.controller.task.Gateway.main(args);
            return;
        }
        ControllerConfig config = ControllerConfig.fromEnv(System.getenv());
        LOG.info("Démarrage de Ksmc controller (namespace {})", config.namespace());
        Clock clock = Clock.systemUTC();

        KubernetesClient client = new KubernetesClientBuilder().build();
        Leadership leadership = awaitLeadership(client, config);
        // Controllers actifs en parallèle : le coordinateur prend aussi sa part des ressources (seul membre sans workers).
        io.ksmc.controller.shard.Membership membership = leadership == null ? null
                : new io.ksmc.controller.shard.Membership(client, config.namespace(), config.podName(), clock,
                        io.ksmc.controller.shard.Membership.Timing.DEFAULT, () -> Runtime.getRuntime().halt(1)).start();
        io.ksmc.controller.shard.Ownership ownership = membership == null ? io.ksmc.controller.shard.Ownership.ALL : membership;
        HealthRegistry health = new HealthRegistry();
        health.register(new KubernetesHealthCheck(client, clock));

        PodAuthenticator podAuth = new PodAuthenticator(client, clock);
        SigningKey signingKey = SigningKey.load(client, config.namespace());
        // Multi-cluster : le principal répond à l'auth callout (jetons des membres vérifiés par eux) ; un membre ne fait que vérifier.
        java.util.concurrent.atomic.AtomicReference<NatsConnector> natsRef = new java.util.concurrent.atomic.AtomicReference<>();
        NatsConnector nats = new NatsConnector(config, config.natsCallout() && !config.clusterMember()
                ? NatsAuthCallout.create(client, config.namespace(), podAuth, clock,
                        io.ksmc.controller.cluster.ClusterFederation.remote(() -> natsRef.get().messaging(), config.namespace()))
                : null, signingKey);
        natsRef.set(nats);
        health.register(nats);

        NetworkBackups.applyPending(client, config.namespace(), Path.of(config.dataDir()));
        FileArtifactStorage volume = new FileArtifactStorage(Path.of(config.dataDir())).removeUnfinishedWrites();
        // Stockage S3 principal : templates et sauvegardes du volume déplacés (templates avant tout, sauvegardes en arrière-plan).
        io.ksmc.api.spi.ArtifactStorage primary = volume;
        var primaryS3 = S3Config.primary(System.getenv());
        if (primaryS3.isPresent()) {
            S3ArtifactStorage s3 = new S3ArtifactStorage(primaryS3.get(), clock);
            io.ksmc.controller.storage.StorageMigration.moveTemplates(Path.of(config.dataDir()), s3);
            Thread.ofVirtual().name("ksmc-storage-migration").start(() -> {
                try {
                    io.ksmc.controller.storage.StorageMigration.copyMissing(volume, s3, "backups/");
                } catch (IOException | RuntimeException e) {
                    LOG.warn("Recopie des sauvegardes du volume vers S3 : {} (reprise au prochain démarrage)", e.toString());
                }
            });
            primary = s3;
            LOG.info("Stockage principal : S3 {}", primaryS3.get());
        }
        io.ksmc.api.spi.ArtifactStorage storage = primary;
        HttpClient httpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
        // Extensions des modules (SPI) : reliées aux registres des consommateurs.
        ExtensionRegistry extensions = new ExtensionRegistry(e -> LOG.warn("Module : {}", e.toString()));
        SoftwareCatalog catalog = new SoftwareCatalog(new JdkResolverContext(), clock);
        catalog.register(new io.ksmc.controller.software.UploadResolver(storage));
        extensions.bind(SoftwareResolver.class, catalog::register, catalog::unregister);
        TemplateResolver templates = new TemplateResolver(List.of(new StorageTemplateSource(), new GitTemplateSource(),
                new HttpTemplateSource(httpClient), new ConfigMapTemplateSource()));
        extensions.bind(TemplateSourceProvider.class, templates::register, templates::unregister);
        ScalingStrategies scaling = new ScalingStrategies();
        extensions.bind(ScalingStrategy.class, scaling::register, scaling::unregister);
        ArtifactCache artifacts = new ArtifactCache(storage, httpClient);
        ServiceSoftware software = new ServiceSoftware(client, catalog, artifacts,
                new BuildJobRunner(client, storage, config), config);
        ServiceManifestBuilder manifests = new ServiceManifestBuilder(client, software, templates, storage, config)
                .withMods(new ModrinthMods(new JdkResolverContext(), clock))
                .withGeyser(new GeyserPlugins(new JdkResolverContext(), clock));
        EventRecorder events = new EventRecorder(client);
        // Multi-cluster : rapports des seuls services de ce cluster ; registre des joueurs tenu par le principal.
        io.ksmc.controller.cluster.LocalServices localServices = config.clusterName().isEmpty() ? null
                : new io.ksmc.controller.cluster.LocalServices(client, config.namespace());
        io.ksmc.controller.shard.Ownership reports = localServices == null ? ownership
                : key -> localServices.owns(key) && ownership.owns(key);
        BridgeHub bridges = new BridgeHub(client, config.namespace(), nats, clock).withOwnership(reports, !config.clusterMember());
        nats.onReady(m -> {
            try {
                bridges.attach(m);
                if (config.clusterMember()) {
                    io.ksmc.controller.cluster.ClusterFederation.serve(m, config.namespace(), config.clusterName(),
                            NatsAuthCallout.localServices(client, config.namespace(), podAuth), clock);
                } else {
                    m.ensureBucket(io.ksmc.controller.cluster.ClusterFederation.BUCKET, java.time.Duration.ofMinutes(2));
                }
            } catch (Exception e) {
                throw new IllegalStateException("bridge hub: " + e.getMessage(), e);
            }
        });
        nats.connectAsync();

        ControllerMetrics metrics = new ControllerMetrics(new ControllerMetrics.ClusterView() {
            public List<CloudService> services() {
                return client.resources(CloudService.class).inNamespace(config.namespace()).list().getItems();
            }

            public List<ServiceTask> tasks() {
                return client.resources(ServiceTask.class).inNamespace(config.namespace()).list().getItems();
            }

            public List<KsmcModule> modules() {
                return client.resources(KsmcModule.class).inNamespace(config.namespace()).list().getItems();
            }
        }, clock).tracing(io.ksmc.controller.metrics.Tracing.fromEnvironment(System.getenv()));
        bridges.onFrozen(metrics::serviceFrozen);
        // Sauvegardes recopiées hors du cluster si un stockage S3 est configuré.
        MirroredStorage mirror = S3Config.backups(System.getenv())
                .map(s3 -> new MirroredStorage(storage, new S3ArtifactStorage(s3, clock), "backups/", clock)).orElse(null);
        BackupManager backups = new BackupManager(client, mirror == null ? storage : mirror, nats::sendCommand, events,
                metrics::backupFinished, clock);
        manifests.withBackups(backups);
        if (mirror != null) {
            metrics.backupCopiesPending(mirror::missing);
            mirror.onCopy((key, error) -> {
                metrics.backupCopied(error == null);
                backups.copied(key, error);
            }).start();
        }

        NetworkBackups networkBackups = new NetworkBackups(client, config.namespace(), mirror == null ? storage : mirror,
                Path.of(config.dataDir()), metrics::networkBackupFinished, () -> System.exit(0),
                task -> Thread.ofVirtual().name("ksmc-network-backup").start(task), clock);

        // Client laissé ouvert à l'arrêt de l'opérateur : il sert encore au journal d'audit et à rendre le verrou.
        Operator operator = new Operator(o -> o.withKubernetesClient(client).withCloseClientOnStop(false)
                .withUseSSAToPatchPrimaryResource(false)
                .withMetrics(metrics));
        register(operator, config, new SoftwareDefinitionReconciler(catalog).withOwnership(ownership));
        register(operator, config, new CloudServiceReconciler(client, software,
                new PodFactory(config, () -> extensions.all(ServicePodCustomizer.class))
                        .withSigningKey(signingKey.encodedPublicKey), events, nats, bridges, clock)
                .withStartObserver(metrics::serviceStarted).withOwnership(ownership));
        register(operator, config, new ServiceTaskReconciler(client, scaling, events, nats, bridges, clock).withOwnership(ownership));
        register(operator, config, new ServiceGroupReconciler().withOwnership(ownership));

        // Modules : chaque module voit l'API publique, son registre et la messagerie du controller.
        Path dataDir = Path.of(config.dataDir());
        ModuleHost modules = new ModuleHost(extensions, (descriptor, scope, moduleConfig, loader) ->
                new DefaultModuleContext(descriptor, scope, moduleConfig, loader, client, config.namespace(),
                        () -> {
                            // Transport fourni par un module (ex. Redis) prioritaire sur NATS pour les modules.
                            List<MessagingTransport> transports = extensions.all(MessagingTransport.class);
                            return transports.isEmpty() ? nats.messaging() : transports.getFirst();
                        }, dataDir.resolve("module-data"), metrics.registry())
                        .withSigning(nats::messaging, signingKey));
        ModuleSources moduleSources = new ModuleSources(storage, artifacts, httpClient, dataDir.resolve("module-jars"),
                Path.of(config.builtinModulesDir()));
        KsmcModuleReconciler moduleReconciler = new KsmcModuleReconciler(client, config.namespace(), modules, moduleSources);
        if (config.clusterMember()) {
            LOG.info("Cluster membre {} : les modules tournent sur le cluster principal", config.clusterName());
        } else {
            register(operator, config, moduleReconciler);
        }
        Thread.ofVirtual().name("ksmc-module-sweep").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(15_000);
                } catch (InterruptedException e) {
                    return;
                }
                if (!config.clusterMember()) {
                    moduleReconciler.sweep();
                }
                if (membership != null) {
                    // les workers ne chargent pas les modules : leurs extensions de services imposent que le coordinateur fasse tout
                    membership.exclusive(!extensions.all(ServicePodCustomizer.class).isEmpty() || !extensions.all(ScalingStrategy.class).isEmpty()
                            || !extensions.all(TemplateSourceProvider.class).isEmpty() || !extensions.all(SoftwareResolver.class).isEmpty());
                }
            }
        });
        operator.start();
        ServiceDeletionWatcher deletions = new ServiceDeletionWatcher(nats, bridges).start(client, config.namespace());
        io.ksmc.controller.backup.VolumeSnapshots snapshots = new io.ksmc.controller.backup.VolumeSnapshots(client, nats::sendCommand, events, clock);
        BackupScheduler backupScheduler = new BackupScheduler(client, config.namespace(), backups, events, clock).withSnapshots(snapshots).start();

        NetworkBackupScheduler networkBackupScheduler = new NetworkBackupScheduler(networkBackups, System.getenv(), clock).start();

        InternalApi internal = new InternalApi(podAuth, client, storage, manifests,
                config.bridgesDir(), backups);
        // API publique : comptes (Secret ksmc-accounts), sessions JWT, jetons d'API, audit.
        AccountStore accounts = new AccountStore(client, config.namespace(), clock);
        try {
            accounts.bootstrap(config.adminPassword());
        } catch (RuntimeException e) {
            LOG.error("Initialisation des comptes impossible : {}", e.getMessage());
        }
        Jwt jwt = new Jwt(jwtKey(config), clock);
        SessionAuthenticator sessions = new SessionAuthenticator(accounts, jwt);
        AuditLog audit = new AuditLog(client, config.namespace(), clock, () -> extensions.all(AuditSink.class));
        AuthApi authApi = new AuthApi(accounts, jwt, new LoginRateLimiter(10, Duration.ofMinutes(1), clock),
                new LoginRateLimiter(50, Duration.ofMinutes(1), clock), extensions, audit);
        OidcApi oidcApi = new OidcApi(OidcSettings.fromEnv(System.getenv()).map(s -> new OidcClient(s, clock)).orElse(null), accounts, authApi,
                jwt, new LoginRateLimiter(50, Duration.ofMinutes(1), clock), audit);
        ModuleApi moduleApi = new ModuleApi(extensions, sessions);
        PlayerService players = new PlayerService(nats::messaging);
        ResourceApi resourceApi = new ResourceApi(client, config.namespace(), players, audit);
        ActionApi actionApi = new ActionApi(client, config.namespace(), nats::sendCommand, players, audit);
        TemplateFilesApi templateFiles = new TemplateFilesApi(storage, audit);
        var softwareArtifacts = new io.ksmc.controller.http.SoftwareArtifactsApi(client, config.namespace(), storage, catalog, audit);
        BackupApi backupApi = new BackupApi(client, config.namespace(), backups, audit).withSnapshots(snapshots);
        EventsApi eventsApi = new EventsApi(sessions, nats::messaging, audit);
        ConsoleApi consoleApi = new ConsoleApi(client, config.namespace(), sessions,
                ConsoleApi.kubernetes(client, config.namespace()), nats::sendCommand, audit);
        HttpServer http = new HttpServer(health, List.of(new ApiSupport(sessions), authApi, oidcApi, actionApi, resourceApi,
                templateFiles, softwareArtifacts, backupApi, new NetworkBackupApi(networkBackups, audit), eventsApi, consoleApi, new OpenApiDocs(), internal, moduleApi, new LogLevelApi(audit)), metrics)
                .start(config.httpPort());
        LOG.info("HTTP prêt sur le port {}", http.port());
        if (leadership != null) {
            leadership.publish();
        }

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            LOG.info("Arrêt du controller");
            http.close();
            backupScheduler.close();
            networkBackupScheduler.close();
            if (mirror != null) {
                mirror.close();
            }
            operator.stop();
            if (membership != null) {
                membership.close();
            }
            deletions.close();
            modules.disableAll();
            audit.close();
            nats.close();
            if (leadership != null) {
                leadership.close(); // en dernier : le remplaçant démarre dès que le verrou est rendu
            }
            client.close();
        }, "ksmc-shutdown"));
    }

    /** Attend d'être le controller actif ; {@code null} hors cluster (nom du Pod inconnu), où il n'y a pas d'élection. */
    private static Leadership awaitLeadership(KubernetesClient client, ControllerConfig config) throws IOException {
        if (config.podName() == null || config.podName().isBlank()) {
            return null;
        }
        // halt : un arrêt propre continuerait d'écrire pendant que le remplaçant démarre.
        Leadership leadership = new Leadership(client, config.namespace(), config.podName(),
                () -> Runtime.getRuntime().halt(1)).start();
        StandbyServer standby = new StandbyServer(config.httpPort(), leadership::hasOtherLeader);
        leadership.await();
        standby.close(); // libère le port de l'API
        return leadership;
    }

    /** Clé de signature des sessions (Secret {@code ksmc-jwt}) ; à défaut, aléatoire (sessions perdues au redémarrage). */
    private static byte[] jwtKey(ControllerConfig config) {
        if (config.jwtKey() != null && config.jwtKey().length() >= 32) {
            return config.jwtKey().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        LOG.warn("KSMC_JWT_KEY absente : clé de session aléatoire (les sessions ne survivent pas au redémarrage)");
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        return key;
    }

    /** Enregistre un reconciler limité au namespace d'installation. */
    private static void register(Operator operator, ControllerConfig config, Reconciler<?> reconciler) {
        operator.register(reconciler, o -> o.settingNamespace(config.namespace()));
    }

    private KsmcController() {
    }
}

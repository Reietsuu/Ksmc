package io.ksmc.controller.service;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceSpec;
import io.ksmc.api.model.Environment;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTaskSpec;
import io.ksmc.api.model.ServiceTemplate;
import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.model.TemplateRef;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ArtifactStorage;
import io.ksmc.api.spi.TemplateContext;
import io.ksmc.controller.backup.BackupManager;
import io.ksmc.controller.ControllerConfig;
import io.ksmc.controller.internal.ManifestProvider;
import io.ksmc.controller.task.ProxyExposure;
import io.ksmc.controller.template.TemplateResolver;
import io.ksmc.wire.manifest.ServiceManifest;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Construit le {@link ServiceManifest} d'un service à la demande de son Pod. */
public final class ServiceManifestBuilder implements ManifestProvider {
    /** Montage du secret de forwarding dans les Pods. */
    public static final String FORWARDING_SECRET_FILE = "/var/run/ksmc/forwarding/secret";
    /** Dossier des templates de type image copiés par les initContainers. */
    public static final String IMAGE_TEMPLATES_DIR = "/ksmc/image-templates";
    private static final Set<String> NOGUI_FAMILIES = Set.of("paper", "spigot", "fabric", "sponge", "generic");

    private final KubernetesClient client;
    private final ServiceSoftware software;
    private final TemplateResolver templates;
    private final ArtifactStorage storage;
    private final ControllerConfig config;
    private final BridgeArtifacts bridges;
    private ModrinthMods mods;
    private GeyserPlugins geyser;
    private BackupManager backups;

    public ServiceManifestBuilder(KubernetesClient client, ServiceSoftware software, TemplateResolver templates,
            ArtifactStorage storage, ControllerConfig config) {
        this.client = client;
        this.software = software;
        this.templates = templates;
        this.storage = storage;
        this.config = config;
        this.bridges = new BridgeArtifacts(config.bridgesDir());
    }

    /** Active l'ajout automatique des mods de forwarding (Modrinth). */
    public ServiceManifestBuilder withMods(ModrinthMods mods) {
        this.mods = mods;
        return this;
    }

    /** Active les joueurs Bedrock sur les proxies qui le demandent ({@code expose.bedrock}). */
    public ServiceManifestBuilder withGeyser(GeyserPlugins geyser) {
        this.geyser = geyser;
        return this;
    }

    /** Active les restaurations de sauvegardes. */
    public ServiceManifestBuilder withBackups(BackupManager backups) {
        this.backups = backups;
        return this;
    }

    @Override
    public Optional<Object> manifest(String namespace, String name) throws Exception {
        CloudService svc = client.resources(CloudService.class).inNamespace(namespace).withName(name).get();
        return svc == null ? Optional.empty() : Optional.of(build(svc));
    }

    public ServiceManifest build(CloudService svc) throws Exception {
        String ns = svc.getMetadata().getNamespace();
        CloudServiceSpec spec = svc.getSpec();
        ServiceSoftware.Setup setup = software.resolve(svc);
        ServiceSoftware.ArtifactStatus artifact = software.ensureArtifact(ns, setup);
        switch (artifact.availability()) {
            case WAITING -> throw new RetryLaterException(artifact.message(), 10);
            case FAILED -> throw new ServiceFailureException("SoftwareDownloadFailed", artifact.message());
            default -> { }
        }

        ServiceManifest m = new ServiceManifest();
        m.namespace = ns;
        m.service = svc.getMetadata().getName();
        m.task = spec.task;
        m.environment = spec.environment == Environment.PROXY ? "proxy" : "server";
        m.family = setup.family();
        m.softwareVersion = setup.resolved().version();
        m.softwareBuild = setup.resolved().build();
        m.staticService = spec.staticService;
        m.acceptEula = config.acceptEula();
        m.properties.putAll(spec.properties);

        ArtifactPlan plan = setup.resolved().plan();
        ServiceManifest.Artifact a = new ServiceManifest.Artifact();
        a.url = "/internal/v1/files/" + ArtifactCache.storageKey(plan);
        if (plan instanceof ArtifactPlan.Download d) {
            a.target = d.target();
        } else {
            a.extract = true;
        }
        m.artifacts.add(a);
        boolean bridged = false;
        if (spec.bridge == null || spec.bridge.enabled) {
            var bridge = bridges.forFamily(m.family, m.softwareVersion);
            bridge.ifPresent(m.artifacts::add);
            bridged = bridge.isPresent();
        }

        addTemplates(svc, m);
        network(svc, setup, m);
        addRequiredMods(m, bridged);
        ServiceTaskSpec bedrock = addBedrock(svc, m);
        launch(svc, setup, m, bedrock);

        if (backups != null) {
            m.restore = backups.restoreFor(svc);
        }
        if (spec.deployOnStop != null) {
            m.deployOnStop = new ServiceManifest.Deploy();
            m.deployOnStop.url = "/internal/v1/services/" + ns + "/" + m.service + "/deploy?template="
                    + ArtifactStorage.normalize(spec.deployOnStop.template);
            m.deployOnStop.excludes.addAll(spec.deployOnStop.excludes);
        }
        return m;
    }

    private void addTemplates(CloudService svc, ServiceManifest m) throws ServiceFailureException {
        String ns = svc.getMetadata().getNamespace();
        TemplateContext ctx = new TemplateContext(ns, client, storage);
        List<TemplateRef> refs = svc.getSpec().templates;
        for (int i = 0; i < refs.size(); i++) {
            TemplateRef ref = refs.get(i);
            boolean optional = Boolean.TRUE.equals(ref.optional);
            ServiceTemplate tpl = client.resources(ServiceTemplate.class).inNamespace(ns).withName(ref.name).get();
            if (tpl == null) {
                if (optional) {
                    continue;
                }
                throw new ServiceFailureException("TemplateUnavailable", "ServiceTemplate '" + ref.name + "' not found");
            }
            ServiceManifest.Template t = new ServiceManifest.Template();
            t.name = ref.name;
            t.optional = optional;
            if (tpl.getSpec().image != null) {
                t.localPath = IMAGE_TEMPLATES_DIR + "/" + i;
            } else {
                try {
                    t.url = "/internal/v1/files/" + templates.resolve(tpl, ctx).key();
                } catch (IOException | RuntimeException e) {
                    if (optional) {
                        continue;
                    }
                    throw new ServiceFailureException("TemplateUnavailable", ref.name + ": " + e.getMessage());
                }
            }
            m.templates.add(t);
        }
    }

    /**
     * Mods requis sur Fabric : Fabric API (bridge Ksmc et FabricProxy-Lite) et FabricProxy-Lite pour le forwarding
     * moderne (Velocity).
     */
    private void addRequiredMods(ServiceManifest m, boolean bridged)
            throws RetryLaterException, ServiceFailureException, IOException {
        if (mods == null || !"fabric".equals(m.family)) {
            return;
        }
        List<String> projects = new java.util.ArrayList<>();
        if ("modern".equals(m.network.forwarding)) {
            projects.add("fabricproxy-lite");
        }
        if (bridged || !projects.isEmpty()) {
            projects.add("fabric-api");
        }
        for (String project : projects) {
            var plan = mods.latest(project, "fabric", m.softwareVersion);
            if (plan.isEmpty()) {
                throw new ServiceFailureException("ForwardingModUnavailable",
                        project + " is not available for Minecraft " + m.softwareVersion
                                + " (set bridge.forwarding: none or legacy)");
            }
            addDownload(m, plan.get());
        }
    }

    private void addDownload(ServiceManifest m, ArtifactPlan.Download plan)
            throws RetryLaterException, ServiceFailureException, IOException {
        ServiceSoftware.ArtifactStatus st = software.ensureDownload(plan);
        if (st.availability() == ServiceSoftware.Availability.WAITING) {
            throw new RetryLaterException(st.message(), 5);
        }
        if (st.availability() == ServiceSoftware.Availability.FAILED) {
            throw new ServiceFailureException("SoftwareDownloadFailed", st.message());
        }
        ServiceManifest.Artifact a = new ServiceManifest.Artifact();
        a.url = "/internal/v1/files/" + ArtifactCache.storageKey(plan);
        a.target = plan.target();
        m.artifacts.add(a);
    }

    /** Geyser et Floodgate sur un proxy qui accepte les joueurs Bedrock ; renvoie la spec de sa task, ou {@code null}. */
    private ServiceTaskSpec addBedrock(CloudService svc, ServiceManifest m)
            throws RetryLaterException, ServiceFailureException, IOException {
        if (geyser == null || svc.getSpec().environment != Environment.PROXY || svc.getSpec().task == null) {
            return null;
        }
        ServiceTask task = client.resources(ServiceTask.class).inNamespace(svc.getMetadata().getNamespace())
                .withName(svc.getSpec().task).get();
        if (task == null || task.getSpec().expose == null || task.getSpec().expose.bedrock == null) {
            return null;
        }
        List<ArtifactPlan.Download> plugins = geyser.forFamily(m.family);
        if (plugins.isEmpty()) {
            throw new ServiceFailureException("BedrockUnavailable", "expose.bedrock requires Velocity or BungeeCord, not " + m.family);
        }
        for (ArtifactPlan.Download plugin : plugins) {
            addDownload(m, plugin);
        }
        return task.getSpec();
    }

    private List<String> bedrockOptions(CloudService svc, ServiceTaskSpec task) throws RetryLaterException {
        String ns = svc.getMetadata().getNamespace();
        ServiceTaskSpec.Expose bedrock = task.expose;
        if (!ProxyExposure.bedrockPerProxy(task)) {
            return ProxyExposure.bedrockOptions(bedrock, client.services().inNamespace(ns).withName(svc.getSpec().task).get());
        }
        List<String> options = ProxyExposure.bedrockOptions(bedrock,
                client.services().inNamespace(ns).withName(ProxyExposure.mediaServiceName(svc.getMetadata().getName())).get(), true);
        if (options == null) {
            throw new RetryLaterException("waiting for the address of the Bedrock Service of " + svc.getMetadata().getName(), 5);
        }
        return options;
    }

    private void network(CloudService svc, ServiceSoftware.Setup setup, ServiceManifest m) {
        ServiceManifest.NetworkConfig net = m.network;
        net.forwardingSecretFile = FORWARDING_SECRET_FILE;
        String override = svc.getSpec().bridge == null ? null : svc.getSpec().bridge.forwarding;
        ServiceTask task = svc.getSpec().task == null ? null : client.resources(ServiceTask.class)
                .inNamespace(svc.getMetadata().getNamespace()).withName(svc.getSpec().task).get();
        if (svc.getSpec().environment == Environment.PROXY) {
            net.forwarding = override != null ? override : "bungeecord".equals(m.family) ? "legacy" : "modern";
            if (task != null && task.getSpec().expose != null) {
                // le répartiteur envoie toujours l'adresse du joueur en PROXY protocol
                net.proxyProtocol = task.getSpec().expose.proxyProtocol || task.getSpec().expose.gateway != null;
                net.maxPlayers = task.getSpec().expose.maxPlayers;
            }
            net.motd = svc.getSpec().properties.get("ksmc.motd");
        } else {
            net.forwarding = override != null ? override : namespaceForwarding(svc.getMetadata().getNamespace(), m.family);
        }
    }

    /**
     * Forwarding attendu par les proxies du namespace : {@code modern} si un proxy Velocity (non legacy) existe,
     * sinon {@code legacy} si un proxy existe, sinon {@code none}. Forge/NeoForge : {@code none} par défaut
     * (dépend du mod de forwarding installé par l'utilisateur, réglable par {@code bridge.forwarding}).
     */
    String namespaceForwarding(String ns, String family) {
        if ("forge".equals(family) || "neoforge".equals(family)) {
            return "none";
        }
        String mode = "none";
        // Les tasks proxy existent avant leurs services : elles comptent même si aucun proxy ne tourne encore.
        List<String[]> proxies = new java.util.ArrayList<>();
        for (ServiceTask t : client.resources(ServiceTask.class).inNamespace(ns).list().getItems()) {
            if (t.getSpec().environment == Environment.PROXY && t.getSpec().enabled) {
                proxies.add(new String[] {t.getSpec().software.name, t.getSpec().bridge == null ? null : t.getSpec().bridge.forwarding});
            }
        }
        for (CloudService proxy : client.resources(CloudService.class).inNamespace(ns)
                .withLabel(Ksmc.LABEL_ENVIRONMENT, "proxy").list().getItems()) {
            proxies.add(new String[] {proxy.getSpec().software.name,
                    proxy.getSpec().bridge == null ? null : proxy.getSpec().bridge.forwarding});
        }
        for (String[] proxy : proxies) {
            SoftwareDefinition def = client.resources(SoftwareDefinition.class).inNamespace(ns).withName(proxy[0]).get();
            boolean velocity = def != null && def.getSpec().family.name().equals("VELOCITY");
            String proxyMode = proxy[1] != null ? proxy[1] : velocity ? "modern" : "legacy";
            if ("modern".equals(proxyMode)) {
                return "modern";
            }
            if ("legacy".equals(proxyMode)) {
                mode = "legacy";
            }
        }
        return mode;
    }

    private void launch(CloudService svc, ServiceSoftware.Setup setup, ServiceManifest m, ServiceTaskSpec bedrock)
            throws RetryLaterException {
        CloudServiceSpec spec = svc.getSpec();
        var defLaunch = setup.definition().getSpec().launch;
        ServiceManifest.Launch l = m.launch;
        l.jvmOptions.add("-Xms" + spec.memoryMb + "M");
        l.jvmOptions.add("-Xmx" + spec.memoryMb + "M");
        if (defLaunch != null) {
            l.jvmOptions.addAll(defLaunch.jvmOptions);
        }
        if (bedrock != null) {
            l.jvmOptions.addAll(bedrockOptions(svc, bedrock));
        }
        l.jvmOptions.addAll(spec.jvmOptions);
        l.args.addAll(setup.resolved().launch());
        if (NOGUI_FAMILIES.contains(m.family) && !l.args.contains("nogui")) {
            l.args.add("nogui");
        }
        if (defLaunch != null) {
            l.args.addAll(defLaunch.args);
        }
        l.args.addAll(spec.processArgs);
        l.stopCommand = defLaunch != null && defLaunch.stopCommand != null ? defLaunch.stopCommand
                : "bungeecord".equals(m.family) ? "end" : "stop";
        l.stopTimeoutSeconds = spec.stopTimeoutSeconds;
    }
}

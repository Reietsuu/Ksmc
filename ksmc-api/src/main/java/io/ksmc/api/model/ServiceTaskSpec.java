package io.ksmc.api.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.fabric8.generator.annotation.Default;
import io.fabric8.generator.annotation.Max;
import io.fabric8.generator.annotation.Min;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.ValidationRule;
import io.fabric8.kubernetes.api.model.ResourceRequirements;
import io.fabric8.kubernetes.model.annotation.SpecReplicas;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
@ValidationRule(value = "self.maxServiceCount == -1 || self.maxServiceCount >= self.minServiceCount",
        message = "maxServiceCount must be -1 or >= minServiceCount")
@ValidationRule(value = "!has(self.backup) || (has(self.static) && self.static)",
        message = "backup requires static: true")
@ValidationRule(value = "!has(self.expose) || !has(self.expose.gateway) || (self.environment == 'proxy' && !has(self.expose.bedrock))",
        message = "expose.gateway requires a proxy task without expose.bedrock (Bedrock players connect to the proxies directly)")
@ValidationRule(value = "!has(self.expose) || !has(self.expose.bedrock) || self.environment == 'proxy'",
        message = "expose.bedrock requires a proxy task")
@ValidationRule(value = "!has(self.expose) || !has(self.expose.bedrock) || self.maxServiceCount == 1"
        + " || (self.expose.type == 'NodePort' && size(self.expose.bedrock.advertiseAddresses) > 0)"
        + " || (self.expose.type == 'LoadBalancer' && size(self.expose.bedrock.advertiseAddresses) == 0)",
        message = "expose.bedrock with several proxies gives each one its own UDP address: use type NodePort with advertiseAddresses"
                + " (the nodes' public addresses), or type LoadBalancer without advertiseAddresses")
public class ServiceTaskSpec extends RuntimeConfig {
    @Required
    public Environment environment;
    @Required
    public SoftwareRef software;
    /** Groupes appliqués, dans l'ordre. */
    public List<String> groups = new ArrayList<>();
    /** Mémoire maximale de la JVM (Mo). */
    @Min(256)
    @Default("1024")
    public int memoryMb = 1024;
    /** Ressources Kubernetes du conteneur ; par défaut dérivées de {@link #memoryMb}. */
    public ResourceRequirements resources;
    @Min(0)
    @Default("1")
    @SpecReplicas
    public int minServiceCount = 1;
    /** -1 = illimité. */
    @Min(-1)
    @Default("-1")
    public int maxServiceCount = -1;
    /** Services démarrés manuellement en plus du minimum. */
    @Min(0)
    @Default("0")
    public int extraServices;
    /** Services statiques : nom et données persistants. */
    @JsonProperty("static")
    public boolean staticServices;
    @Default("true")
    public boolean enabled = true;
    public boolean maintenance;
    @Min(1)
    @Max(3600)
    @Default("30")
    public int stopTimeoutSeconds = 30;
    public UpdateStrategy updateStrategy;
    public StorageSpec storage;
    public DeployOnStop deployOnStop;
    /** Sauvegardes planifiées des services (tasks statiques) ; modifiable sans redémarrer les services. */
    public Backup backup;
    /** Serveurs : participation au routage fallback/lobby des proxies. */
    public Fallback fallback;
    /** Proxies : exposition hors du cluster. */
    public Expose expose;
    /** Proxies : nom d'hôte → task serveur cible. */
    public Map<String, String> forcedHosts = new LinkedHashMap<>();
    public Bridge bridge;
    public Autoscaling autoscaling;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class UpdateStrategy {
        public enum Type { Recreate, RollingUpdate, OnRestart }

        @Default("RollingUpdate")
        public Type type = Type.RollingUpdate;
        @Min(1)
        @Default("1")
        public int maxUnavailable = 1;
        @Min(30)
        @Default("600")
        public int progressDeadlineSeconds = 600;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class StorageSpec {
        @Default("2Gi")
        public String size = "2Gi";
        public String storageClassName;
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public static class DeployOnStop {
        /** Template {@code storage} cible ({@code <préfixe>/<nom>}). */
        @Required
        public String template;
        /** Motifs glob exclus. */
        public List<String> excludes = new ArrayList<>();
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @ValidationRule(value = "!has(self.archives) || self.archives || has(self.volumeSnapshots)",
            message = "archives: false requires volumeSnapshots")
    public static class Backup {
        /** Expression cron Unix (ex. {@code 0 3 * * *}). */
        @Required
        public String schedule;
        @Default("UTC")
        public String timeZone = "UTC";
        /** Nombre de sauvegardes planifiées conservées par service ; les manuelles ne sont pas comptées. */
        @Min(1)
        @Default("7")
        public int keep = 7;
        /**
         * Une sauvegarde planifiée complète toutes les {@code fullEvery} ; les autres ne stockent que les fichiers modifiés depuis
         * cette complète. 1 : toutes complètes.
         */
        @Min(1)
        @Default("1")
        public int fullEvery = 1;
        /** Motifs glob exclus, en plus de {@code logs/}, {@code cache/}, {@code libraries/} et {@code versions/}. */
        public List<String> excludes = new ArrayList<>();
        /** {@code false} : pas d'archive de fichiers, seulement les snapshots de volume. */
        @Default("true")
        public boolean archives = true;
        /** Snapshots CSI du volume, pris au même horaire (le stockage du cluster doit les permettre). */
        public VolumeSnapshots volumeSnapshots;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class VolumeSnapshots {
        /** VolumeSnapshotClass ; vide : celle par défaut du cluster. */
        public String className;
        /** Snapshots planifiés conservés par service ; vide : {@code backup.keep}. */
        @Min(1)
        public Integer keep;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Fallback {
        public boolean enabled;
        @Default("0")
        public int priority;
        /** Permission requise pour être envoyé sur ce fallback. */
        public String permission;
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public static class Expose {
        public enum Type { LoadBalancer, NodePort, ClusterIP }

        @Default("LoadBalancer")
        public Type type = Type.LoadBalancer;
        @Min(1)
        @Max(65535)
        @Default("25565")
        public int port = 25565;
        @Min(30000)
        @Max(32767)
        public Integer nodePort;
        public Map<String, String> annotations = new LinkedHashMap<>();
        public Map<String, String> labels = new LinkedHashMap<>();
        public String externalTrafficPolicy;
        public List<String> loadBalancerSourceRanges = new ArrayList<>();
        public boolean proxyProtocol;
        /** Nombre maximal de joueurs affiché par le ping global. */
        public Integer maxPlayers;
        /** Joueurs Minecraft Bedrock : Geyser et Floodgate sont installés sur le proxy. */
        public Bedrock bedrock;
        /**
         * Répartiteur Ksmc devant les proxies : chaque connexion va au proxy le moins rempli, jamais à un proxy qui s'arrête,
         * avec l'adresse réelle du joueur (PROXY protocol).
         */
        public Gateway gateway;
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public static class Gateway {
        @Min(1)
        @Max(20)
        @Default("2")
        public int replicas = 2;
        /** Ressources du répartiteur ; défaut : 100m et 192Mi demandés, 384Mi au plus. */
        public ResourceRequirements resources;
        /**
         * Port ouvert directement sur les nœuds qui portent un répartiteur (bare metal, k3s) : l'adresse des joueurs arrive
         * intacte, sans load balancer. Un répartiteur par nœud au plus ; le Service de la task devient alors ClusterIP.
         */
        @Min(1)
        @Max(65535)
        public Integer hostPort;
        /** Anti-DDoS devant le réseau (ex. TCPShield) : seuls ses serveurs peuvent se connecter. */
        @ValidationRule(value = "has(self.provider) || (has(self.cidrs) && size(self.cidrs) > 0)",
                message = "expose.gateway.shield needs a provider or at least one cidr")
        public Shield shield;
    }

    /**
     * Anti-DDoS devant le répartiteur. Les connexions qui ne viennent pas de ses serveurs sont fermées aussitôt ; les autres
     * doivent commencer par un en-tête PROXY protocol, qui donne l'adresse réelle du joueur.
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public static class Shield {
        public enum Provider {
            /** Liste publiée par TCPShield (https://tcpshield.com/v4), relue toutes les heures. */
            @com.fasterxml.jackson.annotation.JsonProperty("tcpshield") TCPSHIELD
        }

        /** Fournisseur dont la liste d'adresses est connue de Ksmc ; vide : seulement {@link #cidrs}. */
        public Provider provider;
        /** Plages d'adresses autorisées en plus (ex. 198.51.100.0/24, 2001:db8::/32). */
        public List<String> cidrs = new ArrayList<>();
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public static class Bedrock {
        /** Port des joueurs Bedrock, ouvert en TCP et en UDP. */
        @Min(1)
        @Max(65535)
        @Default("19132")
        public int port = 19132;
        /** Avec type NodePort : port ouvert sur les nœuds, en TCP et en UDP. */
        @Min(30000)
        @Max(32767)
        public Integer nodePort;
        /**
         * Adresses publiques données aux joueurs (IP ou nom, port facultatif). Vide : celles du load balancer, sinon détection par Geyser.
         * Avec plusieurs proxies et le type NodePort : adresses des nœuds, auxquelles s'ajoute le port propre à chaque proxy.
         */
        public List<String> advertiseAddresses = new ArrayList<>();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Bridge {
        @Default("true")
        public boolean enabled = true;
        /** Mode de forwarding pour les serveurs moddés : modern, legacy ou none. */
        public String forwarding;
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public static class Autoscaling {
        /** Stratégies combinées (cible = maximum) : static, players, schedule, ou fournie par un module. */
        public List<String> strategies = new ArrayList<>();
        @Min(0.05)
        @Max(1.0)
        public Double scaleUpThreshold;
        @Min(0)
        public Integer idleStopSeconds;
        @Min(0)
        public Integer cooldownSeconds;
        @Min(1)
        public Integer maxConcurrentStarts;
        @Min(0)
        public Integer preparedServices;
        public List<ScheduleRule> schedule = new ArrayList<>();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ScheduleRule {
        /** Expression cron Unix de début de plage. */
        @Required
        public String from;
        /** Expression cron Unix de fin de plage. */
        @Required
        public String to;
        @Default("UTC")
        public String timeZone = "UTC";
        @Min(0)
        public int minServiceCount;
    }
}

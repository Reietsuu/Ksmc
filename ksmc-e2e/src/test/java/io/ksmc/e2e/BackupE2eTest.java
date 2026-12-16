package io.ksmc.e2e;

import static io.ksmc.e2e.E2eSupport.CLIENT;
import static io.ksmc.e2e.E2eSupport.NAMESPACE;
import static io.ksmc.e2e.E2eSupport.await;
import static io.ksmc.e2e.E2eSupport.editTask;
import static io.ksmc.e2e.E2eSupport.exec;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceStatus;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTaskSpec;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Sauvegarder un serveur statique sans l'arrêter, perdre le volume des sauvegardes, puis revenir en arrière depuis la copie S3. */
class BackupE2eTest {
    static final String TASK = "e2e-backup";
    static final String SERVICE = TASK + "-1";
    static final String BASE = "/api/v1/services/" + SERVICE + "/backups";
    static ApiClient api;

    @BeforeAll
    static void setUp() {
        api = new ApiClient();
    }

    @AfterAll
    static void tearDown() throws Exception {
        for (String id : ids()) {
            api.call("DELETE", BASE + "/" + id, api.admin(), null);
        }
        CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withName(TASK).delete();
        await("service supprimé", Duration.ofMinutes(2), () -> CLIENT.pods().inNamespace(NAMESPACE).withName(SERVICE).get() == null);
        CLIENT.persistentVolumeClaims().inNamespace(NAMESPACE).withName(SERVICE + "-data").delete();
        api.close();
    }

    static List<String> ids() {
        List<String> ids = new ArrayList<>();
        for (JsonNode b : ApiClient.json(api.call("GET", BASE, api.admin(), null)).path("backups")) {
            ids.add(b.get("id").asText());
        }
        return ids;
    }

    static boolean offsite(String id) {
        for (JsonNode b : ApiClient.json(api.call("GET", BASE, api.admin(), null)).path("backups")) {
            if (b.get("id").asText().equals(id)) {
                return b.path("offsite").asBoolean();
            }
        }
        return false;
    }

    static String controllerPod() {
        return CLIENT.pods().inNamespace(NAMESPACE).withLabel("app.kubernetes.io/component", "controller").list().getItems()
                .getFirst().getMetadata().getName();
    }

    static CloudService service() {
        return CLIENT.resources(CloudService.class).inNamespace(NAMESPACE).withName(SERVICE).get();
    }

    static String podUid() {
        var pod = CLIENT.pods().inNamespace(NAMESPACE).withName(SERVICE).get();
        return pod == null || pod.getMetadata().getDeletionTimestamp() != null ? null : pod.getMetadata().getUid();
    }

    static void awaitRunning(String otherThanPod) {
        await(SERVICE + " Running", Duration.ofMinutes(8), () -> {
            CloudService s = service();
            String uid = podUid();
            return uid != null && !uid.equals(otherThanPod) && s != null && s.getStatus() != null
                    && s.getStatus().phase == CloudServiceStatus.Phase.Running;
        });
    }

    @Test
    void scheduledBackupThenRestore() {
        CLIENT.resource(Serialization.unmarshal("""
                apiVersion: ksmc.io/v1alpha1
                kind: ServiceTask
                metadata: {name: %s}
                spec:
                  environment: server
                  software: {name: paper, version: latest}
                  memoryMb: 1024
                  minServiceCount: 1
                  static: true
                """.formatted(TASK), ServiceTask.class)).inNamespace(NAMESPACE).create();
        awaitRunning(null);
        String pod = podUid();
        exec(SERVICE, "echo avant > /server/marker.txt");

        editTask(TASK, t -> {
            t.getSpec().backup = new ServiceTaskSpec.Backup();
            t.getSpec().backup.schedule = "* * * * *";
            t.getSpec().backup.keep = 1;
        });
        await("sauvegarde planifiée", Duration.ofMinutes(5), () -> !ids().isEmpty());
        String first = ids().getFirst();
        await("rotation (keep: 1)", Duration.ofMinutes(5), () -> !ids().contains(first) && !ids().isEmpty());
        assertThat(ids()).hasSize(1);
        assertThat(podUid()).as("ni la planification ni la sauvegarde ne redémarrent le service").isEqualTo(pod);
        editTask(TASK, t -> t.getSpec().backup = null);

        // Une planifiée peut finir : la demande manuelle est alors refusée (BackupRunning) et répétée.
        String[] manual = new String[1];
        await("sauvegarde manuelle acceptée", Duration.ofMinutes(3), () -> {
            HttpResponse<String> r = api.call("POST", BASE, api.admin(), null);
            if (r.statusCode() != 202) {
                assertThat(r.body()).contains("BackupRunning");
                return false;
            }
            manual[0] = ApiClient.json(r).get("id").asText();
            return true;
        });
        await("sauvegarde manuelle reçue", Duration.ofMinutes(3), () -> ids().contains(manual[0]));

        await("copie hors du cluster", Duration.ofMinutes(3), () -> offsite(manual[0]));
        exec(controllerPod(), "controller", "rm -rf /data/backups");
        assertThat(exec(controllerPod(), "controller", "ls /data")).doesNotContain("backups");
        assertThat(ids()).as("liste lue depuis la copie").contains(manual[0]);

        exec(SERVICE, "echo apres > /server/marker.txt; echo x > /server/ajoute.txt");
        HttpResponse<String> restore = api.call("POST", BASE + "/" + manual[0] + "/restore", api.admin(), null);
        assertThat(restore.statusCode()).as(restore.body()).isEqualTo(202);
        awaitRunning(pod);

        assertThat(exec(SERVICE, "cat /server/marker.txt")).contains("avant").doesNotContain("apres");
        assertThat(exec(SERVICE, "ls /server")).contains("server.properties").doesNotContain("ajoute.txt");
        assertThat(exec(SERVICE, "ls /server/world")).contains("level.dat");
        await("demande de restauration retirée", Duration.ofMinutes(1), () -> service().getMetadata().getAnnotations() == null
                || !service().getMetadata().getAnnotations().containsKey(Ksmc.ANNOTATION_RESTORE));
        assertThat(ids()).as("restaurer ne consomme pas la sauvegarde").contains(manual[0]);
    }
}

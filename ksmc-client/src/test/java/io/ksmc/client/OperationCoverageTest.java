package io.ksmc.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Chaque opération figée de l'API ({@code api/rest-v1.txt}) a sa méthode dans le client, et réciproquement. */
class OperationCoverageTest {
    private static final List<Class<?>> PARTS = List.of(Resources.class, Services.class, Tasks.class, Templates.class,
            Modules.class, Software.class, Players.class, Auth.class, Accounts.class, Roles.class, Backups.class,
            Events.class, Admin.class);

    @Test
    void everyRestOperationHasAClientMethod() throws Exception {
        Path file = Path.of("..", "api", "rest-v1.txt");
        Set<String> api;
        try (Stream<String> lines = Files.lines(file)) {
            api = lines.map(String::trim).filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
        Set<String> client = new TreeSet<>();
        for (Class<?> c : PARTS) {
            for (Method m : c.getDeclaredMethods()) {
                Op op = m.getAnnotation(Op.class);
                if (op != null) {
                    client.addAll(List.of(op.value()));
                }
            }
        }
        assertThat(api).as("opérations de l'API sans méthode du client").isSubsetOf(client);
        assertThat(client).as("méthodes du client sans opération figée").isSubsetOf(api);
    }
}

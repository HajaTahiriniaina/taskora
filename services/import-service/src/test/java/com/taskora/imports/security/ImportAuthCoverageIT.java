package com.taskora.imports.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.ImportWebTestBase;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;

/**
 * SC-IMPORT-037 — test de couverture : toute route enregistrée par Spring MVC est au contrat et
 * exige un jeton ; les routes de T1 du contrat sont toutes servies.
 */
class ImportAuthCoverageIT extends ImportWebTestBase {
  private static final Path CONTRACT = Path.of("../../docs/contracts/openapi/import-service.yaml");

  @Autowired List<RequestMappingHandlerMapping> mappings;

  /** « MÉTHODE chemin » de chaque route enregistrée, hors page d'erreur. */
  private Set<String> registered() {
    Set<String> out = new TreeSet<>();
    for (RequestMappingHandlerMapping mapping : mappings) {
      mapping
          .getHandlerMethods()
          .forEach((info, handler) -> {
            if (!handler.getBeanType().getName().startsWith("com.taskora.")) {
              return;
            }
            assertThat(info.getMethodsCondition().getMethods())
                .as("méthode HTTP déclarée : %s", info)
                .isNotEmpty();
            for (String path : info.getPatternValues()) {
              info.getMethodsCondition().getMethods().forEach(m -> out.add(m.name() + " " + path));
            }
          });
    }
    return out;
  }

  /** Opérations du contrat : « MÉTHODE chemin » → operationId. */
  private static Map<String, String> contract() throws IOException {
    Map<String, String> out = new HashMap<>();
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      Map<String, Object> root = new Yaml().load(in);
      for (Map.Entry<?, ?> path : ((Map<?, ?>) root.get("paths")).entrySet()) {
        for (Map.Entry<?, ?> operation : ((Map<?, ?>) path.getValue()).entrySet()) {
          if (operation.getValue() instanceof Map<?, ?> map && map.containsKey("operationId")) {
            out.put(
                operation.getKey().toString().toUpperCase(java.util.Locale.ROOT)
                    + " "
                    + path.getKey(),
                map.get("operationId").toString());
          }
        }
      }
    }
    return out;
  }

  @Test
  @DisplayName(
      "SC-IMPORT-037 — 100 % des routes enregistrées sont au contrat et répondent 401 sans jeton")
  void everyRegisteredRouteRequiresAToken() throws IOException {
    Map<String, String> contract = contract();
    Set<String> routes = registered();
    assertThat(contract.keySet()).containsAll(routes);
    assertThat(routes)
        .containsAll(
            contract.entrySet().stream()
                .filter(e -> List.of("importTrello", "checkTrello").contains(e.getValue()))
                .map(Map.Entry::getKey)
                .toList());
    List<String> open = new ArrayList<>();
    for (String route : routes) {
      String[] parts = route.split(" ");
      HttpResponse<String> r =
          send(
              request(parts[1].replaceAll("\\{[^}]*}", "1"))
                  .method(parts[0], HttpRequest.BodyPublishers.noBody())
                  .build());
      if (r.statusCode() != 401) {
        open.add(route + " → " + r.statusCode());
      }
    }
    assertThat(open).isEmpty();
  }
}

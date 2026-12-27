package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.AbandonTestBase;
import com.taskora.imports.support.ImportDatabase;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-064 (critique) — ce qu'une autre passe fait entre la lecture d'une page et sa
 * suppression reste en place : ligne dans la file et prise intacte.
 */
@Import(TrelloAbandonRaceIT.BeforeClaim.class)
class TrelloAbandonRaceIT extends AbandonTestBase {
  private static final String OTHER = "autre-passe";

  /** Action exécutée une fois, avant la prochaine écriture de prises (la page est déjà lue). */
  private static final AtomicReference<@Nullable Runnable> ONCE = new AtomicReference<>();

  @TestConfiguration(proxyBeanMethods = false)
  static class BeforeClaim {
    @Bean
    static BeanPostProcessor beforeClaim() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (!(bean instanceof DataSource ds)) {
            return bean;
          }
          return Proxy.newProxyInstance(
              TrelloAbandonRaceIT.class.getClassLoader(),
              new Class<?>[] {DataSource.class, AutoCloseable.class},
              (proxy, method, args) -> {
                Object result = invoke(method, ds, args);
                return result instanceof Connection c ? watch(c) : result;
              });
        }
      };
    }

    private static Object watch(Connection target) {
      return Proxy.newProxyInstance(
          TrelloAbandonRaceIT.class.getClassLoader(),
          new Class<?>[] {Connection.class},
          (proxy, method, args) -> {
            if (args != null
                && args.length > 0
                && args[0] instanceof String sql
                && sql.startsWith("INSERT INTO `import`.file_claim")) {
              Runnable action = ONCE.getAndSet(null);
              if (action != null) {
                action.run();
              }
            }
            return invoke(method, target, args);
          });
    }

    private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
      try {
        return method.invoke(target, args);
      } catch (InvocationTargetException e) {
        throw e.getCause();
      }
    }
  }

  @AfterEach
  void disarm() {
    ONCE.set(null);
  }

  private static Map<String, Object> claimOf(long fileId) {
    return ImportDatabase.query(
            "SELECT owner, claimed_until FROM `import`.file_claim WHERE file_id = ?", fileId)
        .getFirst();
  }

  private static boolean queuedRow(long fileId) {
    return ImportDatabase.count(
            "SELECT COUNT(*) FROM taskora.trello_import_file WHERE id = ?", fileId)
        == 1;
  }

  @Test
  @DisplayName(
      "SC-IMPORT-064 prise reprise par une autre passe pendant l'appel à board : la ligne reste, sa"
          + " prise est intacte")
  void claimTakenOverByAnotherPass() {
    long taken = file(1);
    long mine = file(2);
    AtomicReference<@Nullable Map<String, Object>> claim = new AtomicReference<>();
    BOARD.onRequest(r -> {
      ImportDatabase.rootExecute(
          List.of(
              "UPDATE `import`.file_claim SET owner = '"
                  + OTHER
                  + "', claimed_until = UTC_TIMESTAMP(3) + INTERVAL 100 SECOND WHERE file_id = "
                  + taken));
      claim.set(claimOf(taken));
    });

    JsonNode response = abandonOk();

    assertThat(BOARD.requests()).hasSize(1);
    assertThat(items(BOARD.requests().getFirst())).hasSize(2);
    assertThat(queuedRow(taken)).as("ligne reprise gardée dans la file").isTrue();
    assertRow(taken, "pending", null);
    assertThat(claimOf(taken)).as("prise de l'autre passe").isEqualTo(claim.get());
    assertThat(queuedRow(mine)).isFalse();
    assertThat(claims()).isEqualTo(1);
    assertThat(response.get("pending").asInt()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-064 fichier pris par une autre passe après la lecture de la page : ni envoyé ni"
          + " retiré, sa prise est intacte")
  void fileHeldByAnotherPass() {
    long held = file(1);
    long mine = file(2);
    AtomicReference<@Nullable Map<String, Object>> claim = new AtomicReference<>();
    ONCE.set(() -> {
      claim(held, 120, OTHER);
      claim.set(claimOf(held));
    });

    JsonNode response = abandonOk();

    assertThat(claim.get()).as("la page a été lue").isNotNull();
    assertThat(BOARD.requests()).hasSize(1);
    assertThat(items(BOARD.requests().getFirst()))
        .as("le fichier tenu ailleurs n'est pas envoyé")
        .singleElement()
        .asString()
        .contains("f2.bin");
    assertThat(queuedRow(held)).isTrue();
    assertRow(held, "pending", null);
    assertThat(claimOf(held)).as("prise de l'autre passe").isEqualTo(claim.get());
    assertThat(queuedRow(mine)).isFalse();
    assertThat(claims()).isEqualTo(1);
    assertThat(response.get("pending").asInt()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-064 ligne passée à done pendant l'appel à board : elle reste dans la file")
  void rowDoneMeanwhile() {
    long done = file(1);
    long mine = file(2);
    BOARD.onRequest(r -> set(done, "status = 'done'"));

    JsonNode response = abandonOk();

    assertThat(BOARD.requests()).hasSize(1);
    assertThat(items(BOARD.requests().getFirst())).hasSize(2);
    assertThat(queuedRow(done)).as("ligne copiée gardée").isTrue();
    assertRow(done, "done", null);
    assertThat(queuedRow(mine)).isFalse();
    assertThat(claims()).isZero();
    assertThat(response.get("done").asInt()).isEqualTo(1);
    assertThat(response.get("total").asInt()).isEqualTo(1);
  }
}

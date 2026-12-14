package com.taskora.attachment.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.application.port.out.UserDirectoryPort.MatchedUser;
import com.taskora.attachment.domain.model.UserSummaryRow;
import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T1Data;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import net.ttddyy.dsproxy.ExecutionInfo;
import net.ttddyy.dsproxy.QueryInfo;
import net.ttddyy.dsproxy.listener.QueryExecutionListener;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * SC-ATTACH-039 (critique) — {@link JdbcUserDirectory} contre MariaDB, sous le compte {@code
 * attachment} (droits réels, par colonne) : lectures de {@code taskora.user} du chemin du jeton
 * d'identity-service ({@code uid}) et du jeton Symfony ({@code username}), comparaison d'e-mail
 * faite par la collation de la colonne.
 */
class JdbcUserDirectoryIT {
  private static final int ALICE = T1Data.ALICE;
  private static final int ACCENTED = 9811;
  private static final int BOB = T1Data.BOB;
  private static final String ACCENTED_EMAIL = "renée.u9811@attachment-it.exemple.test";

  /** Requête exécutée et ses paramètres, dans l'ordre des positions. */
  private record Statement(String sql, List<Object> params) {}

  private static final List<Statement> STATEMENTS = new ArrayList<>();
  private static JdbcClient jdbc;
  private static UserDirectoryPort directory;

  @BeforeAll
  static void world() {
    T1Data.reset();
    T1Data.user(ALICE, "Alice");
    T1Data.user(BOB, "Bob");
    AttachmentDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles,"
                + " created_at) VALUES ("
                + ACCENTED
                + ", '"
                + ACCENTED_EMAIL
                + "', 'Renée Accent', 'hash-factice', '#10b981', '[]', '2026-12-01 10:00:00')"));
    DataSource target =
        new DriverManagerDataSource(
            AttachmentDatabase.jdbcUrl("taskora"),
            AttachmentDatabase.ATTACHMENT_USER,
            AttachmentDatabase.ATTACHMENT_PASSWORD);
    DataSource counted =
        ProxyDataSourceBuilder.create(target)
            .listener(
                new QueryExecutionListener() {
                  @Override
                  public void beforeQuery(ExecutionInfo info, List<QueryInfo> queries) {
                    // Rien avant l'exécution.
                  }

                  @Override
                  public void afterQuery(ExecutionInfo info, List<QueryInfo> queries) {
                    for (QueryInfo q : queries) {
                      List<Object> params = new ArrayList<>();
                      q.getParametersList()
                          .forEach(list -> list.forEach(op -> params.add(op.getArgs()[1])));
                      STATEMENTS.add(new Statement(q.getQuery(), params));
                    }
                  }
                })
            .build();
    jdbc = JdbcClient.create(counted);
    directory = new JdbcUserDirectory(jdbc);
  }

  @AfterAll
  static void clean() {
    T1Data.reset();
  }

  @BeforeEach
  void resetStatements() {
    STATEMENTS.clear();
  }

  private static UserSummaryRow alice() {
    return new UserSummaryRow(ALICE, T1Data.email(ALICE), "Alice", "#6366f1");
  }

  @Test
  @DisplayName("SC-ATTACH-039 — findById : compte existant → id, email, name, avatar_color")
  void findByIdExisting() {
    assertThat(directory.findById(ALICE)).contains(alice());
    assertThat(directory.findById(ACCENTED))
        .contains(new UserSummaryRow(ACCENTED, ACCENTED_EMAIL, "Renée Accent", "#10b981"));
  }

  @Test
  @DisplayName("SC-ATTACH-039 — findById : identifiant absent → vide")
  void findByIdAbsent() {
    assertThat(directory.findById(999_999_999L)).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — findByEmail (jeton Symfony) : existant, casse différente → même compte ;"
          + " absent → vide")
  void findByEmail() {
    assertThat(directory.findByEmail(T1Data.email(ALICE))).contains(alice());
    assertThat(directory.findByEmail(T1Data.email(ALICE).toUpperCase(Locale.ROOT)))
        .contains(alice());
    assertThat(directory.findByEmail("personne@attachment-it.exemple.test")).isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-039 — findByIdMatching : même e-mail → compte, emailMatches vrai")
  void matchingSameEmail() {
    assertThat(directory.findByIdMatching(ALICE, T1Data.email(ALICE)))
        .contains(new MatchedUser(alice(), true));
  }

  @Test
  @DisplayName("SC-ATTACH-039 — findByIdMatching : casse différente → emailMatches vrai")
  void matchingDifferentCase() {
    assertThat(directory.findByIdMatching(ALICE, T1Data.email(ALICE).toUpperCase(Locale.ROOT)))
        .contains(new MatchedUser(alice(), true));
  }

  /**
   * {@code taskora.user.email} est en {@code utf8mb4_unicode_ci} (taskora-schema.sql, table {@code
   * user} : collation de la table, aucune surcharge de colonne). Cette collation (UCA, niveau
   * primaire) ignore la casse <b>et les accents</b> : « é » y est égal à « e ». Le service doit
   * laisser la base comparer, comme Symfony charge le compte par une égalité SQL sur la même
   * colonne ; une comparaison en Java refuserait ici un jeton que Symfony accepte.
   */
  @Test
  @DisplayName(
      "SC-ATTACH-039 — findByIdMatching et findByEmail : « e » et « é » égaux selon la collation"
          + " utf8mb4_unicode_ci de la colonne email")
  void matchingAccentFollowsCollation() {
    assertThat(
            AttachmentDatabase.query(
                    "SELECT COLLATION_NAME AS c FROM information_schema.COLUMNS WHERE TABLE_SCHEMA"
                        + " = 'taskora' AND TABLE_NAME = 'user' AND COLUMN_NAME = 'email'")
                .getFirst()
                .get("c"))
        .isEqualTo("utf8mb4_unicode_ci");
    String unaccented = ACCENTED_EMAIL.replace('é', 'e');
    assertThat(directory.findByIdMatching(ACCENTED, unaccented))
        .hasValueSatisfying(m -> assertThat(m.emailMatches()).isTrue());
    assertThat(directory.findByEmail(unaccented))
        .hasValueSatisfying(u -> assertThat(u.id()).isEqualTo(ACCENTED));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — findByIdMatching : e-mail d'un autre compte ou inconnu → compte de l'id,"
          + " emailMatches faux")
  void matchingOtherEmail() {
    assertThat(directory.findByIdMatching(ALICE, T1Data.email(BOB)))
        .contains(new MatchedUser(alice(), false));
    assertThat(directory.findByIdMatching(ALICE, "autre@attachment-it.exemple.test"))
        .contains(new MatchedUser(alice(), false));
    assertThat(directory.findByIdMatching(ALICE, "")).contains(new MatchedUser(alice(), false));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — findByIdMatching : identifiant absent → vide, même avec l'e-mail d'un compte"
          + " existant")
  void matchingAbsentId() {
    assertThat(directory.findByIdMatching(999_999_999L, T1Data.email(ALICE))).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — findByIdMatching : une seule requête, paramétrée (ni l'e-mail ni l'id dans le"
          + " SQL)")
  void matchingOneParameterizedQuery() {
    String username = "x' OR '1'='1";
    assertThat(directory.findByIdMatching(ALICE, username))
        .contains(new MatchedUser(alice(), false));
    assertThat(STATEMENTS).hasSize(1);
    Statement only = STATEMENTS.getFirst();
    assertThat(only.sql()).doesNotContain(username, String.valueOf(ALICE));
    assertThat(only.params()).containsExactly(username, (long) ALICE);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — password jamais lu : aucune des trois lectures ne le nomme ni ne lit « * », et"
          + " le compte attachment n'a pas le droit de le lire")
  void passwordNeverRead() {
    directory.findById(ALICE);
    directory.findByEmail(T1Data.email(ALICE));
    directory.findByIdMatching(ALICE, T1Data.email(ALICE));
    assertThat(STATEMENTS)
        .hasSize(3)
        .allSatisfy(
            s -> assertThat(s.sql().toLowerCase(Locale.ROOT)).doesNotContain("password", "*"));
    assertThatThrownBy(() ->
            jdbc.sql("SELECT password FROM `user` WHERE id = ?")
                .param(ALICE)
                .query(String.class)
                .single())
        .isInstanceOf(DataAccessException.class);
  }
}

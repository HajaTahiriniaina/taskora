package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-017 (critique), 038 — contrôle d'accès de {@code /content} (A-ATT-6, une requête) :
 * non-membre = inexistant (statut, corps, en-têtes et nombre de requêtes SQL identiques, aucun
 * indice d'existence), IDOR entre tableaux dans les deux sens, corbeille de la carte, de la liste
 * ou du tableau → 404 « Cet élément est dans la corbeille. » pour un membre (jamais pour un
 * non-membre), carte archivée → 200, aucune lecture du stockage sur refus.
 */
class T1AccessMatrixIT extends T1WebTestBase {
  private static final byte[] BYTES = "octets".getBytes(StandardCharsets.US_ASCII);
  private static final String NOT_FOUND = "{\"error\":\"Ressource introuvable.\"}";
  // JsonResponse de Symfony (flags par défaut) : é échappé en \u00e9, 56 octets (contrat).
  private static final String TRASH =
      "{\"error\":\"Cet \\u00e9l\\u00e9ment est dans la corbeille.\"}";

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    // Tableau d'Eve, étranger à celui d'Alice.
    T1Data.board(9510, T1Data.EVE, false);
    T1Data.member(9510, T1Data.EVE, "owner");
    T1Data.list(9510, 9510, false);
    T1Data.card(9510, 9510, 9510, false, false);
    T1Data.Store store = T1Data.local();
    // 9701 normale, 9702 archivée, 9703 carte corbeille, 9704 liste corbeille, 9705 tableau
    // corbeille,
    // 9710 tableau d'Eve.
    int[][] map = {
      {9701, 9501}, {9702, 9502}, {9703, 9503}, {9704, 9504}, {9705, 9505}, {9710, 9510}
    };
    for (int[] m : map) {
      String key = T1Data.key("f" + m[0] + ".pdf");
      T1Data.attachment(m[0], m[1], "f" + m[0] + ".pdf", key, BYTES.length);
      store.put(key, BYTES);
    }
  }

  private void assertAccepted(int user, int id) {
    Response r = getAs(user, content(id));
    assertThat(r.status()).as("user %d attachment %d", user, id).isEqualTo(200);
    assertThat(r.body()).isEqualTo(BYTES);
  }

  private void assertNotFound(Response r) {
    assertThat(r.status()).isEqualTo(404);
    assertThat(r.text()).isEqualTo(NOT_FOUND);
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
  }

  @Test
  @DisplayName("SC-ATTACH-017 — propriétaire et membre : 200 sur une carte normale")
  void membersAccepted() {
    assertAccepted(T1Data.ALICE, 9701);
    assertAccepted(T1Data.BOB, 9701);
  }

  @Test
  @DisplayName("SC-ATTACH-017 — carte archivée : accès normal (200)")
  void archivedCardAccepted() {
    assertAccepted(T1Data.ALICE, 9702);
    assertAccepted(T1Data.BOB, 9702);
  }

  @ParameterizedTest(name = "pièce {0}")
  @ValueSource(ints = {9703, 9704, 9705})
  @DisplayName(
      "SC-ATTACH-039 — corbeille de la carte, de la liste ou du tableau : 404 « Cet élément est dans"
          + " la corbeille. » pour un membre, aucune lecture du stockage")
  void trashForMember(int id) {
    T1Instrumentation.reset();
    Response r = getAs(T1Data.ALICE, content(id));
    assertThat(r.status()).isEqualTo(404);
    assertThat(r.text()).isEqualTo(TRASH);
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(getAs(T1Data.BOB, content(id)).text()).isEqualTo(id == 9705 ? NOT_FOUND : TRASH);
  }

  @ParameterizedTest(name = "pièce {0}")
  @ValueSource(ints = {9701, 9702, 9703, 9704, 9705})
  @DisplayName(
      "SC-ATTACH-039 (SC-ATTACH-017) — non-membre (Eve) : toujours « Ressource introuvable. », y compris sur la"
          + " corbeille (la corbeille ne révèle pas l'existence), aucune lecture du stockage")
  void nonMemberSeesNothing(int id) {
    T1Instrumentation.reset();
    assertNotFound(getAs(T1Data.EVE, content(id)));
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-017 — non-membre et pièce inexistante : réponses identiques (statut, corps,"
          + " en-têtes hors date) et même nombre de requêtes SQL")
  void nonMemberEqualsNonexistent() {
    T1Instrumentation.reset();
    Response foreign = getAs(T1Data.EVE, content(9701));
    int foreignSql = T1Instrumentation.sqlCount();
    T1Instrumentation.reset();
    Response missing = getAs(T1Data.EVE, content(9799));
    int missingSql = T1Instrumentation.sqlCount();
    assertThat(foreign.status()).isEqualTo(missing.status());
    assertThat(foreign.body()).isEqualTo(missing.body());
    assertThat(foreign.names()).isEqualTo(missing.names());
    assertThat(foreign.header("Content-Type")).isEqualTo(missing.header("Content-Type"));
    assertThat(foreign.header("Cache-Control")).isEqualTo(missing.header("Cache-Control"));
    assertThat(foreignSql).isEqualTo(missingSql);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — IDOR entre tableaux dans les deux sens : Alice n'atteint pas la pièce du"
          + " tableau d'Eve, Eve n'atteint pas celle d'Alice")
  void idorBetweenBoards() {
    assertNotFound(getAs(T1Data.ALICE, content(9710)));
    assertNotFound(getAs(T1Data.EVE, content(9701)));
    assertAccepted(T1Data.EVE, 9710);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — l'accès se fait en une requête sur les tables de la tranche (A-ATT-6)")
  void oneAccessQuery() {
    T1Instrumentation.reset();
    assertThat(getAs(T1Data.ALICE, content(9701)).status()).isEqualTo(200);
    assertThat(T1Instrumentation.attachmentStatements()).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-017 — la clé de stockage et le nom ne sortent jamais dans un refus (corps JSON"
          + " fixe)")
  void refusalLeaksNothing() {
    Response r = getAs(T1Data.EVE, content(9701));
    assertNotFound(r);
    assertThat(r.text()).doesNotContain("f9701").doesNotContain("2026/12");
  }
}

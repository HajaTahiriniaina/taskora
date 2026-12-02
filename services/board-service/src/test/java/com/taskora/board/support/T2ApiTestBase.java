package com.taskora.board.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.application.port.in.InvariantReport;
import com.taskora.board.application.port.in.VerifyBoardInvariantsUseCase;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

/**
 * Base des tests de la tranche T2 : {@link ApiTestBase} (base MariaDB, jeu de référence, horloge
 * {@link Fixture#NOW}, Symfony simulé) puis, par-dessus, le jeu {@code fixtures/board-t2.sql}
 * (voir {@link T2Fixture}). Le {@code @BeforeEach} de la classe parente (rechargement du jeu de
 * référence) s'exécute avant celui-ci.
 *
 * <p>Fournit les jetons des rôles, {@link #t2} (appels REST validés par le contrat), des
 * assertions « zéro écriture » et d'invariants, et la lecture des notifications reçues par le
 * Symfony simulé.
 */
public abstract class T2ApiTestBase extends ApiTestBase {
  /** Appels REST des routes de T2 (réponses validées contre board-service.yaml). */
  protected final T2Requests t2 = new T2Requests(this);

  @BeforeEach
  void loadT2Data() {
    BoardDatabase.loadT2();
  }

  // ------------------------------------------------------------------ jetons

  /** Jeton du rôle (null pour l'anonyme : requête sans en-tête {@code Authorization}). */
  protected static String token(T2Actor actor) {
    return switch (actor) {
      case OWNER -> alice();
      case ADMIN -> bruno();
      case MEMBER -> carla();
      case MEMBER_2 -> marc();
      case NON_MEMBER -> nadia();
      case ANONYMOUS -> null;
    };
  }

  protected static String owner() {
    return alice();
  }

  protected static String admin() {
    return bruno();
  }

  protected static String member() {
    return carla();
  }

  protected static String member2() {
    return marc();
  }

  /** Non-membre connu (Nadia) : 404 partout sur le tableau d'Alice. */
  protected static String nonMember() {
    return nadia();
  }

  /** Autre non-membre connu (Dora, membre du tableau B seulement). */
  protected static String dora() {
    return TOKENS.identity(Fixture.DORA_EMAIL, Fixture.DORA);
  }

  // ------------------------------------------------------------------ « zéro écriture »

  /**
   * Exécute {@code action} et vérifie qu'aucune table de taskora ni l'outbox n'a changé (CHECKSUM
   * TABLE : preuve « aucune écriture » des refus, SC-BOARD-021 / SC-CARD-043).
   */
  protected static void assertNoWrites(Runnable action) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    action.run();
    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(before);
  }

  // ------------------------------------------------------------------ invariants

  /** Compteurs V1 à V8 de {@code verify} (cas d'utilisation réel). */
  protected InvariantReport verifyReport() {
    return bean(VerifyBoardInvariantsUseCase.class).measure();
  }

  /**
   * Invariants après une opération : V2 à V8 à 0 ; V1 à 0 SAUF pour la grande liste {@link
   * T2Fixture#LIST_BIG}, écart hérité voulu (10 positions en doublon). Si le test a modifié la
   * grande liste lui-même, il contrôle ses positions à la main ({@link T2Sql#openPositions}).
   */
  protected void assertInvariantsExceptBigList() {
    Map<String, Long> counters = verifyReport().counters();
    counters.forEach(
        (name, value) -> {
          if (name.startsWith("V1")) {
            return;
          }
          assertThat(value).as("compteur %s", name).isZero();
        });
    assertThat(T2Sql.v1ViolatingLists())
        .as("V1 : seule la grande liste (doublons hérités) peut violer")
        .isSubsetOf(T2Fixture.LIST_BIG);
  }

  // ------------------------------------------------------------------ notifications reçues par Symfony

  /** Corps JSON des appels {@code POST /internal/notifications} reçus par le Symfony simulé. */
  protected static List<JsonNode> notificationBodies() {
    List<JsonNode> out = new ArrayList<>();
    for (LoggedRequest r : SymfonyStub.notifications()) {
      out.add(JSON.readTree(r.getBodyAsString()));
    }
    return out;
  }

  /** Notifications reçues d'un type ({@code card_assigned}, {@code card_moved}, {@code card_due}). */
  protected static List<JsonNode> notificationsOfType(String type) {
    return notificationBodies().stream()
        .filter(n -> type.equals(n.path("type").asString()))
        .toList();
  }

  /** Identifiants des destinataires d'une notification (champ {@code recipientIds}). */
  protected static List<Integer> recipientsOf(JsonNode notification) {
    List<Integer> out = new ArrayList<>();
    notification.get("recipientIds").forEach(r -> out.add(r.asInt()));
    return out;
  }
}

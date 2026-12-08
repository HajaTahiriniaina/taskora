package com.taskora.board.support;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Matrice d'accès de la tranche T3 : les 10 opérations sont lues dans le contrat ({@code
 * board-service.yaml}, {@link LotDMatrix#contractOperations()}) ; ce fichier ne porte que ce que le
 * contrat ne dit pas (ressource d'Alice visée dans {@code fixtures/board-t3.sql}, corps valide et
 * invalide, statut nominal). Une opération T3 du contrat absente de {@link #SPECS} fait échouer la
 * matrice (pas de trou silencieux).
 */
public final class T3Matrix {
  private T3Matrix() {}

  /** Les 10 opérations T3 attendues du contrat (board-migration.md §5.1, ligne T3). */
  public static final Set<String> T3_OPERATION_IDS =
      Set.of(
          "createLabel",
          "updateLabel",
          "deleteLabel",
          "createCustomField",
          "updateCustomField",
          "deleteCustomField",
          "setCustomValue",
          "addChecklistItem",
          "updateChecklistItem",
          "deleteChecklistItem");

  /** Famille de ressource visée par le {@code {id}} du chemin. */
  public enum Kind {
    BOARD,
    LABEL,
    FIELD,
    CARD,
    ITEM
  }

  /**
   * Ce que le contrat ne dit pas, par opération.
   *
   * @param kind famille du {@code {id}}
   * @param aliceId ressource du tableau d'Alice ({@link T3Fixture#BOARD})
   * @param otherBoardId ressource du tableau B (Alice n'y est pas membre ; Dora l'est)
   * @param fieldId {@code {fieldId}} joint à {@code aliceId} ({@code setCustomValue}, sinon 0)
   * @param otherFieldId {@code {fieldId}} joint à {@code otherBoardId}
   * @param nominalStatus statut d'un membre avec le corps valide
   * @param valid corps valide ({@code null} : aucun corps)
   * @param invalid corps de type invalide ({@code null} : aucun corps)
   */
  public record Spec(
      Kind kind,
      int aliceId,
      int otherBoardId,
      int fieldId,
      int otherFieldId,
      int nominalStatus,
      String valid,
      String invalid) {}

  private static Spec spec(Kind k, int alice, int other, int status, String valid, String invalid) {
    return new Spec(k, alice, other, 0, 0, status, valid, invalid);
  }

  /** Spécifications par {@code operationId} T3. */
  public static final Map<String, Spec> SPECS =
      Map.ofEntries(
          Map.entry(
              "createLabel",
              spec(
                  Kind.BOARD,
                  T3Fixture.BOARD,
                  T3Fixture.BOARD_B,
                  201,
                  "{\"name\":\"Matrice\"}",
                  "{\"name\":42}")),
          Map.entry(
              "updateLabel",
              spec(
                  Kind.LABEL,
                  T3Fixture.LABEL_URGENT,
                  T3Fixture.LABEL_B,
                  200,
                  "{\"name\":\"Renommée\"}",
                  "{\"name\":42}")),
          Map.entry(
              "deleteLabel",
              spec(Kind.LABEL, T3Fixture.LABEL_URGENT, T3Fixture.LABEL_B, 204, null, null)),
          Map.entry(
              "createCustomField",
              spec(
                  Kind.BOARD,
                  T3Fixture.BOARD,
                  T3Fixture.BOARD_B,
                  201,
                  "{\"name\":\"Matrice\"}",
                  "{\"name\":42}")),
          Map.entry(
              "updateCustomField",
              spec(
                  Kind.FIELD,
                  T3Fixture.FIELD_TEXT,
                  T3Fixture.FIELD_B,
                  200,
                  "{\"name\":\"Renommé\"}",
                  "{\"showOnCard\":\"x\"}")),
          Map.entry(
              "deleteCustomField",
              spec(Kind.FIELD, T3Fixture.FIELD_TEXT, T3Fixture.FIELD_B, 204, null, null)),
          Map.entry(
              "setCustomValue",
              new Spec(
                  Kind.CARD,
                  T3Fixture.CARD_BLANK,
                  T3Fixture.CARD_B,
                  T3Fixture.FIELD_TEXT,
                  T3Fixture.FIELD_B,
                  200,
                  "{\"value\":\"matrice\"}",
                  "{\"value\":42}")),
          Map.entry(
              "addChecklistItem",
              spec(
                  Kind.CARD,
                  T3Fixture.CARD_BLANK,
                  T3Fixture.CARD_B,
                  201,
                  "{\"content\":\"Matrice\"}",
                  "{\"content\":42}")),
          Map.entry(
              "updateChecklistItem",
              spec(
                  Kind.ITEM,
                  T3Fixture.ITEM_ONE,
                  T3Fixture.ITEM_OF_BOARD_B,
                  200,
                  "{\"done\":true}",
                  "{\"done\":\"x\"}")),
          Map.entry(
              "deleteChecklistItem",
              spec(Kind.ITEM, T3Fixture.ITEM_ONE, T3Fixture.ITEM_OF_BOARD_B, 204, null, null)));

  /**
   * Opération T3 du contrat.
   *
   * @param method méthode HTTP
   * @param template chemin du contrat (sans {@code /api})
   * @param operationId identifiant d'opération
   * @param notFound message du 404 déduit de la réponse {@code 404} du contrat
   */
  public record Op(
      String method, String template, String operationId, LotDMatrix.NotFound notFound) {
    public Spec spec() {
      Spec s = SPECS.get(operationId);
      if (s == null) {
        throw new AssertionError("opération T3 sans spécification de matrice : " + operationId);
      }
      return s;
    }

    /** Vrai pour {@code setCustomValue} (chemin à deux identifiants). */
    public boolean hasFieldId() {
      return template.contains("{fieldId}");
    }

    /** Chemin concret avec {@code /api} ; {@code fieldId} ignoré si la route n'en a pas. */
    public String path(Object id, Object fieldId) {
      return "/api"
          + template
              .replace("{id}", String.valueOf(id))
              .replace("{fieldId}", String.valueOf(fieldId));
    }

    /** Ressource d'Alice (nominale). */
    public String alicePath() {
      return path(spec().aliceId(), spec().fieldId());
    }

    /** Identifiant inexistant de la même famille (champ d'Alice joint pour une valeur). */
    public String missingPath() {
      return path(
          spec().kind() == Kind.BOARD ? Fixture.MISSING_BOARD : T3Fixture.MISSING,
          spec().fieldId());
    }

    /** Ressource du tableau B. */
    public String otherBoardPath() {
      return path(spec().otherBoardId(), spec().otherFieldId());
    }

    /** Vrai si l'opération porte un corps (POST, PATCH, PUT) : trois variantes de corps jouées. */
    public boolean hasBody() {
      return "POST".equals(method) || "PATCH".equals(method) || "PUT".equals(method);
    }

    /**
     * Corps selon la variante : {@code valide}, {@code invalide}, {@code non JSON}, {@code non
     * objet}.
     */
    public String body(String variant) {
      if (!hasBody()) {
        return null;
      }
      return switch (variant) {
        case "valide" -> spec().valid();
        case "invalide" -> spec().invalid();
        case "non objet" -> "[]";
        default -> "{";
      };
    }

    @Override
    public String toString() {
      return operationId;
    }
  }

  /** Les seules opérations T3 du contrat. */
  public static List<Op> operations() {
    return LotDMatrix.contractOperations().stream()
        .filter(o -> T3_OPERATION_IDS.contains(o.operationId()))
        .map(o -> new Op(o.method(), o.template(), o.operationId(), o.notFound()))
        .toList();
  }
}

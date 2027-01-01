package com.taskora.board.support;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Matrice d'accès de la tranche T2 (lot D) : les opérations T2 sont lues dans le contrat ({@code
 * board-service.yaml}) ; ce fichier ne porte que ce que le contrat ne dit pas (quelle ressource
 * d'Alice viser, quels corps envoyer, quel statut nominal). Une opération T2 du contrat absente de
 * {@link #SPECS} fait échouer la matrice (pas de trou silencieux).
 *
 * <p>Le message du 404 d'un non-membre vient de la réponse {@code 404} du contrat : {@code
 * BoardNotFound} (routes {@code /boards/{id}/…}), {@code ChildNotFound} ({@code /lists/{id}…},
 * {@code /cards/{id}…}), {@code NotInTrash} ({@code /trash/(cards|lists)/{id}/restore}).
 */
public final class LotDMatrix {
  /** Identifiants des 12 opérations de T1 (leurs cas restent ceux de AccessMatrixIT, inchangés). */
  public static final Set<String> T1_OPERATION_IDS =
      Set.of(
          "listMyBoards",
          "createBoard",
          "getBoard",
          "updateBoard",
          "trashBoard",
          "toggleFavorite",
          "addMember",
          "changeMemberRole",
          "removeMember",
          "cancelInvitation",
          "listTrashedBoards",
          "restoreBoard");

  /**
   * Les 22 opérations T2 attendues du contrat, et la copie d'un tableau (SC-MOB-031), même tranche.
   */
  public static final Set<String> T2_OPERATION_IDS =
      Set.of(
          "createList",
          "reorderLists",
          "updateList",
          "trashList",
          "archiveList",
          "restoreArchivedList",
          "listCards",
          "createCard",
          "listBoardCards",
          "getCard",
          "updateCard",
          "trashCard",
          "moveCard",
          "archiveCard",
          "restoreArchivedCard",
          "toggleAssignee",
          "getCardActivity",
          "listArchivedCards",
          "listArchivedLists",
          "getBoardTrash",
          "getBoardSnapshot",
          "restoreTrashedCard",
          "restoreTrashedList");

  /** Identifiant inexistant de liste ou de carte (entier valide, absent de toutes les fixtures). */
  public static final int MISSING_CHILD = 8_888_888;

  /** Famille de ressource visée par le {@code {id}} du chemin. */
  public enum Kind {
    BOARD,
    LIST,
    CARD
  }

  /** Message du 404 selon la réponse du contrat. */
  public enum NotFound {
    BOARD("Tableau introuvable."),
    CHILD("Ressource introuvable."),
    NOT_IN_TRASH("Cet élément n’est pas dans la corbeille.");

    private final String message;

    NotFound(String message) {
      this.message = message;
    }

    public String message() {
      return message;
    }
  }

  /**
   * Ce que le contrat ne dit pas, par opération.
   *
   * @param kind famille du {@code {id}}
   * @param aliceId ressource d'Alice dans l'état nominal de l'opération
   * @param otherBoardId ressource du tableau B (Alice n'y est pas membre)
   * @param nominalStatus statut d'un membre avec le corps valide
   * @param valid corps valide ({@code null} : aucun corps)
   * @param invalid corps de type invalide ({@code null} : aucun corps)
   * @param query chaîne de requête ajoutée (vide si aucune)
   */
  public record Spec(
      Kind kind,
      int aliceId,
      int otherBoardId,
      int nominalStatus,
      String valid,
      String invalid,
      String query) {}

  private static Spec spec(Kind k, int alice, int other, int status, String valid, String invalid) {
    return new Spec(k, alice, other, status, valid, invalid, "");
  }

  private static final int B = T2Fixture.BOARD;
  private static final int BB = T2Fixture.BOARD_B;
  private static final int L_OPEN = T2Fixture.LIST_EMPTY;
  private static final int L_B = T2Fixture.LIST_B_OPEN;
  private static final int C = T2Fixture.CARD_C;
  private static final int C_B = T2Fixture.CARD_B_1;

  /** Spécifications par {@code operationId} T2. */
  public static final Map<String, Spec> SPECS =
      Map.ofEntries(
          Map.entry(
              "createList",
              spec(Kind.BOARD, B, BB, 201, "{\"title\":\"Matrice\"}", "{\"title\":42}")),
          Map.entry(
              "reorderLists",
              spec(
                  Kind.BOARD,
                  B,
                  BB,
                  200,
                  "{\"ids\":[" + T2Fixture.LIST_EMPTY + "," + T2Fixture.LIST_TODO + "]}",
                  "{\"ids\":\"x\"}")),
          Map.entry(
              "updateList",
              spec(Kind.LIST, L_OPEN, L_B, 200, "{\"title\":\"Renommée\"}", "{\"title\":42}")),
          Map.entry("trashList", spec(Kind.LIST, L_OPEN, L_B, 204, null, null)),
          Map.entry("archiveList", spec(Kind.LIST, L_OPEN, L_B, 200, "{}", "[]")),
          Map.entry(
              "restoreArchivedList",
              spec(Kind.LIST, T2Fixture.LIST_ARCHIVED, T2Fixture.LIST_B_ARCHIVED, 200, "{}", "[]")),
          Map.entry("listCards", spec(Kind.LIST, T2Fixture.LIST_TODO, L_B, 200, null, null)),
          Map.entry(
              "createCard",
              spec(
                  Kind.LIST,
                  T2Fixture.LIST_TODO,
                  L_B,
                  201,
                  "{\"title\":\"Carte matrice\"}",
                  "{\"title\":42}")),
          Map.entry(
              "listBoardCards",
              new Spec(Kind.BOARD, B, BB, 200, null, null, "?lists=" + T2Fixture.LIST_TODO)),
          Map.entry("getCard", spec(Kind.CARD, C, C_B, 200, null, null)),
          Map.entry(
              "updateCard",
              spec(Kind.CARD, C, C_B, 200, "{\"title\":\"Renommée\"}", "{\"title\":42}")),
          Map.entry("trashCard", spec(Kind.CARD, C, C_B, 204, null, null)),
          Map.entry(
              "moveCard",
              spec(
                  Kind.CARD,
                  C,
                  C_B,
                  200,
                  "{\"listId\":" + T2Fixture.LIST_EMPTY + ",\"position\":0}",
                  "{\"listId\":[1],\"position\":\"x\"}")),
          Map.entry("archiveCard", spec(Kind.CARD, C, C_B, 200, "{}", "[]")),
          Map.entry(
              "restoreArchivedCard",
              spec(Kind.CARD, T2Fixture.CARD_ARCHIVED_1, C_B, 200, "{}", "[]")),
          Map.entry(
              "toggleAssignee",
              spec(
                  Kind.CARD, C, C_B, 200, "{\"userId\":" + Fixture.MARC + "}", "{\"userId\":[1]}")),
          Map.entry("getCardActivity", spec(Kind.CARD, C, C_B, 200, null, null)),
          Map.entry("listArchivedCards", spec(Kind.BOARD, B, BB, 200, null, null)),
          Map.entry("listArchivedLists", spec(Kind.BOARD, B, BB, 200, null, null)),
          Map.entry("getBoardTrash", spec(Kind.BOARD, B, BB, 200, null, null)),
          Map.entry("getBoardSnapshot", spec(Kind.BOARD, B, BB, 200, null, null)),
          Map.entry(
              "restoreTrashedCard", spec(Kind.CARD, T2Fixture.CARD_TRASHED, C_B, 200, "{}", "[]")),
          Map.entry(
              "restoreTrashedList", spec(Kind.LIST, T2Fixture.LIST_TRASHED, L_B, 200, "{}", "[]")));

  /** Opération du contrat. */
  public record Op(String method, String template, String operationId, NotFound notFound) {
    public boolean isT2() {
      return T2_OPERATION_IDS.contains(operationId);
    }

    public Spec spec() {
      Spec s = SPECS.get(operationId);
      if (s == null) {
        throw new AssertionError("opération T2 sans spécification de matrice : " + operationId);
      }
      return s;
    }

    /** Chemin concret avec {@code /api}, sans requête. */
    public String path(int id) {
      return "/api" + template.replace("{id}", String.valueOf(id));
    }

    /** Chemin concret avec la requête propre à l'opération (par exemple {@code ?lists=…}). */
    public String pathWithQuery(int id) {
      return path(id) + spec().query();
    }

    /**
     * Vrai si l'opération porte un corps (POST, PATCH) : les trois variantes de corps sont jouées.
     */
    public boolean hasBody() {
      return "POST".equals(method) || "PATCH".equals(method);
    }

    /** Corps selon la variante : {@code valide}, {@code invalide}, {@code non JSON}. */
    public String body(String variant) {
      if (!hasBody()) {
        return null;
      }
      return switch (variant) {
        case "valide" -> spec().valid();
        case "invalide" -> spec().invalid() == null ? "[]" : spec().invalid();
        default -> "{";
      };
    }

    /** Ressource d'Alice (nominale). */
    public int aliceId() {
      return spec().aliceId();
    }

    /** Identifiant inexistant de la même famille. */
    public int missingId() {
      return spec().kind() == Kind.BOARD ? Fixture.MISSING_BOARD : MISSING_CHILD;
    }

    public int otherBoardId() {
      return spec().otherBoardId();
    }
  }

  private LotDMatrix() {}

  /** Toutes les opérations du contrat public, avec le 404 déduit de sa réponse {@code 404}. */
  public static List<Op> contractOperations() {
    OpenAPI api = new OpenAPIV3Parser().read(OpenApiContracts.PUBLIC.toUri().toString());
    List<Op> ops = new ArrayList<>();
    for (Map.Entry<String, PathItem> e : api.getPaths().entrySet()) {
      e.getValue()
          .readOperationsMap()
          .forEach(
              (m, o) -> ops.add(new Op(m.name(), e.getKey(), o.getOperationId(), notFound(o))));
    }
    return ops;
  }

  /** Les seules opérations T2 (celles de {@link #T2_OPERATION_IDS}). */
  public static List<Op> t2Operations() {
    return contractOperations().stream().filter(Op::isT2).toList();
  }

  private static NotFound notFound(Operation o) {
    ApiResponse r = o.getResponses() == null ? null : o.getResponses().get("404");
    if (r == null) {
      return null;
    }
    String ref = r.get$ref();
    String text = ref != null ? ref : String.valueOf(r.getDescription());
    if (text.contains("BoardNotFound") || text.contains("Tableau inexistant")) {
      return NotFound.BOARD;
    }
    if (text.contains("NotInTrash") || text.contains("pas lui-même dans la corbeille")) {
      return NotFound.NOT_IN_TRASH;
    }
    if (text.contains("ChildNotFound") || text.contains("Ressource enfant")) {
      return NotFound.CHILD;
    }
    return null;
  }
}

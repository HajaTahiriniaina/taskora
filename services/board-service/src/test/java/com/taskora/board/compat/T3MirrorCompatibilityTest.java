package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-011, 012, 019, 020, 022, SC-ACTIVITY-008 (T3) — miroir des 10 opérations T3 : mêmes
 * requêtes contre Symfony et board-service sur la MÊME base, statut et JSON sémantique identiques
 * (ids et horodatages des jumeaux normalisés ; dans {@code customValues}, nombres comparés par
 * valeur, B-ADR-15 point 13). E1 (U8-a) est comparé.
 *
 * <p>Divergences voulues EXCLUES ({@link #T3_INTENTIONAL_DIVERGENCES}, ordre de travail T3 §1.6) ;
 * aucune n'est jouée ici ({@code MirrorScopeTest#t3MirrorBodiesAvoidDivergences} vérifie les corps
 * de {@link #T3_MIRROR_BODIES}) : pas de suppression suivie d'un ajout (E25), pas de valeur
 * identique renvoyée ni d'effacement d'une valeur absente (E26), aucune valeur hors des types et
 * formats décidés (H1, H2, 500 de Symfony). Les valeurs successives d'un même champ doivent donc
 * différer APRÈS normalisation (E26) : {@code 2026-12-01T23:30:00-05:00} se normalise en {@code
 * 2026-12-01}, d'où une date précédente {@code 2026-11-30}.
 *
 * <p>Joué avec {@code -Dcompat.t3.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t3.enabled", matches = "true")
public class T3MirrorCompatibilityTest {

  /** Opérations T3 couvertes par le miroir (vérifié par MirrorScopeTest contre le contrat). */
  public static final Set<String> T3_MIRRORED_OPERATIONS =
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

  /**
   * Divergences voulues de T3 (ordre de travail T3 §1.6, clés fixées par BackAli, B-ADR-15), sur
   * les routes T3 seulement : clé → référence. Celles de T1 et T2 restent dans {@link
   * BoardMirrorCompatibilityTest#INTENTIONAL_DIVERGENCES}, inchangées. Aucune clé {@code
   * H4-T3-url-<id>} : aucune URL acceptée par PHP n'est refusée par board-service sur le corpus.
   */
  public static final Map<String, String> T3_INTENTIONAL_DIVERGENCES =
      Map.ofEntries(
          // U13 : corps JSON valide qui n'est pas un objet → 400 JSON invalide.
          Map.entry("U13-T3-corps-non-objet", "U13"),
          // E12 : identifiant de chemin non numérique (fieldId compris) → 404 Ressource
          // introuvable.
          Map.entry("E12-T3-id-non-numerique", "E12"),
          // E22 : name (étiquette, champ) non chaîne
          Map.entry("E22-T3-name", "E22"),
          // E22 : content (checklist) non chaîne
          Map.entry("E22-T3-content", "E22"),
          // E22 : color d'étiquette non chaîne ou de plus de 20 points de code (Symfony : 500)
          Map.entry("E22-T3-label-color", "E22"),
          // E22 / H3 : options non tableau, élément non objet, id/label/color non chaîne
          Map.entry("E22-T3-options", "E22"),
          // E23 : showOnCard non booléen (null compris)
          Map.entry("E23-T3-showOnCard", "E23"),
          // E23 : done non booléen (Symfony décoche sur null)
          Map.entry("E23-T3-done", "E23"),
          // E25 : position max + 1 après une suppression (Symfony : nombre d'éléments)
          Map.entry("E25-T3-position-apres-suppression", "E25"),
          // E26 : valeur normalisée identique → ni écriture ni historique
          Map.entry("E26-T3-valeur-identique", "E26"),
          // E26 : effacement d'une valeur absente → aucune entrée
          Map.entry("E26-T3-effacement-sans-valeur", "E26"),
          // §1.4 point 7 : « 1e400 » → 400 Valeur numérique attendue. (Symfony : 500)
          Map.entry("PHP500-T3-nombre-infini", "SYMFONY-500-EN-400"),
          // §1.4 point 7 : date illisible → 400 Date invalide. (Symfony : 500)
          Map.entry("PHP500-T3-date-illisible", "SYMFONY-500-EN-400"),
          // H1 : types JSON de value (text, url : chaîne ; checkbox : booléen ; date : chaîne)
          Map.entry("H1-T3-value-types", "H1"),
          // H2 : dates hors AAAA-MM-JJ et RFC 3339 → 400 Date invalide.
          Map.entry("H2-T3-dates-hors-iso", "H2"));

  /**
   * Corps envoyés par le miroir de T3 (vérifiés par MirrorScopeTest : objets, types conformes à
   * E22, E23, H1). {@code %s} = valeur substituée à l'envoi.
   */
  public static final List<String> T3_MIRROR_BODIES =
      List.of(
          "{\"name\":\"Étiquette miroir\",\"color\":\"#22c55e\"}",
          "{\"name\":\"  Espaces  \"}",
          "{\"name\":\"Sans couleur\",\"color\":null}",
          "{\"name\":\"" + "é".repeat(70) + "\"}",
          "{\"name\":\"\"}",
          "{}",
          "{\"name\":null,\"color\":null}",
          "{\"name\":\"Renommée\",\"color\":\"\"}",
          "{\"name\":\"Client\",\"type\":\"select\",\"options\":[{\"id\":\"a1b2c3d4\",\"label\":\" Société \"},"
              + "{\"id\":\"opt_é\",\"label\":\"Étiquette é\",\"color\":\"#ef4444\",\"extra\":1},"
              + "{\"id\":\"vide\",\"label\":\"   \"}]}",
          "{\"name\":\"Notes\"}",
          "{\"name\":\"Estimation\",\"type\":\"number\",\"showOnCard\":false}",
          "{\"name\":\"Échéance\",\"type\":\"date\"}",
          "{\"name\":\"Validé\",\"type\":\"checkbox\",\"showOnCard\":true}",
          "{\"name\":\"Lien\",\"type\":\"url\"}",
          "{\"name\":\"Mauvais\",\"type\":\"json\"}",
          "{\"name\":\"Renommé\",\"type\":\"number\"}",
          "{\"options\":[{\"id\":\"a1b2c3d4\",\"label\":\"Société\"}]}",
          "{\"options\":[]}",
          "{\"showOnCard\":false}",
          "{\"value\":\"%s\"}",
          "{\"value\":true}",
          "{\"value\":false}",
          "{\"value\":12}",
          "{\"value\":null}",
          "{\"content\":\"Élément miroir\"}",
          "{\"content\":\"  À trimer  \"}",
          "{\"content\":\"\"}",
          "{\"done\":true}",
          "{\"done\":false}",
          "{\"done\":true,\"content\":\"Renommé et coché\"}",
          "{\"content\":\"Renommé\"}");

  static Account alice;
  static Account bob;
  static Account outsider;
  static int sharedBoard;
  static int sharedCard;
  static int sharedLabel;
  static int sharedField;
  static int sharedItem;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Miroir T3");
    bob = CompatStack.register("Bob Miroir T3");
    outsider = CompatStack.register("Olivier Miroir T3");
    sharedBoard = T2Compat.createBoard(SYMFONY, alice, "Partagé T3");
    T2Compat.addMember(alice, sharedBoard, bob);
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, sharedBoard)).getFirst();
    sharedCard = T2Compat.createCard(SYMFONY, alice, list, "Carte T3 partagée").get("id").asInt();
    sharedLabel =
        T3Compat.createLabel(SYMFONY, alice, sharedBoard, T3_MIRROR_BODIES.getFirst())
            .get("id")
            .asInt();
    sharedField =
        T3Compat.createField(SYMFONY, alice, sharedBoard, T3_MIRROR_BODIES.get(8))
            .get("id")
            .asInt();
    T3Compat.putValue(SYMFONY, alice, sharedCard, sharedField, "\"opt_é\"");
    sharedItem = T3Compat.addItem(SYMFONY, alice, sharedCard, "Partagé").get("id").asInt();
  }

  // ------------------------------------------------------------------ lectures, accès

  @Test
  @DisplayName(
      "SC-CARD-020 / SC-ACTIVITY-008 (T3) — lectures du tableau, de la fiche et de l'historique"
          + " identiques sur le jeu écrit par Symfony, pour le propriétaire et le membre")
  void reads() {
    for (Account who : new Account[] {alice, bob}) {
      T3Compat.assertSame(who, "GET", "/api/boards/" + sharedBoard, null);
      T3Compat.assertSame(who, "GET", "/api/cards/" + sharedCard, null);
      T3Compat.assertSame(who, "GET", "/api/cards/" + sharedCard + "/activity", null);
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-048 (E1, U8-a) — non-membre et inexistant : mêmes 404 des deux côtés sur chaque"
          + " route T3")
  void nonMemberAndMissing() {
    String[][] routes = {
      {"POST", "/api/boards/%d/labels", "{\"name\":\"x\"}", "board"},
      {"PATCH", "/api/labels/%d", "{\"name\":\"x\"}", "label"},
      {"DELETE", "/api/labels/%d", null, "label"},
      {"POST", "/api/boards/%d/custom-fields", "{\"name\":\"x\"}", "board"},
      {"PATCH", "/api/custom-fields/%d", "{\"name\":\"x\"}", "field"},
      {"DELETE", "/api/custom-fields/%d", null, "field"},
      {"PUT", "/api/cards/%d/custom-fields/" + 0, "{\"value\":null}", "card"},
      {"POST", "/api/cards/%d/checklist", "{\"content\":\"x\"}", "card"},
      {"PATCH", "/api/checklist/%d", "{\"done\":true}", "item"},
      {"DELETE", "/api/checklist/%d", null, "item"}
    };
    for (String[] r : routes) {
      int existing =
          switch (r[3]) {
            case "board" -> sharedBoard;
            case "label" -> sharedLabel;
            case "field" -> sharedField;
            case "item" -> sharedItem;
            default -> sharedCard;
          };
      int missing = "board".equals(r[3]) ? 99_999_999 : 88_888_888;
      String path = r[1].replace("/custom-fields/0", "/custom-fields/" + sharedField);
      T3Compat.assertSame(outsider, r[0], path.formatted(existing), r[2]);
      T3Compat.assertSame(alice, r[0], path.formatted(missing), r[2]);
      T3Compat.assertSame(outsider, r[0], path.formatted(missing), r[2]);
    }
  }

  // ------------------------------------------------------------------ écritures (jumeaux)

  @Test
  @DisplayName(
      "SC-CARD-011 — étiquettes : création (trim, 60 points de code, couleur par défaut),"
          + " modification (null ignoré), suppression (retirée des cartes) ; jumeaux identiques")
  void labelWrites() {
    int compared =
        T3Compat.twin(
            "Jumeau étiquettes T3",
            alice,
            bob,
            (s, r) -> {
              String b = "/api/boards/" + s.board();
              int card =
                  id(
                      post(
                          s,
                          alice,
                          "/api/lists/" + s.lists().getFirst() + "/cards",
                          "{\"title\":\"C\"}"));
              int l1 =
                  id(r.record("créer", post(s, alice, b + "/labels", T3_MIRROR_BODIES.getFirst())));
              r.record("créer (trim)", post(s, bob, b + "/labels", T3_MIRROR_BODIES.get(1)));
              r.record("créer sans couleur", post(s, bob, b + "/labels", T3_MIRROR_BODIES.get(2)));
              r.record("créer 70 é", post(s, alice, b + "/labels", T3_MIRROR_BODIES.get(3)));
              r.record("créer sans nom", post(s, alice, b + "/labels", T3_MIRROR_BODIES.get(4)));
              r.record("créer vide", post(s, alice, b + "/labels", T3_MIRROR_BODIES.get(5)));
              r.record("créer JSON invalide", post(s, alice, b + "/labels", "pas du json"));
              r.record(
                  "modifier null", patch(s, bob, "/api/labels/" + l1, T3_MIRROR_BODIES.get(6)));
              r.record("modifier", patch(s, bob, "/api/labels/" + l1, T3_MIRROR_BODIES.get(7)));
              r.record(
                  "modifier vide", patch(s, bob, "/api/labels/" + l1, T3_MIRROR_BODIES.get(5)));
              r.record("nom vide", patch(s, bob, "/api/labels/" + l1, T3_MIRROR_BODIES.get(4)));
              r.record(
                  "porter", patch(s, alice, "/api/cards/" + card, "{\"labelIds\":[" + l1 + "]}"));
              r.record("supprimer", delete(s, alice, "/api/labels/" + l1));
              r.record("supprimer encore", delete(s, alice, "/api/labels/" + l1));
              r.record("fiche", get(s, alice, "/api/cards/" + card));
              r.record("historique", get(s, alice, "/api/cards/" + card + "/activity"));
              r.record("tableau", get(s, alice, b));
            });
    assertThat(compared).isGreaterThan(15);
  }

  @Test
  @DisplayName(
      "SC-CARD-019 / 022 — champs : création de chaque type (options nettoyées, position,"
          + " showOnCard), type invalide, modification (type ignoré, options remplacées),"
          + " suppression ; jumeaux identiques")
  void fieldWrites() {
    T3Compat.twin(
        "Jumeau champs T3",
        alice,
        bob,
        (s, r) -> {
          String b = "/api/boards/" + s.board();
          int f1 =
              id(r.record("select", post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(8))));
          r.record("text par défaut", post(s, bob, b + "/custom-fields", T3_MIRROR_BODIES.get(9)));
          r.record("number", post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(10)));
          r.record("date", post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(11)));
          r.record("checkbox", post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(12)));
          int last =
              id(r.record("url", post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(13))));
          r.record("type invalide", post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(14)));
          r.record("sans nom", post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(5)));
          r.record(
              "renommer, type ignoré",
              patch(s, bob, "/api/custom-fields/" + f1, T3_MIRROR_BODIES.get(15)));
          r.record(
              "options remplacées",
              patch(s, bob, "/api/custom-fields/" + f1, T3_MIRROR_BODIES.get(16)));
          r.record("masquer", patch(s, bob, "/api/custom-fields/" + f1, T3_MIRROR_BODIES.get(18)));
          r.record("rien", patch(s, bob, "/api/custom-fields/" + f1, T3_MIRROR_BODIES.get(5)));
          r.record(
              "options vidées",
              patch(s, bob, "/api/custom-fields/" + f1, T3_MIRROR_BODIES.get(17)));
          r.record("tableau", get(s, alice, b));
          // Suppression du DERNIER champ seulement : aucune création ensuite (E25 exclue).
          r.record("supprimer", delete(s, alice, "/api/custom-fields/" + last));
          r.record("supprimer encore", delete(s, alice, "/api/custom-fields/" + last));
          r.record("tableau final", get(s, alice, b));
        });
  }

  @Test
  @DisplayName(
      "SC-CARD-020 / SC-ACTIVITY-008 (T3) — valeurs de chaque type (chaînes, nombre JSON,"
          + " booléens), effacement d'une valeur présente, option retirée (orpheline), historique"
          + " field_set / field_cleared ; jumeaux identiques")
  void valueWrites() {
    T3Compat.twin(
        "Jumeau valeurs T3",
        alice,
        bob,
        (s, r) -> {
          String b = "/api/boards/" + s.board();
          int card =
              id(
                  post(
                      s,
                      alice,
                      "/api/lists/" + s.lists().getFirst() + "/cards",
                      "{\"title\":\"V\"}"));
          int select = id(post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(8)));
          int text = id(post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(9)));
          int number = id(post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(10)));
          int date = id(post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(11)));
          int check = id(post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(12)));
          int url = id(post(s, alice, b + "/custom-fields", T3_MIRROR_BODIES.get(13)));
          String c = "/api/cards/" + card + "/custom-fields/";
          r.record("select", put(s, bob, c + select, value("opt_é")));
          r.record("select inconnue", put(s, bob, c + select, value("inconnue")));
          r.record("texte", put(s, bob, c + text, value("a/b é 😀 \\\" " + "x".repeat(90))));
          r.record("nombre chaîne", put(s, bob, c + number, value("12.50")));
          r.record("nombre 1e3", put(s, bob, c + number, value("1e3")));
          r.record("nombre JSON", put(s, bob, c + number, T3_MIRROR_BODIES.get(22)));
          r.record("nombre invalide", put(s, bob, c + number, value("abc")));
          r.record("date", put(s, bob, c + date, value("2026-11-30")));
          r.record("date-heure", put(s, bob, c + date, value("2026-12-01T23:30:00-05:00")));
          r.record("coché", put(s, bob, c + check, T3_MIRROR_BODIES.get(20)));
          r.record("décoché", put(s, bob, c + check, T3_MIRROR_BODIES.get(21)));
          r.record("url", put(s, bob, c + url, value("https://exemple.fr/a?b=c")));
          r.record("url javascript", put(s, bob, c + url, value("javascript:alert(1)")));
          r.record("effacer le texte", put(s, bob, c + text, T3_MIRROR_BODIES.get(23)));
          r.record(
              "option retirée",
              patch(s, alice, "/api/custom-fields/" + select, T3_MIRROR_BODIES.get(17)));
          r.record("fiche", get(s, alice, "/api/cards/" + card));
          r.record("historique", get(s, alice, "/api/cards/" + card + "/activity"));
          r.record("tableau", get(s, alice, b));
        });
  }

  @Test
  @DisplayName(
      "SC-CARD-012 / SC-ACTIVITY-008 (T3) — checklist : ajout (trim, position), coche, décoche,"
          + " coche et renomme (ancien contenu), renommage, suppression du dernier ; jumeaux"
          + " identiques")
  void checklistWrites() {
    T3Compat.twin(
        "Jumeau checklist T3",
        alice,
        bob,
        (s, r) -> {
          int card =
              id(
                  post(
                      s,
                      alice,
                      "/api/lists/" + s.lists().getFirst() + "/cards",
                      "{\"title\":\"K\"}"));
          String add = "/api/cards/" + card + "/checklist";
          int i1 = id(r.record("ajout", post(s, alice, add, T3_MIRROR_BODIES.get(24))));
          int i2 = id(r.record("ajout (trim)", post(s, bob, add, T3_MIRROR_BODIES.get(25))));
          int i3 =
              id(
                  r.record(
                      "ajout 300", post(s, bob, add, T3Compat.body("content", "é".repeat(300)))));
          r.record("ajout vide", post(s, bob, add, T3_MIRROR_BODIES.get(26)));
          r.record("cocher", patch(s, bob, "/api/checklist/" + i1, T3_MIRROR_BODIES.get(27)));
          r.record(
              "cocher encore", patch(s, bob, "/api/checklist/" + i1, T3_MIRROR_BODIES.get(27)));
          r.record("décocher", patch(s, bob, "/api/checklist/" + i1, T3_MIRROR_BODIES.get(28)));
          r.record(
              "cocher et renommer",
              patch(s, bob, "/api/checklist/" + i2, T3_MIRROR_BODIES.get(29)));
          r.record("renommer", patch(s, alice, "/api/checklist/" + i1, T3_MIRROR_BODIES.get(30)));
          r.record(
              "renommer vide", patch(s, alice, "/api/checklist/" + i1, T3_MIRROR_BODIES.get(26)));
          r.record("supprimer le dernier", delete(s, alice, "/api/checklist/" + i3));
          r.record("supprimer encore", delete(s, alice, "/api/checklist/" + i3));
          r.record("fiche", get(s, alice, "/api/cards/" + card));
          r.record("historique", get(s, alice, "/api/cards/" + card + "/activity"));
        });
  }

  // ------------------------------------------------------------------ appels

  private static String value(String v) {
    return T3_MIRROR_BODIES.get(19).formatted(v.replace("\\", "\\\\").replace("\"", "\\\""));
  }

  private static Response call(
      T2Compat.Side s, Account who, String method, String path, String body) {
    return send(s.base(), who, method, path, body);
  }

  private static Response get(T2Compat.Side s, Account who, String path) {
    return call(s, who, "GET", path, null);
  }

  private static Response post(T2Compat.Side s, Account who, String path, String body) {
    return call(s, who, "POST", path, body);
  }

  private static Response patch(T2Compat.Side s, Account who, String path, String body) {
    return call(s, who, "PATCH", path, body);
  }

  private static Response put(T2Compat.Side s, Account who, String path, String body) {
    return call(s, who, "PUT", path, body);
  }

  private static Response delete(T2Compat.Side s, Account who, String path) {
    return call(s, who, "DELETE", path, null);
  }

  private static int id(Response created) {
    JsonNode body = json(created);
    assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    return body.get("id").asInt();
  }
}

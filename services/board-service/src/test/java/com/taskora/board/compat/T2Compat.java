package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Aides des tests de compatibilité de la tranche T2 (lot D) : jeu de données construit par l'API de
 * Symfony, appels croisés sur les deux amonts, normalisation des jumeaux, concurrence sans {@code
 * sleep}, relevé du routage.
 *
 * <p>Les classes {@code compat} de T2 ne jouent leurs routes que si {@code
 * -Dcompat.t2.enabled=true} (demande CI B8). Amont attendu des routes T2 derrière nginx : {@code
 * -Dcompat.board.t2=board|api} (par défaut : la valeur de {@code compat.board.t1}), voir {@link
 * #t2OnBoard()}.
 */
final class T2Compat {
  static final String MARKER = "X-Taskora-Backend";

  /** Octets d'un PNG 1×1 valide (pièce jointe « image » de Symfony). */
  static final byte[] PNG =
      Base64.getDecoder()
          .decode(
              "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");

  private static final Pattern ATOM_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T.");

  private T2Compat() {}

  // ------------------------------------------------------------------ passes de board-compat

  /** Amont attendu de T2 derrière nginx (passes B8 : api, board, T2 seule de retour sur api). */
  static String t2Upstream() {
    return System.getProperty("compat.board.t2", System.getProperty("compat.board.t1", "api"));
  }

  static boolean t2OnBoard() {
    return "board".equals(t2Upstream());
  }

  // ------------------------------------------------------------------ jeu de données (API Symfony)

  static int createBoard(String base, Account who, String title) {
    Response r = send(base, who, "POST", "/api/boards", "{\"title\":\"" + title + "\"}");
    assertThat(r.statusCode())
        .as("création du tableau sur %s : %s", base, r.asString())
        .isEqualTo(201);
    return json(r).get("id").asInt();
  }

  static JsonNode getBoard(String base, Account who, int board) {
    Response r = send(base, who, "GET", "/api/boards/" + board, null);
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    return json(r);
  }

  static List<Integer> listIds(JsonNode board) {
    List<Integer> ids = new ArrayList<>();
    board.get("lists").forEach(l -> ids.add(l.get("id").asInt()));
    return ids;
  }

  static List<Integer> labelIds(JsonNode board) {
    List<Integer> ids = new ArrayList<>();
    board.get("labels").forEach(l -> ids.add(l.get("id").asInt()));
    return ids;
  }

  static void addMember(Account owner, int board, Account member) {
    Response r =
        send(
            SYMFONY,
            owner,
            "POST",
            "/api/boards/" + board + "/members",
            "{\"email\":\"" + member.email() + "\"}");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
  }

  static JsonNode createCard(String base, Account who, int list, String title) {
    Response r =
        send(base, who, "POST", "/api/lists/" + list + "/cards", "{\"title\":\"" + title + "\"}");
    assertThat(r.statusCode())
        .as("création de carte sur %s : %s", base, r.asString())
        .isEqualTo(201);
    return json(r);
  }

  /**
   * Création par board-service dans un tableau, avec les contrôles de B-ADR-14 point 15 : le numéro
   * attribué est strictement supérieur à tout numéro de carte ouverte du tableau (relu côté
   * Symfony, indépendant de board-service) et aucun numéro n'est en double, avant comme après.
   * {@code card_seq} = plus grand numéro après la création est exigé par {@link
   * #assertCardSeqRepaired}, sur les compteurs de {@code verify}.
   */
  static JsonNode createCardOnBoardService(Account who, int board, int list, String title) {
    List<Integer> existing = openCardNumbers(SYMFONY, who, board);
    JsonNode card = createCard(BOARD, who, list, title);
    assertAssignedAboveExisting(existing, card.get("number").asInt());
    assertThat(openCardNumbers(SYMFONY, who, board))
        .as("V3 : numéros du tableau %d distincts après la création par board-service", board)
        .doesNotHaveDuplicates();
    return card;
  }

  /** Numéros des cartes ouvertes de toutes les listes ouvertes du tableau, lus par {@code base}. */
  static List<Integer> openCardNumbers(String base, Account who, int board) {
    List<Integer> numbers = new ArrayList<>();
    for (int list : listIds(getBoard(base, who, board))) {
      Response r = send(base, who, "GET", "/api/lists/" + list + "/cards?limit=200", null);
      assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
      json(r).get("items").forEach(item -> numbers.add(item.get("number").asInt()));
    }
    return numbers;
  }

  /** Le numéro attribué est supérieur à tous les numéros existants (donc jamais réutilisé). */
  static void assertAssignedAboveExisting(List<Integer> existing, int assigned) {
    assertThat(existing).as("numéros existants avant la création").doesNotHaveDuplicates();
    int highest = existing.stream().max(Integer::compare).orElse(0);
    assertThat(assigned)
        .as("numéro attribué par board-service > tout numéro existant (plus grand : %d)", highest)
        .isGreaterThan(highest);
    assertThat(existing).as("numéro attribué jamais réutilisé").doesNotContain(assigned);
  }

  /**
   * Après une création par board-service : le retard de {@code card_seq} que Symfony a pu laisser
   * (V3.card_seq_behind) est rattrapé. {@code baseline} est pris avant toute écriture du test
   * (tableau neuf, aucun retard de ce tableau), {@code beforeProbe} juste avant la création de
   * board-service : seule board-service écrit entre {@code beforeProbe} et {@code afterProbe}, et
   * sa création ne peut que réparer. Donc {@code afterProbe} ne dépasse ni l'un ni l'autre ; un
   * {@code card_seq_behind} resté positif au-dessus de la ligne de base est une régression de
   * board-service. Sans commande de {@code verify} (maps vides) : sans objet.
   */
  static void assertCardSeqRepaired(
      Map<String, Long> baseline, Map<String, Long> beforeProbe, Map<String, Long> afterProbe) {
    long lag = afterProbe.getOrDefault(SEQ_BEHIND, 0L);
    assertThat(lag)
        .as(
            "V3.card_seq_behind après la création par board-service : %d (ligne de base %d) ; un"
                + " retard resté positif est une régression de card_seq côté board-service",
            lag, baseline.getOrDefault(SEQ_BEHIND, 0L))
        .isLessThanOrEqualTo(baseline.getOrDefault(SEQ_BEHIND, 0L));
    assertThat(lag)
        .as("V3.card_seq_behind ne monte pas pendant la création par board-service")
        .isLessThanOrEqualTo(beforeProbe.getOrDefault(SEQ_BEHIND, 0L));
  }

  static JsonNode patchCard(String base, Account who, int card, String body) {
    Response r = send(base, who, "PATCH", "/api/cards/" + card, body);
    assertThat(r.statusCode()).as("PATCH carte sur %s : %s", base, r.asString()).isEqualTo(200);
    return json(r);
  }

  static JsonNode getCard(String base, Account who, int card) {
    Response r = send(base, who, "GET", "/api/cards/" + card, null);
    assertThat(r.statusCode()).as("GET carte sur %s : %s", base, r.asString()).isEqualTo(200);
    return json(r);
  }

  /** Pièce jointe ajoutée par Symfony (le seul à écrire {@code attachment} en T2). */
  static JsonNode attach(Account who, int card, String name, String mime, byte[] content) {
    Response r =
        CompatStack.as(SYMFONY, who)
            .multiPart("file", name, content, mime)
            .post("/api/cards/" + card + "/attachments");
    assertThat(r.statusCode()).as("pièce jointe : %s", r.asString()).isEqualTo(201);
    return json(r);
  }

  /** Export Trello minimal : une liste, deux cartes dont une sans {@code idShort} (E14). */
  static String trelloExport(String name, int highestShort, String externalActor) {
    String actions =
        externalActor == null
            ? "[]"
            : "[{\"type\":\"createCard\",\"date\":\"2026-07-14T09:15:00.000Z\","
                + "\"idMemberCreator\":\"membre-externe\",\"memberCreator\":{\"fullName\":\""
                + externalActor
                + "\"},\"data\":{\"card\":{\"id\":\"c-numbered\"},\"list\":{\"name\":\"À faire\"}}}]";
    return "{\"name\":\""
        + name
        + "\",\"lists\":[{\"id\":\"l1\",\"name\":\"À faire\",\"pos\":1}],"
        + "\"cards\":[{\"id\":\"c-numbered\",\"idList\":\"l1\",\"name\":\"Importée numérotée\","
        + "\"idShort\":"
        + highestShort
        + ",\"pos\":1},"
        + "{\"id\":\"c-unnumbered\",\"idList\":\"l1\",\"name\":\"Importée sans numéro\",\"pos\":2}],"
        + "\"actions\":"
        + actions
        + "}";
  }

  /** Import Trello par Symfony (multipart) : identifiant du tableau créé. */
  static int importTrello(Account who, String export) {
    Response r =
        CompatStack.as(SYMFONY, who)
            .multiPart(
                "file", "export.json", export.getBytes(StandardCharsets.UTF_8), "application/json")
            .post("/api/import/trello");
    assertThat(r.statusCode()).as("import Trello : %s", r.asString()).isEqualTo(201);
    return json(r).get("boardId").asInt();
  }

  // ------------------------------------------------------------------ comparaison

  /** Statut et JSON identiques, même requête, mêmes données (lecture ou écriture idempotente). */
  static void assertSame(Account who, String method, String path, String body) {
    Response s = send(SYMFONY, who, method, path, body);
    Response b = send(BOARD, who, method, path, body);
    assertThat(b.statusCode())
        .as("%s %s : statut (Symfony : %s)", method, path, s.asString())
        .isEqualTo(s.statusCode());
    assertThat(json(b)).as("%s %s : corps", method, path).isEqualTo(json(s));
  }

  /**
   * Copie normalisée pour comparer deux jumeaux : {@code id} des ressources (objets sans {@code
   * email}, donc ni utilisateur ni acteur), {@code listId}, {@code boardId}, {@code cardId}, {@code
   * commentId}, {@code coverAttachmentId} et éléments de {@code labelIds} deviennent {@code "<id>"}
   * ; les horodatages ATOM deviennent {@code "<date>"}.
   */
  static JsonNode normalized(JsonNode n) {
    if (n == null) {
      return null;
    }
    JsonNode out = n.deepCopy();
    normalizeInPlace(out);
    return out;
  }

  private static void normalizeInPlace(JsonNode n) {
    if (n instanceof ObjectNode o) {
      boolean user = o.has("email");
      for (String name : List.copyOf(o.propertyNames())) {
        JsonNode child = o.get(name);
        boolean resourceId =
            ("id".equals(name) && !user)
                || List.of("listId", "boardId", "cardId", "commentId", "coverAttachmentId")
                    .contains(name);
        if (resourceId && child.isIntegralNumber()) {
          o.put(name, "<id>");
        } else if ("labelIds".equals(name) && child instanceof ArrayNode ids) {
          for (int i = 0; i < ids.size(); i++) {
            ids.set(i, "<id>");
          }
        } else if (child.isString() && ATOM_DATE.matcher(child.asString()).lookingAt()) {
          o.put(name, "<date>");
        } else {
          normalizeInPlace(child);
        }
      }
    } else if (n instanceof ArrayNode a) {
      for (int i = 0; i < a.size(); i++) {
        JsonNode child = a.get(i);
        if (child.isString() && ATOM_DATE.matcher(child.asString()).lookingAt()) {
          a.set(i, "<date>");
        } else {
          normalizeInPlace(child);
        }
      }
    }
  }

  /** Réponse conservée pour comparaison d'un jumeau à l'autre. */
  record Step(String label, int status, JsonNode body) {}

  /** Journal des étapes d'un scénario joué sur un jumeau. */
  static final class Recorder {
    final List<Step> steps = new ArrayList<>();

    Response record(String label, Response r) {
      JsonNode body = r.asString() == null || r.asString().isEmpty() ? null : json(r);
      steps.add(new Step(label, r.statusCode(), normalized(body)));
      return r;
    }

    /**
     * Comme {@link #record}, pour {@code GET /boards/{id}/cards} dont les <b>clés</b> sont des
     * identifiants de listes : chaque clé qui désigne l'une des listes du jumeau devient {@code
     * "list#<rang>"} (rang de la liste dans le tableau), de sorte que les jumeaux, qui n'ont pas
     * les mêmes identifiants, se comparent clé par clé et valeur par valeur ; une clé étrangère au
     * tableau reste telle quelle (donc fait échouer la comparaison).
     */
    Response recordKeyedByList(String label, Response r, List<Integer> lists) {
      JsonNode body = json(r);
      if (body instanceof ObjectNode o) {
        ObjectNode renamed = o.deepCopy();
        renamed.removeAll();
        for (String name : List.copyOf(o.propertyNames())) {
          int rank =
              name.chars().allMatch(Character::isDigit) ? lists.indexOf(Integer.valueOf(name)) : -1;
          renamed.set(rank >= 0 ? "list#" + rank : name, o.get(name));
        }
        body = renamed;
      }
      steps.add(new Step(label, r.statusCode(), normalized(body)));
      return r;
    }
  }

  /** Un jumeau : amont, tableau, listes (par rang), membres. */
  record Side(String base, int board, List<Integer> lists, Account owner, Account member) {}

  /** Scénario rejoué à l'identique sur chaque jumeau. */
  interface Script {
    void run(Side side, Recorder rec);
  }

  /**
   * Crée deux jumeaux (un tableau par amont, mêmes membres) puis rejoue {@code script} sur chacun ;
   * les statuts et les corps normalisés doivent être identiques étape par étape. Rend le nombre
   * d'étapes comparées.
   */
  static int twin(String title, Account owner, Account member, Script script) {
    Recorder onSymfony = new Recorder();
    Recorder onBoard = new Recorder();
    for (String base : new String[] {SYMFONY, BOARD}) {
      int board = createBoard(base, owner, title);
      addMember(owner, board, member);
      Side side = new Side(base, board, listIds(getBoard(base, owner, board)), owner, member);
      script.run(side, SYMFONY.equals(base) ? onSymfony : onBoard);
    }
    assertThat(onBoard.steps).hasSameSizeAs(onSymfony.steps);
    for (int i = 0; i < onSymfony.steps.size(); i++) {
      Step s = onSymfony.steps.get(i);
      Step b = onBoard.steps.get(i);
      assertThat(b.label()).isEqualTo(s.label());
      assertThat(b.status())
          .as("%s : statut (Symfony : %s)", s.label(), s.body())
          .isEqualTo(s.status());
      assertThat(b.body()).as("%s : corps", s.label()).isEqualTo(s.body());
    }
    return onSymfony.steps.size();
  }

  // ------------------------------------------------------------------ concurrence (sans sleep)

  /**
   * Lance les tâches ensemble (portillon {@link CountDownLatch}) et rend leurs résultats dans
   * l'ordre ; aucune attente par durée.
   */
  static <T> List<T> parallel(List<Callable<T>> tasks) {
    ExecutorService pool = Executors.newFixedThreadPool(Math.min(tasks.size(), 50));
    CountDownLatch go = new CountDownLatch(1);
    try {
      List<Future<T>> futures = new ArrayList<>();
      for (Callable<T> task : tasks) {
        futures.add(
            pool.submit(() -> {
              go.await();
              return task.call();
            }));
      }
      go.countDown();
      List<T> out = new ArrayList<>();
      for (Future<T> f : futures) {
        out.add(f.get());
      }
      return out;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } catch (ExecutionException e) {
      throw new IllegalStateException(e.getCause());
    } finally {
      pool.shutdownNow();
    }
  }

  // ------------------------------------------------------------------ invariants lisibles par
  // l'API

  /**
   * V1 et V3 observés par l'API de l'amont {@code base} sur UN tableau : positions des cartes
   * ouvertes de chaque liste = 0..n−1 ; numéros des cartes du tableau distincts. À n'utiliser pour
   * V1 que sur un tableau où seul board-service (qui verrouille) ou des écritures séquentielles ont
   * écrit des positions : Symfony ne verrouille rien (B-ADR-14 point 12).
   */
  static void assertInvariants(String base, Account who, int board) {
    assertInvariants(base, who, board, true);
  }

  /**
   * Comme {@link #assertInvariants(String, Account, int)} ; {@code positions} faux : seul V3
   * (numéros distincts) est exigé, pour un tableau où Symfony a écrit des positions en parallèle.
   */
  static void assertInvariants(String base, Account who, int board, boolean positions) {
    JsonNode b = getBoard(base, who, board);
    List<Integer> numbers = new ArrayList<>();
    for (int list : listIds(b)) {
      Response r = send(base, who, "GET", "/api/lists/" + list + "/cards?limit=200", null);
      assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
      JsonNode items = json(r).get("items");
      for (int i = 0; i < items.size(); i++) {
        if (positions) {
          assertThat(items.get(i).get("position").asInt())
              .as("V1 : position de la carte %d (liste %d)", items.get(i).get("id").asInt(), list)
              .isEqualTo(i);
        }
        numbers.add(items.get(i).get("number").asInt());
      }
    }
    assertThat(numbers).as("V3 : numéros distincts").doesNotHaveDuplicates();
  }

  private static final Pattern VERIFY_COUNTER =
      Pattern.compile("^(V[1-8][\\w.]*)=(\\d+)$", Pattern.MULTILINE);

  /** Compteurs de la dernière exécution de verify de cette JVM (référence du code de sortie 2). */
  private static final java.util.concurrent.atomic.AtomicReference<Map<String, Long>> LAST_VERIFY =
      new java.util.concurrent.atomic.AtomicReference<>(Map.of());

  /** Compteur de tableaux dont {@code card_seq} est inférieur au plus grand numéro. */
  static final String SEQ_BEHIND = "V3.card_seq_behind";

  /**
   * Compteurs que des écritures de Symfony sans verrou peuvent légitimement faire monter (B-ADR-14
   * points 12, 13 et 15) : positions (V1, V2) et retard de {@code card_seq} (recul absolu de {@code
   * setCardSeq}). Tout le reste (V3.duplicate_numbers, V4 à V8) doit rester sans hausse.
   */
  static boolean mayRiseUnderSymfonyWrites(String key) {
    return key.startsWith("V1") || key.startsWith("V2") || SEQ_BEHIND.equals(key);
  }

  /**
   * Code de sortie 2 de {@code verify} : les compteurs en hausse par rapport à l'exécution
   * précédente ne peuvent être que V1, V2 ou V3.card_seq_behind.
   */
  static void assertNoRiseOutsideSymfonyWrites(
      Map<String, Long> before, Map<String, Long> after, String output) {
    for (Map.Entry<String, Long> e : after.entrySet()) {
      if (!mayRiseUnderSymfonyWrites(e.getKey()) && before.containsKey(e.getKey())) {
        assertThat(e.getValue())
            .as(
                "verify (code 2) : %s ne doit pas monter (avant %d, après %d) ; seuls V1, V2 et"
                    + " V3.card_seq_behind le peuvent : %s",
                e.getKey(), before.get(e.getKey()), e.getValue(), output)
            .isLessThanOrEqualTo(before.get(e.getKey()));
      }
    }
  }

  /**
   * Compteurs de {@code --board.verify=check} (commande de {@code -Dcompat.board.verify.command=…},
   * fournie par la CI) ; vide si la commande n'est pas fournie. Le code de sortie 1 (erreur
   * technique) échoue ; 0 et 2 sont acceptés : le code 2 n'est accepté que si les compteurs en
   * hausse (par rapport à l'exécution précédente) sont V1, V2 ou V3.card_seq_behind, que les
   * écritures de Symfony sans verrou provoquent légitimement (B-ADR-14 points 12, 13 et 15) ;
   * V3.duplicate_numbers et V4 à V8 en hausse échouent. Le premier appel d'une JVM n'a pas de
   * référence : il la fixe sans comparaison (m8) ; la référence n'est mise à jour qu'après une
   * comparaison réussie, donc jamais par un état intermédiaire d'un test échoué. Le retard de
   * {@code card_seq} n'est exigé nul qu'après une création de board-service : {@link
   * #assertCardSeqRepaired}.
   */
  static Map<String, Long> verifyCounters() {
    String command = System.getProperty("compat.board.verify.command");
    if (command == null || command.isBlank()) {
      return Map.of();
    }
    try {
      Process p =
          new ProcessBuilder(CompatTarget.composeCommand("compat.board.verify.command"))
              .redirectErrorStream(true)
              .start();
      String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      int exit = p.waitFor();
      assertThat(exit)
          .as("verify (0 ou 2 attendu, pas d'erreur technique) : %s", output)
          .isIn(0, 2);
      Map<String, Long> counters = new TreeMap<>();
      Matcher m = VERIFY_COUNTER.matcher(output);
      while (m.find()) {
        counters.put(m.group(1), Long.parseLong(m.group(2)));
      }
      assertThat(counters)
          .as("verify : la sortie porte les compteurs V1 à V8 : %s", output)
          .isNotEmpty();
      if (exit == 2) {
        // M2, B-ADR-14 point 15 : le code 2 n'est toléré que si les compteurs en hausse sont V1, V2
        // ou V3.card_seq_behind (écritures de Symfony sans verrou) ; le reste ne doit pas monter.
        assertNoRiseOutsideSymfonyWrites(LAST_VERIFY.get(), counters, output);
      }
      LAST_VERIFY.set(counters);
      return counters;
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  /**
   * V3.duplicate_numbers et V4 à V8 ne doivent pas augmenter entre {@code before} et {@code after}
   * (B-ADR-14 point 15) ; V1, V2 et V3.card_seq_behind (écritures de Symfony sans verrou) ne sont
   * pas comparés ici : voir {@link #assertCardSeqRepaired} pour ce dernier.
   */
  static void assertNoNewViolationsExceptSymfonyWrites(
      Map<String, Long> before, Map<String, Long> after) {
    for (Map.Entry<String, Long> e : after.entrySet()) {
      String key = e.getKey();
      if (!mayRiseUnderSymfonyWrites(key)) {
        assertThat(e.getValue())
            .as(
                "verify %s : après (%d) ne dépasse pas avant (%d)",
                key, e.getValue(), before.getOrDefault(key, 0L))
            .isLessThanOrEqualTo(before.getOrDefault(key, 0L));
      }
    }
  }
}

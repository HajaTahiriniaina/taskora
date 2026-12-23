package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Exports.CARD_ID;
import static com.taskora.imports.support.Exports.LABEL_ID;
import static com.taskora.imports.support.Exports.LIST_ID;
import static com.taskora.imports.support.Exports.MEMBER_ID;
import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.card;
import static com.taskora.imports.support.Exports.checklist;
import static com.taskora.imports.support.Exports.obj;
import static com.taskora.imports.support.Exports.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import java.io.Serial;
import java.math.BigDecimal;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-039, quatrième contre-revue (M4) : aucun élément d'export n'est retenu avant d'avoir
 * été compté. Chaque collection de l'export lue par {@code ExportAnalysis} a ses cas ici ; une
 * collection nouvelle doit y entrer (voir {@link #everyCollectionIsCovered}).
 */
class ExportCollectionBoundsTest {
  private static final int MAX = 200_000;

  /** Collections de l'export, par chemin ; « {valeurs} » : parcourues sans nom de champ. */
  private static final Set<String> COLLECTIONS =
      Set.of(
          "members",
          "labels",
          "lists",
          "cards",
          "checklists",
          "checklists[].checkItems",
          "actions",
          "cards[].attachments",
          "cards[].idLabels",
          "cards[].idMembers",
          "actions[].data{valeurs}");

  /** Champs lus par l'analyseur qui ne sont pas des collections : scalaires et objets. */
  private static final Set<String> NOT_COLLECTIONS =
      Set.of(
          "name",
          "desc",
          "prefs",
          "prefs.background",
          "members[].id",
          "members[].fullName",
          "members[].username",
          "labels[].id",
          "labels[].name",
          "labels[].color",
          "lists[].id",
          "lists[].name",
          "lists[].pos",
          "lists[].closed",
          "cards[].id",
          "cards[].idList",
          "cards[].idShort",
          "cards[].name",
          "cards[].pos",
          "cards[].closed",
          "cards[].dateLastActivity",
          "cards[].cover",
          "cards[].cover.color",
          "cards[].cover.idAttachment",
          "cards[].desc",
          "cards[].due",
          "cards[].dueComplete",
          "cards[].shortLink",
          "cards[].badges",
          "cards[].badges.comments",
          "cards[].attachments[].id",
          "cards[].attachments[].name",
          "cards[].attachments[].fileName",
          "cards[].attachments[].url",
          "cards[].attachments[].isUpload",
          "cards[].attachments[].isMalicious",
          "cards[].attachments[].bytes",
          "cards[].attachments[].date",
          "cards[].attachments[].idMember",
          "checklists[].idCard",
          "checklists[].checkItems[].name",
          "checklists[].checkItems[].pos",
          "checklists[].checkItems[].state",
          "actions[].type",
          "actions[].date",
          "actions[].idMemberCreator",
          "actions[].memberCreator",
          "actions[].memberCreator.fullName",
          "actions[].member",
          "actions[].member.fullName",
          "actions[].data",
          "actions[].data.card",
          "actions[].data.card.id",
          "actions[].data.card.name",
          "actions[].data.card.due",
          "actions[].data.card.dueComplete",
          "actions[].data.text",
          "actions[].data.old",
          "actions[].data.old.name",
          "actions[].data.old.due",
          "actions[].data.old.dueComplete",
          "actions[].data.old.desc",
          "actions[].data.list",
          "actions[].data.list.name",
          "actions[].data.listBefore",
          "actions[].data.listBefore.name",
          "actions[].data.listAfter",
          "actions[].data.listAfter.name",
          "actions[].data.idMember",
          "actions[].data.attachment",
          "actions[].data.attachment.name",
          "actions[].data.label",
          "actions[].data.label.name",
          "actions[].data.label.color",
          "actions[].data.checkItem",
          "actions[].data.checkItem.name",
          "actions[].data.checkItem.state");

  private static TrelloExportParser.Parsed parse(Map<String, Object> export) {
    return new TrelloExportParser(Fixtures.PARIS)
        .parse(
            export,
            Fixtures.OWNER,
            List.of(new KnownUser(Fixtures.OWNER, "Alice Martin")),
            Fixtures.NOW);
  }

  private static void refused(Map<String, Object> export) {
    assertThatThrownBy(() -> parse(export))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(Fixtures.NOT_AN_EXPORT);
  }

  // ------------------------------------------------------------------ pièges

  private static Map<String, Object> neverReadObject() {
    return new AbstractMap<>() {
      @Override
      public Object get(Object key) {
        throw new AssertionError("élément lu après le dépassement de la borne : " + key);
      }

      @Override
      public Set<Map.Entry<String, Object>> entrySet() {
        throw new AssertionError("élément parcouru après le dépassement de la borne");
      }
    };
  }

  /** Identifiant piégé : sa conversion en clé échoue. */
  private static final class NeverReadId extends Number {
    @Serial private static final long serialVersionUID = 1L;

    @Override
    public String toString() {
      throw new AssertionError("identifiant lu après le dépassement de la borne");
    }

    @Override
    public int intValue() {
      throw new AssertionError(toString());
    }

    @Override
    public long longValue() {
      throw new AssertionError(toString());
    }

    @Override
    public float floatValue() {
      throw new AssertionError(toString());
    }

    @Override
    public double doubleValue() {
      throw new AssertionError(toString());
    }
  }

  // ------------------------------------------------------------------ une sorte par collection

  /**
   * Une sorte d'élément d'une collection.
   *
   * @param collection chemin dans l'export
   * @param what sorte
   * @param build export portant {@code n} éléments de cette sorte
   * @param under plus grand {@code n} accepté (ou juste sous la borne si l'élément n'est pas
   *     produit)
   * @param produced vrai si chaque élément compte dans les éléments produits : {@code under + 1}
   *     porte alors le total à 200 001
   * @param trapped collection piégée de l'export construit
   * @param trap élément piégé
   * @param retained nombre d'éléments retenus dans la commande ou le rapport
   * @param expected valeur de {@code retained} pour {@code under}
   */
  private record Kind(
      String collection,
      String what,
      IntFunction<Map<String, Object>> build,
      int under,
      boolean produced,
      Function<Map<String, Object>, List<Object>> trapped,
      Supplier<Object> trap,
      ToIntFunction<TrelloExportParser.Parsed> retained,
      int expected) {
    @Override
    public String toString() {
      return collection + " : " + what;
    }
  }

  private static List<Object> many(int n, IntFunction<Object> item) {
    List<Object> out = new ArrayList<>(n + 1);
    for (int i = 0; i < n; i++) {
      out.add(item.apply(i));
    }
    return out;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> first(Map<String, Object> export, String name) {
    return (Map<String, Object>) array(export, name).getFirst();
  }

  @SuppressWarnings("unchecked")
  private static List<Object> list(Object value) {
    return (List<Object>) value;
  }

  private static Map<String, Object> with(String name, List<Object> items) {
    Map<String, Object> export = Exports.oneCard();
    export.put(name, items);
    return export;
  }

  private static Map<String, Object> withCardField(String field, List<Object> items) {
    Map<String, Object> export = Exports.oneCard();
    first(export, "cards").put(field, items);
    return export;
  }

  /** Sorte portée par une collection de premier niveau d'un export à une carte (2 éléments). */
  private static Kind top(
      String name,
      String what,
      IntFunction<Object> item,
      boolean produced,
      ToIntFunction<TrelloExportParser.Parsed> retained,
      int expected) {
    return new Kind(
        name,
        what,
        n -> with(name, many(n, item)),
        MAX - 2,
        produced,
        e -> array(e, name),
        ExportCollectionBoundsTest::neverReadObject,
        retained,
        expected);
  }

  /** Sorte portée par une collection de la carte d'un export à une carte. */
  private static Kind inCard(
      String field,
      String what,
      IntFunction<Object> item,
      boolean produced,
      Supplier<Object> trap,
      ToIntFunction<TrelloExportParser.Parsed> retained,
      int expected) {
    return new Kind(
        "cards[]." + field,
        what,
        n -> withCardField(field, many(n, item)),
        MAX - 2,
        produced,
        e -> list(first(e, "cards").get(field)),
        trap,
        retained,
        expected);
  }

  private static Map<String, Object> withLists(int n) {
    Map<String, Object> export = Exports.export("Listes");
    export.put("lists", many(n, i -> obj("id", "l" + i, "name", "L", "pos", i)));
    return export;
  }

  private static Map<String, Object> withCards(int n, IntFunction<Object> item) {
    Map<String, Object> export = Exports.export("Cartes");
    export.put("cards", many(n, item));
    return export;
  }

  /** M4 : {@code {"idList":1e99}}, clé de 101 caractères par carte. */
  private static Map<String, Object> withExponentCards(int n) {
    return obj(
        "name",
        "b",
        "lists",
        arr(obj("id", new BigDecimal("1e99"))),
        "cards",
        many(n, i -> obj("idList", new BigDecimal("1e99"))));
  }

  private static Kind cards(
      String what, IntFunction<Map<String, Object>> build, boolean produced, int expected) {
    return new Kind(
        "cards",
        what,
        build,
        MAX - 1,
        produced,
        e -> array(e, "cards"),
        ExportCollectionBoundsTest::neverReadObject,
        p -> p.command().cards().size(),
        expected);
  }

  private static Kind historyValues(String what, IntFunction<Object> value, Object trapHolder) {
    boolean isList = "list".equals(trapHolder);
    return new Kind(
        "actions[].data{valeurs}",
        what,
        n -> {
          Map<String, Object> export = Exports.oneCard();
          array(export, "actions")
              .add(action("updateCard", obj("old", obj("name", value.apply(n)))));
          return export;
        },
        // liste, carte, activité, puis les valeurs
        MAX - 3,
        true,
        e -> {
          @SuppressWarnings("unchecked")
          Map<String, Object> data = (Map<String, Object>) first(e, "actions").get("data");
          Object name = ((Map<?, ?>) data.get("old")).get("name");
          return isList ? list(name) : list(((Map<?, ?>) name).get("imbriqué"));
        },
        ExportCollectionBoundsTest::neverReadObject,
        p -> {
          Object from = p.command().activities().getFirst().data().get("from");
          return from instanceof List<?> items
              ? items.size()
              : ((List<?>) ((Map<?, ?>) from).get("imbriqué")).size();
        },
        // objet : la clé « imbriqué » compte elle-même pour un élément
        isList ? MAX - 3 : MAX - 4);
  }

  static Stream<Kind> kinds() {
    return Stream.of(
        top(
            "members",
            "rapprochés",
            i -> obj("id", "m" + i, "fullName", "Alice Martin"),
            true,
            p -> p.report().membersMatched().size(),
            1),
        top(
            "members",
            "non rapprochés",
            i -> obj("id", "m" + i, "fullName", "Inconnu"),
            true,
            p -> p.report().membersUnmatched().size(),
            MAX - 2),
        top(
            "labels",
            "étiquettes",
            i -> obj("id", "e" + i, "name", "x", "color", "red"),
            true,
            p -> p.command().labels().size(),
            MAX - 2),
        new Kind(
            "lists",
            "listes",
            ExportCollectionBoundsTest::withLists,
            MAX,
            true,
            e -> array(e, "lists"),
            ExportCollectionBoundsTest::neverReadObject,
            p -> p.command().lists().size(),
            MAX),
        cards("cartes retenues", n -> withCards(n, i -> card("c" + i, i + 1)), true, MAX - 1),
        cards("M4 : idList 1e99", ExportCollectionBoundsTest::withExponentCards, true, MAX - 1),
        cards(
            "cartes sans liste connue",
            n -> withCards(n, i -> obj("idList", "absente", "idShort", i + 1)),
            false,
            0),
        top(
            "checklists",
            "sans élément",
            i -> obj("idCard", CARD_ID, "checkItems", arr()),
            false,
            p -> p.command().cards().getFirst().checklist().size(),
            0),
        top(
            "checklists",
            "d'une carte absente",
            i -> checklist("absente", 1),
            false,
            p -> p.command().cards().getFirst().checklist().size(),
            0),
        new Kind(
            "checklists[].checkItems",
            "éléments de checklist",
            n -> with("checklists", arr(checklist(CARD_ID, n))),
            MAX - 2,
            true,
            e -> list(first(e, "checklists").get("checkItems")),
            ExportCollectionBoundsTest::neverReadObject,
            p -> p.command().cards().getFirst().checklist().size(),
            MAX - 2),
        top(
            "actions",
            "commentaires",
            i -> action("commentCard", obj("text", "bonjour")),
            true,
            p -> p.command().comments().size(),
            MAX - 2),
        top(
            "actions",
            "activités",
            i -> action("createCard", obj("list", obj("name", "L"))),
            true,
            p -> p.command().activities().size(),
            MAX - 2),
        top(
            "actions",
            "sans équivalent",
            i -> action("moveCardToBoard", obj()),
            false,
            p -> p.command().activities().size() + p.command().comments().size(),
            0),
        inCard(
            "attachments",
            "liens",
            i -> obj("url", "x"),
            true,
            ExportCollectionBoundsTest::neverReadObject,
            p -> p.report().attachments(),
            MAX - 2),
        inCard(
            "attachments",
            "fichiers",
            i -> upload("f" + i, 1),
            true,
            ExportCollectionBoundsTest::neverReadObject,
            p -> p.command().files().size(),
            MAX - 2),
        inCard(
            "attachments",
            "sans adresse",
            i -> obj("name", "x"),
            false,
            ExportCollectionBoundsTest::neverReadObject,
            p -> p.report().attachments() + p.command().files().size(),
            0),
        inCard(
            "attachments",
            "malveillantes",
            i -> {
              Map<String, Object> file = upload("f" + i, 1);
              file.put("isMalicious", true);
              return file;
            },
            false,
            ExportCollectionBoundsTest::neverReadObject,
            p -> p.command().files().size(),
            0),
        inCard(
            "idLabels",
            "étiquettes inconnues",
            i -> LABEL_ID,
            false,
            NeverReadId::new,
            p -> p.command().cards().getFirst().labels().size(),
            0),
        inCard(
            "idMembers",
            "membres inconnus",
            i -> MEMBER_ID,
            false,
            NeverReadId::new,
            p -> p.command().cards().getFirst().assigneeIds().size(),
            0),
        historyValues("éléments d'un tableau", n -> many(n, i -> 0), "list"),
        historyValues(
            "éléments d'un tableau dans un objet",
            // « under » : la clé, puis under - 1 éléments
            n -> obj("imbriqué", many(n - 1, i -> 0)),
            "map"));
  }

  static Stream<Kind> producedKinds() {
    return kinds().filter(Kind::produced);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("kinds")
  @DisplayName("SC-IMPORT-039 — M4 : collection juste sous la borne des 200 000 : acceptée")
  void justUnderTheBound(Kind kind) {
    TrelloExportParser.Parsed parsed = parse(kind.build().apply(kind.under()));
    assertThat(kind.retained().applyAsInt(parsed)).isEqualTo(kind.expected());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("producedKinds")
  @DisplayName("SC-IMPORT-039 — M4 : 200 001 éléments au total, chaque sorte comptée : refus")
  void oneElementOver(Kind kind) {
    refused(kind.build().apply(kind.under() + 1));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("kinds")
  @DisplayName(
      "SC-IMPORT-039 — M4 : plus de 200 000 éléments : refus, l'élément après le dépassement n'est jamais lu")
  void refusedWithoutReadingFurther(Kind kind) {
    Map<String, Object> export = kind.build().apply(MAX + 1);
    kind.trapped().apply(export).add(kind.trap().get());
    refused(export);
  }

  // ------------------------------------------------------------------ garde

  /** Objet d'export qui note le chemin de chaque champ demandé, présent ou non. */
  private static final class Recording extends LinkedHashMap<String, Object> {
    @Serial private static final long serialVersionUID = 1L;

    private final String path;
    private final transient Set<String> asked;

    private Recording(String path, Set<String> asked) {
      this.path = path;
      this.asked = asked;
    }

    static Object wrap(Object value, String path, Set<String> asked) {
      if (value instanceof Map<?, ?> map) {
        Recording out = new Recording(path, asked);
        map.forEach((k, v) ->
            out.put(
                (String) k, wrap(v, path.isEmpty() ? String.valueOf(k) : path + "." + k, asked)));
        return out;
      }
      if (value instanceof List<?> items) {
        return items.stream()
            .map(item -> wrap(item, path + "[]", asked))
            .collect(Collectors.toCollection(ArrayList::new));
      }
      return value;
    }

    private void note(@Nullable Object key) {
      asked.add(path.isEmpty() ? String.valueOf(key) : path + "." + key);
    }

    @Override
    public @Nullable Object get(@Nullable Object key) {
      note(key);
      return super.get(key);
    }

    @Override
    public boolean containsKey(@Nullable Object key) {
      note(key);
      return super.containsKey(key);
    }

    @Override
    public @Nullable Object getOrDefault(@Nullable Object key, @Nullable Object fallback) {
      note(key);
      return super.getOrDefault(key, fallback);
    }
  }

  /** Un export qui passe par toutes les branches de l'analyseur. */
  private static Map<String, Object> everything() {
    Map<String, Object> export = Exports.oneCard();
    export.put("prefs", obj("background", "blue"));
    array(export, "members").add(obj("id", MEMBER_ID, "fullName", "Alice Martin"));
    array(export, "labels").add(obj("id", LABEL_ID, "name", "x", "color", "red"));
    Map<String, Object> card = first(export, "cards");
    card.put("idList", LIST_ID);
    card.put("closed", true);
    card.put("due", "2025-01-02T10:00:00.000Z");
    card.put("cover", obj("color", "red"));
    card.put("badges", obj("comments", 1));
    card.put("idLabels", arr(LABEL_ID));
    card.put("idMembers", arr(MEMBER_ID));
    card.put("attachments", arr(obj("url", "x"), upload("f1", 1)));
    array(export, "checklists").add(checklist(CARD_ID, 1));
    List<Object> actions = array(export, "actions");
    actions.add(action("commentCard", obj("text", "bonjour")));
    actions.add(action("createCard", obj("list", obj("name", "L"))));
    actions.add(
        action(
            "updateCard",
            obj(
                "old", obj("name", "a", "due", null, "dueComplete", false, "desc", "d"),
                "listBefore", obj("name", "A"),
                "listAfter", obj("name", "B"))));
    actions.add(action("addMemberToCard", obj("idMember", MEMBER_ID)));
    actions.add(action("addAttachmentToCard", obj("attachment", obj("name", "p"))));
    actions.add(action("addLabelToCard", obj("label", obj("color", "red"))));
    actions.add(action("updateCheckItemStateOnCard", obj("checkItem", obj("state", "complete"))));
    return export;
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — M4 : toute collection lue par l'analyseur a ses cas de borne (garde)")
  @SuppressWarnings("unchecked")
  void everyCollectionIsCovered() {
    Set<String> covered = kinds().map(Kind::collection).collect(Collectors.toSet());
    assertThat(covered).isEqualTo(COLLECTIONS);

    Set<String> asked = new TreeSet<>();
    parse((Map<String, Object>) Recording.wrap(everything(), "", asked));

    assertThat(asked)
        .as(
            "champ inconnu : une collection entre dans COLLECTIONS et dans kinds(), un autre champ"
                + " dans NOT_COLLECTIONS")
        .allMatch(path -> COLLECTIONS.contains(path) || NOT_COLLECTIONS.contains(path));
    assertThat(asked)
        .containsAll(COLLECTIONS.stream().filter(path -> !path.endsWith("{valeurs}")).toList());
  }
}

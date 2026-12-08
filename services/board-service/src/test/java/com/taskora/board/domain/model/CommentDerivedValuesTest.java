package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.taskora.board.adapter.out.html.JsoupCommentHtml;
import com.taskora.board.adapter.out.html.OwaspRichTextSanitizer;
import com.taskora.board.compat.T4MirrorCompatibilityTest;
import com.taskora.board.domain.event.NotificationTexts;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.support.LotBHtmlTrees;
import com.taskora.board.support.LotBRichTextCorpus;
import com.taskora.board.support.T4Oracle;
import com.taskora.board.support.T4Oracle.Context;
import com.taskora.board.support.T4Oracle.Created;
import com.taskora.board.support.T4Oracle.Entry;
import com.taskora.board.support.T4Oracle.UrlCase;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-COMMENT-003, SC-COMMENT-004, SC-COMMENT-021 (et les entrées de SC-COMMENT-002, 005, 007, 012,
 * 013, 015) — valeurs dérivées d'un commentaire calculées par le domaine de board-service,
 * comparées entrée par entrée à l'oracle PHP {@code php-oracle/t4-comments.json} (VRAI code de
 * Symfony : {@code requireString}, {@code RichText::clean}, {@code CommentAttachments::collect},
 * {@code Notifier}, {@code Uploads::keyFromUrl}, expressions du contrôleur recopiées et vérifiées).
 * Aucun attendu écrit de mémoire : texte brut, message, puces, mentions en texte, destinataires,
 * clés, noms, types, tailles et octets de {@code activity.data} sont lus dans l'oracle.
 *
 * <p>Chaîne de board-service jouée pour chaque entrée : {@link CommentContent#of} → {@link
 * RichText#clean} (nettoyeur réel {@link OwaspRichTextSanitizer}) → {@link CommentPlainText#of} sur
 * le contenu stocké PAR BOARD-SERVICE → {@link CommentMentions} → {@link CommentRecipients} →
 * {@link NotificationTexts#cardComment} ; fichiers : {@link JsoupCommentHtml#links} → {@link
 * CommentFiles#found} → {@link CommentFiles#retained} → {@link CommentFiles#unknown} → {@link
 * CommentFiles#toCreate} → {@link PhpJsonEncoder} pour {@code activity.data} (R5).
 *
 * <p>Écarts admis : seulement les entrées de {@link #DIVERGENT_ENTRIES} (ordre de travail T4 §1.6,
 * clés de {@code T4MirrorCompatibilityTest.T4_INTENTIONAL_DIVERGENCES}) ; pour elles, le
 * comportement DÉCIDÉ de board-service est vérifié à la place de celui de Symfony.
 */
class CommentDerivedValuesTest {
  private static final UnaryOperator<String> OWASP = new OwaspRichTextSanitizer();
  private static final JsoupCommentHtml HTML = new JsoupCommentHtml();

  /**
   * Entrées de l'oracle où board-service diverge volontairement : entrée → clé de {@code
   * T4_INTENTIONAL_DIVERGENCES}. Aucune entrée H2-T4 : sur ce corpus, la mention en texte doit
   * suivre {@code mb_stripos} à l'identique (repli de casse simple).
   */
  static final Map<String, String> DIVERGENT_ENTRIES =
      Map.of(
          // clé égale à une clé connue selon la collation (Rapport.pdf) : ignorée (Symfony : 500)
          "fil-026", "CASSE-DE-CLE-T4",
          // deux clés du même commentaire égales selon la collation : seule la première (Symfony :
          // 500)
          "fil-027", "CASSE-DE-CLE-T4",
          // taille au-delà de INT : fichier ignoré (Symfony : 500 sur attachment.size)
          "fil-033", "H1-T4-nom-type-taille");

  static Stream<Entry> entries() {
    return T4Oracle.entries().stream();
  }

  static Stream<Entry> accepted() {
    return T4Oracle.entries().stream().filter(Entry::ok);
  }

  static Stream<Entry> acceptedNotDivergent() {
    return accepted().filter(e -> !DIVERGENT_ENTRIES.containsKey(e.id()));
  }

  static Stream<UrlCase> urls() {
    return T4Oracle.urls().stream();
  }

  // ------------------------------------------------------------------ chaîne de board-service

  /** Résultat de la chaîne de board-service pour une entrée. */
  private record Board(String status, @Nullable String stored) {}

  private static Board run(Entry e) {
    String content;
    try {
      content = CommentContent.of(e.input());
    } catch (ValidationException ex) {
      return new Board("400:" + ex.getMessage(), null);
    }
    String stored = RichText.clean(content, OWASP);
    if (stored == null) {
      return new Board("400:Le commentaire est vide.", null);
    }
    return new Board("ok", stored);
  }

  private static String stored(Entry e) {
    Board b = run(e);
    assertThat(b.status()).as("%s : statut", e).isEqualTo("ok");
    String s = b.stored();
    assertThat(s).isNotNull();
    return s;
  }

  private static List<CommentMentions.Member> members(Context c) {
    List<CommentMentions.Member> out = new ArrayList<>();
    c.members().forEach(m -> out.add(new CommentMentions.Member(new UserId(m.id()), m.name())));
    return out;
  }

  private static List<Integer> ids(List<UserId> users) {
    return users.stream().map(UserId::value).toList();
  }

  private static String truncate255(String s) {
    return s.codePointCount(0, s.length()) <= 255
        ? s
        : s.substring(0, s.offsetByCodePoints(0, 255));
  }

  /** Candidates à l'inspection : 50 premières clés trouvées, hors clés connues (collation). */
  private static List<CommentFiles.Found> candidates(Entry e, String stored) {
    List<CommentFiles.Found> found = CommentFiles.found(HTML.links(stored));
    return CommentFiles.unknown(CommentFiles.retained(found), e.context().knownKeys());
  }

  /** Réponse d'inspection simulée sur la table du stockage du contexte. */
  private static Map<String, Optional<StoredObject>> inspect(Entry e, List<CommentFiles.Found> c) {
    Map<String, Optional<StoredObject>> out = new LinkedHashMap<>();
    for (CommentFiles.Found f : c) {
      T4Oracle.Stored s = e.context().storage().get(f.key());
      out.put(
          f.key(),
          s == null ? Optional.empty() : Optional.of(new StoredObject(s.type(), s.size())));
    }
    return out;
  }

  private static List<String> created(List<CommentFiles.NewFile> files) {
    List<String> out = new ArrayList<>();
    for (CommentFiles.NewFile f : files) {
      out.add(
          f.key()
              + " | "
              + f.name()
              + " | "
              + f.mimeType()
              + " | "
              + f.size()
              + " | "
              + PhpJsonEncoder.encode(Map.of("name", f.name())));
    }
    return out;
  }

  private static List<String> oracleCreated(List<Created> files) {
    List<String> out = new ArrayList<>();
    for (Created f : files) {
      out.add(
          f.key()
              + " | "
              + f.name()
              + " | "
              + f.type()
              + " | "
              + f.size()
              + " | "
              + f.activityData());
    }
    return out;
  }

  // ------------------------------------------------------------------ intégrité de l'oracle

  @Test
  @DisplayName(
      "SC-COMMENT-021 — oracle intègre : script et corpus inchangés depuis la génération, sources de l'image identiques à backend/, une sortie par entrée")
  void oracleIsIntact() {
    JsonNode h = T4Oracle.header();
    assertThat(h.get("oracleSha256").asString())
        .as("t4-oracle.php modifié depuis la génération : relancer t4-generate.sh")
        .isEqualTo(T4Oracle.sha256(T4Oracle.DIR.resolve("t4-oracle.php")));
    assertThat(h.get("corpusSha256").asString())
        .as("t4-corpus.json modifié depuis la génération : relancer t4-generate.sh")
        .isEqualTo(T4Oracle.sha256(T4Oracle.DIR.resolve("t4-corpus.json")));
    assertThat(h.get("sources").size()).isEqualTo(11);
    h.get("sources")
        .properties()
        .forEach(s ->
            assertThat(T4Oracle.sha256(T4Oracle.BACKEND.resolve(Path.of(s.getKey()))))
                .as("backend/%s différent de la source de l'oracle", s.getKey())
                .isEqualTo(s.getValue().asString()));
    assertThat(h.get("htmlSanitizer").asString())
        .as("même nettoyeur que le corpus partagé")
        .isEqualTo(LotBRichTextCorpus.sanitizerVersion());
    List<String> corpusIds = new ArrayList<>();
    T4Oracle.corpus().get("entries").forEach(c -> corpusIds.add(c.get("id").asString()));
    List<String> outputIds = new ArrayList<>();
    T4Oracle.output().get("entries").forEach(c -> outputIds.add(c.get("id").asString()));
    assertThat(outputIds).isEqualTo(corpusIds);
    assertThat(new HashSet<>(corpusIds)).as("identifiants uniques").hasSize(corpusIds.size());
    assertThat(T4Oracle.entries()).hasSizeGreaterThan(140);
    assertThat(T4Oracle.urls()).hasSizeGreaterThanOrEqualTo(40);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-021 — les écarts admis sont exactement les entrées décidées (§1.6) et chacune existe dans l'oracle")
  void divergentEntriesAreTheDecidedOnes() {
    assertThat(DIVERGENT_ENTRIES)
        .containsOnlyKeys("fil-026", "fil-027", "fil-033")
        .containsValues("CASSE-DE-CLE-T4", "H1-T4-nom-type-taille");
    assertThat(T4MirrorCompatibilityTest.T4_INTENTIONAL_DIVERGENCES.keySet())
        .as("chaque écart admis est une divergence décidée (§1.6)")
        .containsAll(DIVERGENT_ENTRIES.values());
    for (String id : DIVERGENT_ENTRIES.keySet()) {
      assertThat(T4Oracle.entry(id).ok()).as(id).isTrue();
    }
  }

  // ------------------------------------------------------------------ statut et contenu stocké

  @ParameterizedTest(name = "{0}")
  @MethodSource("entries")
  @DisplayName(
      "SC-COMMENT-002 — même statut que Symfony (content obligatoire, trim de PHP, U+00A0 non blanc, commentaire vide) sur chaque entrée de l'oracle")
  void sameStatus(Entry e) {
    assertThat(run(e).status()).as("%s", e).isEqualTo(e.status());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("accepted")
  @DisplayName(
      "SC-COMMENT-005 — contenu stocké : même arbre que Symfony (HTML) ou mêmes octets (texte non HTML) ; isHtml identique")
  void sameStoredContent(Entry e) {
    String stored = stored(e);
    String input = e.input();
    assertThat(input).isNotNull();
    assertThat(RichText.isHtml(PhpString.trim(input)))
        .as("%s : isHtml", e)
        .isEqualTo(e.out().get("isHtml").asBoolean());
    String expected = e.text("content");
    boolean html = e.out().get("isHtml").asBoolean();
    if (expected == null) {
      assertThat(stored.codePointCount(0, stored.length()))
          .as("%s : points de code du contenu", e)
          .isEqualTo(e.out().get("contentCodePoints").asInt());
      if (!html) {
        assertThat(T4Oracle.sha256(stored)).as("%s : octets", e).isEqualTo(e.sha("content"));
      }
      return;
    }
    if (html) {
      assertThat(LotBHtmlTrees.firstDifference(expected, stored)).as("%s", e).isNull();
    } else {
      assertThat(stored).as("%s : texte stocké tel quel", e).isEqualTo(expected);
    }
  }

  // ------------------------------------------------------------------ texte brut et message

  @ParameterizedTest(name = "{0}")
  @MethodSource("accepted")
  @DisplayName(
      "SC-COMMENT-021 — texte brut identique à Symfony, calculé sur le contenu stocké par board-service (</p>, <br />, entités, strip_tags, trim)")
  void samePlainText(Entry e) {
    String plain = CommentPlainText.of(stored(e));
    String expected = e.text("plain");
    if (expected == null) {
      assertThat(T4Oracle.sha256(plain)).as("%s", e).isEqualTo(e.sha("plain"));
    } else {
      assertThat(plain).as("%s", e).isEqualTo(expected);
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("accepted")
  @DisplayName(
      "SC-COMMENT-015 — message card_comment identique à Symfony (mb_strimwidth à 80, caractères larges, …)")
  void sameMessage(Entry e) {
    Context c = e.context();
    String plain = CommentPlainText.of(stored(e));
    assertThat(NotificationTexts.cardComment(c.nameOf(c.authorId()), c.cardTitle(), plain))
        .as("%s", e)
        .isEqualTo(e.text("message"));
  }

  // ------------------------------------------------------------------ mentions

  @ParameterizedTest(name = "{0}")
  @MethodSource("accepted")
  @DisplayName(
      "SC-COMMENT-003 — ids des puces de mention identiques à Symfony (deux ordres d'attributs, doublons, 0 retiré, ordre de preg_match_all)")
  void sameChipIds(Entry e) {
    assertThat(CommentMentions.chipIds(stored(e))).as("%s", e).isEqualTo(e.chipIds());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("accepted")
  @DisplayName(
      "SC-COMMENT-003 — mentions en texte @Nom identiques à mb_stripos (préfixes Dan / Dan Martin, non-ASCII, casse, nom vide)")
  void sameTextMentions(Entry e) {
    String plain = CommentPlainText.of(stored(e));
    assertThat(ids(CommentMentions.textMatched(plain, members(e.context()))))
        .as("%s", e)
        .isEqualTo(e.textMatched());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("accepted")
  @DisplayName(
      "SC-COMMENT-003 — membres mentionnés = membres désignés par une puce ou par le texte (non-membres ignorés)")
  void mentionedMembers(Entry e) {
    String stored = stored(e);
    String plain = CommentPlainText.of(stored);
    Set<Integer> expected = new LinkedHashSet<>();
    Set<Long> chips = new HashSet<>(e.chipIds());
    for (T4Oracle.Member m : e.context().members()) {
      if (chips.contains((long) m.id()) || e.textMatched().contains(m.id())) {
        expected.add(m.id());
      }
    }
    assertThat(ids(CommentMentions.mentioned(stored, plain, members(e.context()))))
        .as("%s", e)
        .containsExactlyInAnyOrderElementsOf(expected);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("accepted")
  @DisplayName(
      "SC-COMMENT-015 — destinataires : même ensemble que Notifier (auteur retiré, sans doublon), dans l'ordre du contrat (assignés croissants, créateur, mentionnés croissants)")
  void sameRecipients(Entry e) {
    Context c = e.context();
    String stored = stored(e);
    String plain = CommentPlainText.of(stored);
    List<UserId> mentioned = CommentMentions.mentioned(stored, plain, members(c));
    List<UserId> assignees = c.assigneeIds().stream().sorted().map(UserId::new).toList();
    Integer creatorId = c.creatorId();
    UserId creator = creatorId == null ? null : new UserId(creatorId);
    List<UserId> sortedMentioned =
        mentioned.stream().sorted((a, b) -> Integer.compare(a.value(), b.value())).toList();
    List<Integer> actual =
        ids(CommentRecipients.of(assignees, creator, sortedMentioned, new UserId(c.authorId())));

    assertThat(actual)
        .as("%s : ensemble de Symfony", e)
        .containsExactlyInAnyOrderElementsOf(e.recipients());
    Set<Integer> order = new LinkedHashSet<>();
    order.addAll(c.assigneeIds().stream().sorted().toList());
    if (creatorId != null) {
      order.add(creatorId);
    }
    order.addAll(ids(sortedMentioned));
    order.remove(c.authorId());
    assertThat(actual).as("%s : ordre du contrat", e).containsExactlyElementsOf(order);
    if (e.recipients().isEmpty()) {
      assertThat(e.out().get("push").isNull()).as("%s : aucun push chez Symfony", e).isTrue();
    }
  }

  // ------------------------------------------------------------------ fichiers

  @ParameterizedTest(name = "{0}")
  @MethodSource("accepted")
  @DisplayName(
      "SC-COMMENT-021 — clés trouvées et noms identiques à CommentAttachments (ordre du document, première occurrence, alt ou texte, 📎, trim, 0 et vide → nom de base)")
  void sameFoundFiles(Entry e) {
    List<CommentFiles.Found> found = CommentFiles.found(HTML.links(stored(e)));
    List<String> actual = new ArrayList<>();
    found.forEach(f -> actual.add(f.key() + " | " + truncate255(f.name())));
    List<String> expected = new ArrayList<>();
    e.found().forEach(f -> expected.add(f.key() + " | " + truncate255(f.name())));
    assertThat(actual).as("%s", e).containsExactlyElementsOf(expected);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("acceptedNotDivergent")
  @DisplayName(
      "SC-COMMENT-013 — clés inspectées identiques à Symfony : coupe à 50 AVANT le retrait des clés connues (toutes cartes)")
  void sameInspectedKeys(Entry e) {
    List<String> keys = candidates(e, stored(e)).stream().map(CommentFiles.Found::key).toList();
    assertThat(keys).as("%s", e).containsExactlyElementsOf(e.inspected());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("acceptedNotDivergent")
  @DisplayName(
      "SC-COMMENT-007 — pièces jointes créées identiques à Symfony : clé, nom (255), type (120), taille, octets de activity.data (R5)")
  void sameCreatedFiles(Entry e) {
    List<CommentFiles.Found> c = candidates(e, stored(e));
    assertThat(created(CommentFiles.toCreate(c, inspect(e, c))))
        .as("%s", e)
        .containsExactlyElementsOf(oracleCreated(e.created()));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-013 — fil-002 : 60 clés dont les 10 premières connues → 50 retenues, 40 inspectées et créées (pas 50)")
  void cutBeforeKnownKeys() {
    Entry e = T4Oracle.entry("fil-002");
    assertThat(e.found()).hasSize(60);
    assertThat(e.inspected()).hasSize(40);
    assertThat(e.created()).hasSize(40);
    List<CommentFiles.Found> found = CommentFiles.found(HTML.links(stored(e)));
    assertThat(CommentFiles.retained(found)).hasSize(CommentFiles.MAX_FILES);
    assertThat(candidates(e, stored(e))).hasSize(40);
  }

  @Test
  @DisplayName(
      "CASSE-DE-CLE-T4 — fil-026 : clé égale à une clé connue selon la collation (rapport.pdf / Rapport.pdf) → connue, ni inspectée ni créée (Symfony : 500)")
  void keyKnownUpToCase() {
    Entry e = T4Oracle.entry("fil-026");
    assertThat(e.created()).as("Symfony crée (puis 500 sur l'index unique)").hasSize(1);
    assertThat(candidates(e, stored(e))).isEmpty();
  }

  @Test
  @DisplayName(
      "CASSE-DE-CLE-T4 — fil-027 : deux clés du même commentaire égales selon la collation → seule la première est inspectée et créée (Symfony : 500)")
  void twoKeysEqualUpToCase() {
    Entry e = T4Oracle.entry("fil-027");
    assertThat(e.created()).as("Symfony crée les deux (puis 500)").hasSize(2);
    List<CommentFiles.Found> c = candidates(e, stored(e));
    assertThat(c.stream().map(CommentFiles.Found::key).toList())
        .containsExactly(e.found().getFirst().key());
    assertThat(created(CommentFiles.toCreate(c, inspect(e, c))))
        .containsExactly(oracleCreated(e.created()).getFirst());
  }

  @Test
  @DisplayName(
      "H1-T4 — fil-033 : type de plus de 120 points de code tronqué comme Symfony ; taille au-delà de 2 147 483 647 → fichier ignoré (Symfony : 500)")
  void typeTruncatedSizeBeyondIntIgnored() {
    Entry e = T4Oracle.entry("fil-033");
    assertThat(e.created()).hasSize(2);
    assertThat(e.created().get(1).size()).isGreaterThan(Integer.MAX_VALUE);
    List<CommentFiles.Found> c = candidates(e, stored(e));
    assertThat(c).hasSize(2);
    assertThat(created(CommentFiles.toCreate(c, inspect(e, c))))
        .containsExactly(oracleCreated(e.created()).getFirst());
    assertThat(
            e.created().getFirst().type().codePointCount(0, e.created().getFirst().type().length()))
        .isEqualTo(CommentFiles.MIME_MAX);
  }

  @Test
  @DisplayName(
      "H1-T4 — fil-015 : alt de 300 points de code → nom tronqué à 255, comme l'entité Attachment de Symfony (mb_substr)")
  void longNameTruncatedTo255() {
    Entry e = T4Oracle.entry("fil-015");
    String name = e.created().getFirst().name();
    assertThat(name.codePointCount(0, name.length())).isEqualTo(CommentFiles.NAME_MAX);
    List<CommentFiles.Found> c = candidates(e, stored(e));
    List<CommentFiles.NewFile> files = CommentFiles.toCreate(c, inspect(e, c));
    assertThat(files).singleElement().extracting(CommentFiles.NewFile::name).isEqualTo(name);
  }

  // ------------------------------------------------------------------ clés de téléversement

  @ParameterizedTest(name = "{0}")
  @MethodSource("urls")
  @DisplayName(
      "SC-COMMENT-021 — clé de l'URL identique à Uploads::keyFromUrl (tout hôte, requête et fragment ignorés, $ de PCRE, contrôles → _)")
  void sameKeyFromUrl(UrlCase u) {
    assertThat(UploadKey.fromUrl(u.url())).as("%s", u).isEqualTo(Optional.ofNullable(u.key()));
  }

  // ------------------------------------------------------------------ règles unitaires

  @Test
  @DisplayName(
      "SC-COMMENT-018 — content non chaîne → 400 Le champ \"content\" doit être une chaîne de caractères. (E22)")
  void contentNotAString() {
    for (Object raw : new Object[] {12, true, 1.5, List.of("x"), Map.of("a", 1)}) {
      Throwable t = catchThrowable(() -> CommentContent.of(raw));
      assertThat(t)
          .as("%s", raw)
          .isInstanceOf(ValidationException.class)
          .hasMessage("Le champ \"content\" doit être une chaîne de caractères.");
    }
  }

  @Test
  @DisplayName(
      "SC-COMMENT-012 — 150 000 points de code (emoji compris) → tronqué à 100 000 points de code, jamais au milieu d'un emoji")
  void truncatedTo100000CodePoints() {
    String input = "😀".repeat(150_000);
    String out = CommentContent.of(input);
    assertThat(out.codePointCount(0, out.length())).isEqualTo(CommentContent.MAX_CODE_POINTS);
    assertThat(out).isEqualTo("😀".repeat(100_000));
  }

  @Test
  @DisplayName(
      "CASSE-DE-CLE-T4 — sameKey suit utf8mb4_unicode_ci : casse et espaces finaux ignorés, autres différences significatives")
  void sameKeyFollowsCollation() {
    assertThat(CommentFiles.sameKey("2026/12/a/Rapport.pdf", "2026/12/a/rapport.pdf")).isTrue();
    assertThat(CommentFiles.sameKey("2026/12/a/R.pdf", "2026/12/a/R.pdf ")).isTrue();
    assertThat(CommentFiles.sameKey("2026/12/a/R.pdf", "2026/12/a/R.pdg")).isFalse();
    assertThat(CommentFiles.sameKey("2026/12/a/R.pdf", "2026/12/a/R_pdf")).isFalse();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-015 — plus de 500 destinataires → messages successifs de 500 au plus, dans l'ordre")
  void recipientsBatchedBy500() {
    List<UserId> many = new ArrayList<>();
    for (int i = 1; i <= 1201; i++) {
      many.add(new UserId(i));
    }
    List<List<UserId>> batches = CommentRecipients.batches(many);
    assertThat(batches).hasSize(3);
    assertThat(batches.getFirst()).hasSize(500).startsWith(new UserId(1));
    assertThat(batches.get(1)).hasSize(500).startsWith(new UserId(501));
    assertThat(batches.get(2)).hasSize(201).startsWith(new UserId(1001)).endsWith(new UserId(1201));
    assertThat(CommentRecipients.batches(List.of())).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-015 — créateur nul ignoré ; auteur seul destinataire possible → aucun destinataire")
  void creatorNullAndAuthorOnly() {
    UserId author = new UserId(1);
    assertThat(CommentRecipients.of(List.of(), null, List.of(), author)).isEmpty();
    assertThat(CommentRecipients.of(List.of(author), author, List.of(author), author)).isEmpty();
    assertThat(
            CommentRecipients.of(
                List.of(new UserId(3), new UserId(4)),
                new UserId(3),
                List.of(new UserId(2), new UserId(4)),
                author))
        .containsExactly(new UserId(3), new UserId(4), new UserId(2));
  }
}

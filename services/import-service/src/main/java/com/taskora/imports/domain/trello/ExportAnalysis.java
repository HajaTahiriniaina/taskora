package com.taskora.imports.domain.trello;

import com.taskora.imports.domain.model.ImportReport;
import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Une analyse, dans l'ordre de {@code TrelloImporter::import} ; à usage unique. */
final class ExportAnalysis {
  private static final String NAME = "name";
  private static final String POS = "pos";
  private static final String DATE = "date";
  private static final String COVER = "cover";
  private static final String FULL_NAME = "fullName";
  private static final String UNKNOWN_MEMBER = "Membre Trello";
  private static final int MAX_EXTERNAL_NAME = 120;
  private static final int MAX_TEXT_BYTES = 4 * 1024 * 1024;
  private static final int MAX_TRELLO_ID = 24;
  private static final int MEMOIZED_LENGTH = 1024;

  /** Longueur d'un nom de champ que board-service relit, en octets UTF-8. */
  private static final int MAX_KEY_BYTES = 50_000;

  /** {@code json_valid} de MariaDB refuse le 32e niveau (ID5). */
  private static final int MAX_JSON_DEPTH = 31;

  private static final Pattern SHORT_LINK = Pattern.compile("[A-Za-z0-9]{8}");

  private final Map<String, @Nullable Object> data;
  private final long ownerId;
  private final ZoneId zone;
  private final Instant now;

  private final Map<String, KnownUser> members = new LinkedHashMap<>();
  private final Map<String, String> memberNames = new HashMap<>();
  private final Set<Long> memberIds = new LinkedHashSet<>();
  private final List<String> unmatched = new ArrayList<>();
  private final List<TrelloImportCommand.Label> labels = new ArrayList<>();
  private final Map<String, Integer> labelIndex = new HashMap<>();
  private final List<TrelloImportCommand.ListItem> lists = new ArrayList<>();
  private final Map<String, Integer> listIndex = new HashMap<>();
  private final List<TrelloImportCommand.Card> cards = new ArrayList<>();
  private final Map<String, Integer> cardIndex = new HashMap<>();
  private final List<TrelloImportCommand.Comment> comments = new ArrayList<>();
  private final List<TrelloImportCommand.Activity> activities = new ArrayList<>();
  private final List<TrelloImportCommand.File> files = new ArrayList<>();
  private final Map<String, List<Map<String, @Nullable Object>>> checklists = new HashMap<>();
  private final Map<String, List<TrelloImportCommand.ChecklistItem>> preparedChecklists =
      new HashMap<>();
  private int assignments;
  private int linkAttachments;
  private int malicious;
  private long filesBytes;
  private int archivedCards;
  private long expectedComments;
  private int elements;
  private final Set<String> fileIds = new HashSet<>();
  private long activityBytes;

  /** Longs textes déjà mesurés : un nom de membre est repris par toutes ses activités. */
  private final Map<String, Long> textSizes = new IdentityHashMap<>();

  ExportAnalysis(Map<String, @Nullable Object> data, long ownerId, ZoneId zone, Instant now) {
    this.data = data;
    this.ownerId = ownerId;
    this.zone = zone;
    this.now = now;
  }

  TrelloExportParser.Parsed run(List<KnownUser> known) {
    final TrelloImportCommand.Board board = board();
    matchMembers(known);
    readLabels();
    final int archivedLists = readLists();
    final CardNumbering numbering = readCards();
    readComments();
    readHistory();
    final int commentsInTrello = intRange(expectedComments);
    int nextFree = numbering.highest();
    // nextCardNumber déborderait l'INT (ID5).
    if (nextFree == Integer.MAX_VALUE) {
      throw ImportValidationException.notAnExport();
    }
    TrelloImportCommand command =
        new TrelloImportCommand(
            1,
            ownerId,
            board,
            List.copyOf(memberIds),
            labels,
            lists,
            cards,
            comments,
            activities,
            files,
            nextFree);
    ImportReport report =
        new ImportReport(
            listIndex.size(),
            cardIndex.size(),
            labelIndex.size(),
            comments.size(),
            activities.size(),
            commentsInTrello,
            linkAttachments,
            files.size(),
            filesBytes,
            malicious,
            0,
            assignments,
            archivedLists,
            0,
            archivedCards,
            ExportNode.array(data.get("cards")).size() - cardIndex.size(),
            members.values().stream().map(KnownUser::name).distinct().toList(),
            List.copyOf(unmatched),
            nextFree + 1);
    return new TrelloExportParser.Parsed(command, report);
  }

  private TrelloImportCommand.Board board() {
    String title = PhpString.trim(PhpString.of(data.get(NAME)));
    String description = PhpString.trim(PhpString.of(data.get("desc")));
    Object background = ExportNode.object(data.get("prefs")).get("background");
    return new TrelloImportCommand.Board(
        PhpString.prefix(PhpString.truthy(title) ? title : "Import Trello", 160),
        PhpString.truthy(description) ? bounded(description) : null,
        TrelloColors.backgrounds().getOrDefault(PhpString.of(background), "midnight"));
  }

  /** Rapprochement par nom (IF11) : l'importateur, puis les autres par id, le dernier gagne. */
  private void matchMembers(List<KnownUser> known) {
    Map<String, KnownUser> byName = new HashMap<>();
    known.stream()
        .filter(u -> u.id() == ownerId)
        .findFirst()
        .ifPresent(u -> byName.put(TrelloNameNormalizer.normalize(u.name()), u));
    known.stream()
        .sorted(Comparator.comparingLong(KnownUser::id))
        .forEach(u -> byName.put(TrelloNameNormalizer.normalize(u.name()), u));
    for (Map<String, @Nullable Object> member : ExportNode.objects(data.get("members"))) {
      // Rapproché ou non : compté avant d'être retenu.
      count(1);
      String id = ExportNode.key(member.get("id"));
      Object fullName = member.get(FULL_NAME);
      Object username = member.get("username");
      Object display = fullName != null ? fullName : username;
      KnownUser user = byName.get(TrelloNameNormalizer.normalize(ExportNode.text(fullName, "")));
      if (user != null) {
        members.put(id, user);
        if (user.id() != ownerId) {
          memberIds.add(user.id());
        }
      } else {
        unmatched.add(ExportNode.text(display, "?"));
      }
      memberNames.put(id, ExportNode.text(display, UNKNOWN_MEMBER));
    }
  }

  private void readLabels() {
    for (Map<String, @Nullable Object> label : ExportNode.objects(data.get("labels"))) {
      count(1);
      labelIndex.put(ExportNode.key(label.get("id")), labels.size());
      labels.add(
          new TrelloImportCommand.Label(
              PhpString.prefix(PhpString.of(label.get(NAME)), 60),
              TrelloColors.colors().getOrDefault(PhpString.of(label.get("color")), "#94a3b8")));
    }
  }

  /** Toutes les listes, dans l'ordre de Trello ; rend le nombre de listes fermées. */
  private int readLists() {
    List<Map<String, @Nullable Object>> sorted =
        new ArrayList<>(ExportNode.objects(data.get("lists")));
    // Vérifié même sans comparaison : un tri d'un seul élément ne lit pas « pos » (ID6).
    sorted.forEach(l -> ExportNode.position(l.get(POS)));
    sorted.sort(Comparator.comparing(l -> ExportNode.position(l.get(POS))));
    int archived = 0;
    for (Map<String, @Nullable Object> list : sorted) {
      boolean closed = !PhpString.empty(list.get("closed"));
      if (closed) {
        archived++;
      }
      String title = PhpString.prefix(PhpString.of(list.get(NAME)), 160);
      count(1);
      listIndex.put(ExportNode.key(list.get("id")), lists.size());
      lists.add(
          new TrelloImportCommand.ListItem(
              PhpString.truthy(title) ? title : "Liste",
              lists.size(),
              closed ? TrelloDates.wall(now, zone) : null));
    }
    return archived;
  }

  private CardNumbering readCards() {
    List<Map<String, @Nullable Object>> all = ExportNode.objects(data.get("cards"));
    int highest = 0;
    for (Map<String, @Nullable Object> card : all) {
      highest = Math.max(highest, ExportNode.cardNumber(card.get("idShort")));
    }
    for (Map<String, @Nullable Object> list : ExportNode.objects(data.get("checklists"))) {
      String idCard = ExportNode.key(list.get("idCard"));
      // Non indexée sans élément : des cartes de même id la reparcourraient sans rien compter.
      Object items = list.get("checkItems");
      if (!withoutItems(items)) {
        // Les éléments d'une checklist indexée sont bornés, même si sa carte est absente.
        if (items instanceof List<?>) {
          ExportNode.array(items);
        }
        checklists.computeIfAbsent(idCard, k -> new ArrayList<>()).add(list);
      }
    }
    // Clés calculées une fois par carte : un idList numérique est coûteux à convertir.
    List<Placed> kept = new ArrayList<>();
    for (Map<String, @Nullable Object> card : all) {
      String idList = ExportNode.key(card.get("idList"));
      Integer list = listIndex.get(idList);
      if (list != null) {
        kept.add(new Placed(card, idList, list, ExportNode.position(card.get(POS))));
      }
    }
    kept.sort(Comparator.comparing(Placed::idList).thenComparing(Placed::pos));
    CardNumbering numbering = new CardNumbering(highest);
    Map<Integer, Integer> positions = new HashMap<>();
    for (Placed placed : kept) {
      readCard(placed.source(), placed.list(), numbering, positions);
    }
    return numbering;
  }

  /** Carte retenue : clé et index de sa liste, position dans l'export. */
  private record Placed(
      Map<String, @Nullable Object> source, String idList, int list, BigDecimal pos) {}

  private void readCard(
      Map<String, @Nullable Object> source,
      int list,
      CardNumbering numbering,
      Map<Integer, Integer> positions) {
    final String id = ExportNode.key(source.get("id"));
    boolean closed = !PhpString.empty(source.get("closed"));
    int position = -1;
    if (!closed) {
      position = positions.getOrDefault(list, 0);
      positions.put(list, position + 1);
    }
    count(1);
    int idShort = ExportNode.cardNumber(source.get("idShort"));
    if (idShort < 0) {
      throw ImportValidationException.notAnExport();
    }
    final int number = numbering.assign(idShort);
    final String title = PhpString.prefix(PhpString.of(source.get(NAME)), 255);
    String archivedAt = null;
    if (closed) {
      archivedAt = dateOrNow(source.get("dateLastActivity"));
      archivedCards++;
    }
    Map<String, @Nullable Object> cover = ExportNode.object(source.get(COVER));
    List<Map<String, @Nullable Object>> uploads = new ArrayList<>();
    final String description = description(source, uploads);
    Object due = source.get("due");
    String dueDate = null;
    if (!PhpString.empty(due)) {
      if (!(due instanceof String text)) {
        throw ImportValidationException.notAnExport();
      }
      dueDate = TrelloDates.wallTime(text, zone);
    }
    Object color = cover.get("color");
    Object shortLink = source.get("shortLink");
    cardIndex.put(id, cards.size());
    for (Map<String, @Nullable Object> upload : uploads) {
      readFile(upload, cards.size(), cover.get("idAttachment"));
    }
    String link = PhpString.of(shortLink);
    cards.add(
        new TrelloImportCommand.Card(
            list,
            PhpString.truthy(title) ? title : "Sans titre",
            position,
            number,
            TrelloDates.dateFromId(id, zone, now),
            archivedAt,
            description,
            dueDate,
            !PhpString.empty(source.get("dueComplete")),
            PhpString.empty(color) ? null : TrelloColors.colors().get(PhpString.of(color)),
            cardLabels(source),
            cardAssignees(source),
            checklist(id),
            SHORT_LINK.matcher(link).matches() ? link : null));
    expectedComments +=
        intRange(ExportNode.integer(ExportNode.object(source.get("badges")).get("comments")));
  }

  /** Vide ou absent ; un type inattendu reste indexé, pour être refusé à la lecture. */
  private static boolean withoutItems(@Nullable Object items) {
    return items == null
        || items instanceof List<?> list && list.isEmpty()
        || items instanceof Map<?, ?> map && map.isEmpty();
  }

  /** Un compteur du rapport tient dans un {@code INT} (ID5). */
  private static int intRange(long value) {
    if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
      throw ImportValidationException.notAnExport();
    }
    return (int) value;
  }

  /**
   * Mesure la donnée d'une activité telle qu'envoyée à board (JSON compact en UTF-8) : au plus 4
   * Mio (ID5). Les clés de premier niveau, fixées par {@link TrelloHistoryMapper}, ne sont pas
   * comptées parmi les éléments.
   */
  private void activityData(Map<String, @Nullable Object> data) {
    activityBytes = 0;
    punctuation(data.size());
    data.forEach((key, value) -> {
      key(key);
      historyValue(value, MAX_JSON_DEPTH - 1);
    });
  }

  /**
   * Contrôle et mesure une valeur de donnée d'historique avant sa recopie dans la commande : au
   * plus {@code levels} objets ou tableaux imbriqués, chaque clé et chaque élément comptés
   * (board-service applique la même borne), clés d'au plus {@code MAX_KEY_BYTES} octets, nombres
   * que board sait relire ({@code long}, {@code double} fini).
   */
  private void historyValue(@Nullable Object value, int levels) {
    Collection<?> children;
    if (value instanceof Map<?, ?> map) {
      children = map.values();
    } else if (value instanceof List<?> list) {
      children = list;
    } else if (value instanceof BigInteger integer && integer.bitLength() >= Long.SIZE
        || value instanceof BigDecimal decimal && !Double.isFinite(decimal.doubleValue())) {
      throw ImportValidationException.notAnExport();
    } else if (value instanceof String text) {
      string(text);
      return;
    } else {
      // null, booléen ou nombre : écrit tel quel.
      weigh(String.valueOf(value).length());
      return;
    }
    if (levels == 0) {
      throw ImportValidationException.notAnExport();
    }
    count(children.size());
    punctuation(children.size());
    if (value instanceof Map<?, ?> map) {
      for (Object name : map.keySet()) {
        String key = String.valueOf(name);
        if (exceeds(key, MAX_KEY_BYTES)) {
          throw ImportValidationException.notAnExport();
        }
        key(key);
      }
    }
    for (Object child : children) {
      historyValue(child, levels - 1);
    }
  }

  /** Accolades ou crochets, et les virgules entre {@code size} éléments. */
  private void punctuation(int size) {
    weigh(2L + Math.max(0, size - 1));
  }

  /** Une clé et ses deux-points. */
  private void key(String key) {
    string(key);
    weigh(1);
  }

  /** Un texte entre guillemets, échappements compris. */
  private void string(String text) {
    weigh(
        2
            + (text.length() > MEMOIZED_LENGTH
                ? textSizes.computeIfAbsent(text, t -> utf8Length(t, true))
                : utf8Length(text, true)));
  }

  private void weigh(long bytes) {
    activityBytes += bytes;
    if (activityBytes > MAX_TEXT_BYTES) {
      throw ImportValidationException.notAnExport();
    }
  }

  /** Description et liens ; les fichiers déposés sur Trello sont rendus dans {@code uploads}. */
  private @Nullable String description(
      Map<String, @Nullable Object> card, List<Map<String, @Nullable Object>> uploads) {
    String description = PhpString.trim(PhpString.of(card.get("desc")));
    String heading = (PhpString.truthy(description) ? "\n\n---\n" : "") + "Liens (Trello) :\n";
    // Jamais plus de 4 Mio : chaque ligne est mesurée avant d'être ajoutée.
    StringBuilder links = new StringBuilder();
    long bytes = 0;
    for (Map<String, @Nullable Object> attachment : ExportNode.objects(card.get("attachments"))) {
      Object url = attachment.get("url");
      if (PhpString.empty(url)) {
        continue;
      }
      String address = PhpString.of(url);
      if (!PhpString.empty(attachment.get("isUpload")) && TrelloFileUrl.isTrelloFileUrl(address)) {
        if (PhpString.empty(attachment.get("isMalicious"))) {
          uploads.add(attachment);
        } else {
          malicious++;
        }
        continue;
      }
      count(1);
      String name = ExportNode.text(attachment.get(NAME), "Lien");
      String before = links.isEmpty() ? heading : "\n";
      if (links.isEmpty()) {
        bytes = utf8Length(description);
      }
      bytes += utf8Length(before) + utf8Length(name) + utf8Length(address) + "- []()".length();
      if (bytes > MAX_TEXT_BYTES) {
        throw ImportValidationException.notAnExport();
      }
      links.append(before).append("- [").append(name).append("](").append(address).append(')');
      linkAttachments++;
    }
    if (!links.isEmpty()) {
      description = description.concat(links.toString());
    }
    return PhpString.truthy(description) ? bounded(description) : null;
  }

  private void readFile(
      Map<String, @Nullable Object> upload, int card, @Nullable Object coverAttachment) {
    Object name = upload.get(NAME) != null ? upload.get(NAME) : upload.get("fileName");
    String shortened = PhpString.prefix(ExportNode.text(name, "fichier"), 255);
    long bytes = ExportNode.integer(upload.get("bytes"));
    String trelloId = PhpString.of(upload.get("id"));
    if (bytes < Integer.MIN_VALUE
        || bytes > Integer.MAX_VALUE
        || trelloId.isEmpty()
        || trelloId.codePointCount(0, trelloId.length()) > MAX_TRELLO_ID
        || !fileIds.add(trelloId)) {
      throw ImportValidationException.notAnExport();
    }
    count(1);
    KnownUser uploader = members.get(ExportNode.key(upload.get("idMember")));
    files.add(
        new TrelloImportCommand.File(
            card,
            trelloId,
            PhpString.prefix(PhpString.of(upload.get("url")), 1000),
            PhpString.truthy(shortened) ? shortened : "fichier",
            bytes,
            dateOrNow(upload.get(DATE)),
            uploader == null ? null : uploader.id(),
            Objects.equals(coverAttachment, upload.get("id"))));
    filesBytes += bytes;
  }

  private List<Integer> cardLabels(Map<String, @Nullable Object> card) {
    Set<Integer> out = new LinkedHashSet<>();
    for (Object id : ExportNode.array(card.get("idLabels"))) {
      Integer index = labelIndex.get(ExportNode.key(id));
      if (index != null && !out.contains(index)) {
        count(1);
        out.add(index);
      }
    }
    return List.copyOf(out);
  }

  private List<Long> cardAssignees(Map<String, @Nullable Object> card) {
    Set<Long> out = new LinkedHashSet<>();
    for (Object id : ExportNode.array(card.get("idMembers"))) {
      KnownUser user = members.get(ExportNode.key(id));
      if (user != null && !out.contains(user.id())) {
        count(1);
        out.add(user.id());
      }
    }
    assignments += out.size();
    return List.copyOf(out);
  }

  /** Préparée une fois par identifiant : des cartes de même id la partagent. */
  private List<TrelloImportCommand.ChecklistItem> checklist(String cardId) {
    List<TrelloImportCommand.ChecklistItem> prepared = preparedChecklists.get(cardId);
    if (prepared != null) {
      // Chaque carte compte ses éléments.
      count(prepared.size());
      return prepared;
    }
    List<TrelloImportCommand.ChecklistItem> out = new ArrayList<>();
    for (Map<String, @Nullable Object> list : checklists.getOrDefault(cardId, List.of())) {
      // Compté avant toute copie (I-ADR-11).
      count(ExportNode.array(list.get("checkItems")).size());
      List<Map<String, @Nullable Object>> items =
          new ArrayList<>(ExportNode.objects(list.get("checkItems")));
      items.forEach(i -> ExportNode.position(i.get(POS)));
      items.sort(Comparator.comparing(i -> ExportNode.position(i.get(POS))));
      for (Map<String, @Nullable Object> item : items) {
        out.add(
            new TrelloImportCommand.ChecklistItem(
                PhpString.prefix(PhpString.of(item.get(NAME)), 255),
                "complete".equals(item.get("state"))));
      }
    }
    preparedChecklists.put(cardId, out);
    return out;
  }

  private void readComments() {
    for (Map<String, @Nullable Object> action : ExportNode.objects(data.get("actions"))) {
      Integer card = cardOf(action);
      if (card == null || !"commentCard".equals(action.get("type"))) {
        continue;
      }
      KnownUser user = members.get(ExportNode.key(action.get("idMemberCreator")));
      count(1);
      comments.add(
          new TrelloImportCommand.Comment(
              card,
              user == null ? ownerId : user.id(),
              user == null ? externalName(action) : null,
              bounded(PhpString.of(ExportNode.object(action.get("data")).get("text"))),
              dateOrNow(action.get(DATE))));
    }
  }

  private void readHistory() {
    for (Map<String, @Nullable Object> action : ExportNode.objects(data.get("actions"))) {
      Integer card = cardOf(action);
      if (card == null) {
        continue;
      }
      KnownUser user = members.get(ExportNode.key(action.get("idMemberCreator")));
      for (TrelloHistoryMapper.Entry entry :
          TrelloHistoryMapper.historyEntries(action, memberNames)) {
        count(1);
        activityData(entry.data());
        activities.add(
            new TrelloImportCommand.Activity(
                card,
                user == null ? null : user.id(),
                entry.type(),
                entry.data(),
                dateOrNow(action.get(DATE)),
                user == null ? externalName(action) : null));
      }
    }
  }

  /** Compte les éléments produits, avant de les ajouter. */
  private void count(int added) {
    if (added > ExportNode.MAX_ELEMENTS - elements) {
      throw ImportValidationException.notAnExport();
    }
    elements += added;
  }

  /** Au plus 4 Mio d'UTF-8 par description ou commentaire (ID5). */
  private static String bounded(String text) {
    if (exceeds(text, MAX_TEXT_BYTES)) {
      throw ImportValidationException.notAnExport();
    }
    return text;
  }

  private static boolean exceeds(String text, int maxBytes) {
    // Trois octets au plus par unité UTF-16 : les textes courts ne sont pas parcourus.
    return text.length() > maxBytes / 3
        && (text.length() > maxBytes || utf8Length(text) > maxBytes);
  }

  private static long utf8Length(String text) {
    return utf8Length(text, false);
  }

  /**
   * Octets UTF-8, sans encoder, bruts ou échappés comme dans une chaîne JSON envoyée à board ; les
   * demi-codets vont par paires (refusés isolés au décodage). S'arrête une fois les 4 Mio franchis.
   */
  private static long utf8Length(String text, boolean json) {
    long bytes = 0;
    for (int i = 0; i < text.length() && bytes <= MAX_TEXT_BYTES; i++) {
      char c = text.charAt(i);
      if (json && (c < 0x20 || c == '"' || c == '\\')) {
        // \b \t \n \f \r \" \\ sur deux octets, les autres contrôles sur six.
        bytes += c >= 0x20 || "\b\t\n\f\r".indexOf(c) >= 0 ? 2 : 6;
      } else if (c < 0x80) {
        bytes += 1;
      } else if (c < 0x800 || Character.isSurrogate(c)) {
        bytes += 2;
      } else {
        bytes += 3;
      }
    }
    return bytes;
  }

  private @Nullable Integer cardOf(Map<String, @Nullable Object> action) {
    Map<String, @Nullable Object> payload = ExportNode.object(action.get("data"));
    return cardIndex.get(ExportNode.key(ExportNode.object(payload.get("card")).get("id")));
  }

  private @Nullable String externalName(Map<String, @Nullable Object> action) {
    Object name = ExportNode.object(action.get("memberCreator")).get(FULL_NAME);
    if (name == null) {
      name = memberNames.get(ExportNode.key(action.get("idMemberCreator")));
    }
    String text = ExportNode.text(name, UNKNOWN_MEMBER);
    return PhpString.truthy(text) ? PhpString.prefix(text, MAX_EXTERNAL_NAME) : null;
  }

  /** {@code new DateTimeImmutable($value ?? 'now')} ; une chaîne vide vaut « maintenant ». */
  private String dateOrNow(@Nullable Object value) {
    if (value == null || "".equals(value)) {
      return TrelloDates.wall(now, zone);
    }
    if (value instanceof String text) {
      return TrelloDates.wallTime(text, zone);
    }
    throw ImportValidationException.notAnExport();
  }
}

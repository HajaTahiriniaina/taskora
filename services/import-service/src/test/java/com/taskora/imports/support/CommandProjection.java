package com.taskora.imports.support;

import static com.taskora.imports.support.Fixtures.NOW;
import static com.taskora.imports.support.Fixtures.PARIS;

import com.taskora.imports.domain.model.ImportReport;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.domain.trello.CardLinkRewriter;
import com.taskora.imports.domain.trello.TrelloExportParser;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Ce que ferait board-service d'une commande, rendu dans la forme de la projection de l'oracle PHP
 * (php-oracle/t0-oracle.php) : valeurs écrites, liens internes réécrits (identifiants de carte
 * fictifs {@code 1 000 000 + numéro}, reformulés en {@code @C<numéro>}), « maintenant » en {@code
 * <now>}, booléens en 0 ou 1, entiers en {@code Long}.
 */
public final class CommandProjection {
  private static final long BOARD = 9_000_000L;
  private static final long CARD_BASE = 1_000_000L;
  private static final DateTimeFormatter WALL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
  private static final Pattern REWRITTEN = Pattern.compile("/boards/" + BOARD + "\\?card=(\\d+)");

  private CommandProjection() {}

  private static String nowWall() {
    return LocalDateTime.ofInstant(NOW, PARIS).format(WALL);
  }

  private static String wall(String s) {
    return nowWall().equals(s) ? "<now>" : s;
  }

  private static long bit(boolean b) {
    return b ? 1L : 0L;
  }

  private static Map<String, Object> map(Object... kv) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      m.put((String) kv[i], kv[i + 1]);
    }
    return m;
  }

  private static String oracleForm(String text) {
    return text == null
        ? null
        : REWRITTEN
            .matcher(text)
            .replaceAll(r -> "/boards/@B?card=@C" + (Long.parseLong(r.group(1)) - CARD_BASE));
  }

  /** Projection de la commande d'un analyseur, dans l'ordre et les noms de l'oracle. */
  public static Map<String, Object> project(TrelloExportParser.Parsed parsed) {
    TrelloImportCommand c = parsed.command();
    Map<String, Long> idByShortLink = new HashMap<>();
    for (TrelloImportCommand.Card card : c.cards()) {
      if (card.shortLink() != null && !card.shortLink().isEmpty()) {
        idByShortLink.put(card.shortLink(), CARD_BASE + card.number());
      }
    }
    int[] links = {0};
    java.util.function.Function<String, String> rewrite =
        text -> {
          CardLinkRewriter.Result r = CardLinkRewriter.rewrite(text, BOARD, idByShortLink::get);
          links[0] += r.count();
          return oracleForm(r.text());
        };

    Map<String, Object> out = new LinkedHashMap<>();
    out.put(
        "board",
        map(
            "title", c.board().title(),
            "description", c.board().description(),
            "background", c.board().background(),
            "card_seq", (long) c.cardSeq(),
            "owner_id", c.ownerId()));
    List<Object> members = new ArrayList<>();
    members.add(c.ownerId());
    members.addAll(c.memberIds());
    out.put("members", members);
    out.put(
        "labels",
        c.labels().stream().map(l -> (Object) map("name", l.name(), "color", l.color())).toList());
    out.put(
        "lists",
        c.lists().stream()
            .map(l ->
                (Object)
                    map(
                        "title",
                        l.title(),
                        "position",
                        (long) l.position(),
                        "archived_at",
                        wall(l.archivedAt())))
            .toList());

    List<Object> cards = new ArrayList<>();
    List<Object> checklist = new ArrayList<>();
    for (TrelloImportCommand.Card card : c.cards()) {
      List<Long> labels = new ArrayList<>(card.labels().stream().map(Integer::longValue).toList());
      Collections.sort(labels);
      List<Long> assignees = new ArrayList<>(card.assigneeIds());
      Collections.sort(assignees);
      cards.add(
          map(
              "number", (long) card.number(),
              "title", card.title(),
              "description", rewrite.apply(card.description()),
              "position", (long) card.position(),
              "due_date", wall(card.dueDate()),
              "completed", bit(card.completed()),
              "archived_at", wall(card.archivedAt()),
              "cover", card.cover(),
              "created_at", wall(card.createdAt()),
              "list", (long) card.list(),
              "labels", labels,
              "assignees", assignees));
      long rank = 0;
      for (TrelloImportCommand.ChecklistItem item : card.checklist()) {
        checklist.add(
            map(
                "card",
                (long) card.number(),
                "content",
                item.title(),
                "done",
                bit(item.done()),
                "position",
                rank++));
      }
    }
    out.put("cards", cards);
    out.put("checklist", checklist);

    List<Object> comments = new ArrayList<>();
    for (TrelloImportCommand.Comment k : c.comments()) {
      comments.add(
          map(
              "card", (long) c.cards().get(k.card()).number(),
              "author_id", k.authorId(),
              "external_author", k.externalAuthor(),
              "content", rewrite.apply(k.content()),
              "created_at", wall(k.createdAt())));
    }
    out.put("comments", comments);

    List<Object> activities = new ArrayList<>();
    for (TrelloImportCommand.Activity a : c.activities()) {
      activities.add(
          map(
              "card", (long) c.cards().get(a.card()).number(),
              "actor_id", a.userId(),
              "external_actor", a.externalActor(),
              "type", a.type(),
              "data", PhpOracle.canonical(a.data()),
              "created_at", wall(a.createdAt())));
    }
    out.put("activities", activities);

    List<Object> files = new ArrayList<>();
    for (TrelloImportCommand.File f : c.files()) {
      files.add(
          map(
              "card", (long) c.cards().get(f.card()).number(),
              "trello_id", f.trelloId(),
              "url", f.url(),
              "name", f.name(),
              "bytes", f.bytes(),
              "date", wall(f.date()),
              "uploader_id", f.uploaderId(),
              "cover", bit(f.cover()),
              "status", "pending"));
    }
    out.put("files", files);
    out.put("report", report(parsed.report(), links[0]));
    return out;
  }

  /** Rapport dans l'ordre de Symfony, {@code cardLinks} rendu par board-service. */
  public static Map<String, Object> report(ImportReport r, int cardLinks) {
    return map(
        "lists", (long) r.lists(),
        "cards", (long) r.cards(),
        "labels", (long) r.labels(),
        "comments", (long) r.comments(),
        "history", (long) r.history(),
        "commentsInTrello", (long) r.commentsInTrello(),
        "attachments", (long) r.attachments(),
        "files", (long) r.files(),
        "filesBytes", r.filesBytes(),
        "filesMalicious", (long) r.filesMalicious(),
        "cardLinks", (long) cardLinks,
        "assignments", (long) r.assignments(),
        "archivedLists", (long) r.archivedLists(),
        "skippedArchivedLists", (long) r.skippedArchivedLists(),
        "archivedCards", (long) r.archivedCards(),
        "skippedArchivedCards", (long) r.skippedArchivedCards(),
        "membersMatched", r.membersMatched(),
        "membersUnmatched", r.membersUnmatched(),
        "nextCardNumber", (long) r.nextCardNumber());
  }
}

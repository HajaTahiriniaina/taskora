package com.taskora.board.domain.model;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.TrelloImportCommand.Card;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Bornes et références internes d'une commande d'import (I-ADR-10 point 2), sans accès à la base.
 * Tout écart lève {@code Le champ "<chemin>" est invalide.}, jamais avec la valeur. Les longueurs
 * se comptent en points de code, comme les colonnes {@code utf8mb4}.
 */
public final class TrelloImportRules {
  private static final Pattern COLOR = Pattern.compile("#[0-9a-f]{6}");
  private static final Pattern SHORT_LINK = Pattern.compile("[A-Za-z0-9]{8}");
  private static final Pattern WALL = Pattern.compile("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
  private static final DateTimeFormatter WALL_FORMAT =
      DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

  /** Fonds du contrat : ceux de Trello, sans {@code sand}. */
  private static final Set<String> BACKGROUNDS =
      Set.of(
          "ocean",
          "sunset",
          "forest",
          "berry",
          "aurora",
          "peach",
          "lagoon",
          "graphite",
          "midnight");

  private static final Set<String> ACTIVITY_TYPES =
      Set.of(
          "created",
          "moved",
          "completed",
          "reopened",
          "due_set",
          "due_removed",
          "renamed",
          "description",
          "member_added",
          "member_removed",
          "attachment",
          "label_added",
          "label_removed",
          "checklist_done",
          "checklist_undone");

  private TrelloImportRules() {}

  /**
   * Contrôle la forme, les bornes et les références par index (avant le reçu d'idempotence).
   *
   * @param command commande
   * @throws ValidationException premier champ invalide
   */
  public static void check(TrelloImportCommand command) {
    require(command.version() == 1, "version");
    require(command.ownerId() >= 1, "ownerId");
    require(command.cardSeq() >= 0, "cardSeq");
    text(command.board().title(), 1, 160, "board.title");
    require(BACKGROUNDS.contains(command.board().background()), "board.background");

    Set<Integer> people = new HashSet<>();
    people.add(command.ownerId());
    for (int i = 0; i < command.memberIds().size(); i++) {
      int id = command.memberIds().get(i);
      require(id >= 1 && people.add(id), "memberIds[" + i + "]");
    }
    for (int i = 0; i < command.labels().size(); i++) {
      String path = "labels[" + i + "]";
      text(command.labels().get(i).name(), 0, 60, path + ".name");
      require(COLOR.matcher(command.labels().get(i).color()).matches(), path + ".color");
    }
    for (int i = 0; i < command.lists().size(); i++) {
      String path = "lists[" + i + "]";
      text(command.lists().get(i).title(), 1, 160, path + ".title");
      require(command.lists().get(i).position() >= 0, path + ".position");
      optionalWall(command.lists().get(i).archivedAt(), path + ".archivedAt");
    }
    cards(command);
    comments(command);
    activities(command);
    files(command);
  }

  /**
   * Droits sur les personnes citées : assignés, auteurs, acteurs et déposants appartiennent à
   * {propriétaire} et membres. À contrôler après les membres eux-mêmes, qui demandent la base.
   *
   * @param command commande déjà passée par {@link #check}
   * @throws ValidationException premier champ citant un tiers
   */
  public static void checkPeople(TrelloImportCommand command) {
    Set<Integer> people = new HashSet<>(command.memberIds());
    people.add(command.ownerId());
    for (int i = 0; i < command.cards().size(); i++) {
      List<Integer> assignees = command.cards().get(i).assigneeIds();
      for (int j = 0; j < assignees.size(); j++) {
        require(people.contains(assignees.get(j)), "cards[" + i + "].assigneeIds[" + j + "]");
      }
    }
    for (int i = 0; i < command.comments().size(); i++) {
      require(
          people.contains(command.comments().get(i).authorId()), "comments[" + i + "].authorId");
    }
    for (int i = 0; i < command.activities().size(); i++) {
      Integer user = command.activities().get(i).userId();
      require(user == null || people.contains(user), "activities[" + i + "].userId");
    }
    for (int i = 0; i < command.files().size(); i++) {
      Integer uploader = command.files().get(i).uploaderId();
      require(uploader == null || people.contains(uploader), "files[" + i + "].uploaderId");
    }
  }

  private static void cards(TrelloImportCommand command) {
    Set<Integer> numbers = new HashSet<>();
    for (int i = 0; i < command.cards().size(); i++) {
      Card card = command.cards().get(i);
      String path = "cards[" + i + "]";
      index(card.list(), command.lists(), path + ".list");
      text(card.title(), 1, 255, path + ".title");
      require(card.position() >= -1, path + ".position");
      require(
          card.number() >= 1 && card.number() <= command.cardSeq() && numbers.add(card.number()),
          path + ".number");
      wall(card.createdAt(), path + ".createdAt");
      optionalWall(card.archivedAt(), path + ".archivedAt");
      optionalWall(card.dueDate(), path + ".dueDate");
      String cover = card.cover();
      require(cover == null || COLOR.matcher(cover).matches(), path + ".cover");
      String shortLink = card.shortLink();
      require(shortLink == null || SHORT_LINK.matcher(shortLink).matches(), path + ".shortLink");
      Set<Integer> labels = new HashSet<>();
      for (int j = 0; j < card.labels().size(); j++) {
        String at = path + ".labels[" + j + "]";
        index(card.labels().get(j), command.labels(), at);
        require(labels.add(card.labels().get(j)), at);
      }
      Set<Integer> assignees = new HashSet<>();
      for (int j = 0; j < card.assigneeIds().size(); j++) {
        int id = card.assigneeIds().get(j);
        require(assignees.add(id), path + ".assigneeIds[" + j + "]");
      }
      for (int j = 0; j < card.checklist().size(); j++) {
        text(card.checklist().get(j).title(), 0, 255, path + ".checklist[" + j + "].title");
      }
    }
  }

  private static void comments(TrelloImportCommand command) {
    for (int i = 0; i < command.comments().size(); i++) {
      var comment = command.comments().get(i);
      String path = "comments[" + i + "]";
      index(comment.card(), command.cards(), path + ".card");
      optionalText(comment.externalAuthor(), 120, path + ".externalAuthor");
      wall(comment.createdAt(), path + ".createdAt");
    }
  }

  private static void activities(TrelloImportCommand command) {
    for (int i = 0; i < command.activities().size(); i++) {
      var activity = command.activities().get(i);
      String path = "activities[" + i + "]";
      index(activity.card(), command.cards(), path + ".card");
      require(ACTIVITY_TYPES.contains(activity.type()), path + ".type");
      optionalText(activity.externalActor(), 120, path + ".externalActor");
      wall(activity.createdAt(), path + ".createdAt");
    }
  }

  private static void files(TrelloImportCommand command) {
    Set<String> ids = new HashSet<>();
    for (int i = 0; i < command.files().size(); i++) {
      var file = command.files().get(i);
      String path = "files[" + i + "]";
      index(file.card(), command.cards(), path + ".card");
      text(file.trelloId(), 1, 24, path + ".trelloId");
      require(ids.add(file.trelloId()), path + ".trelloId");
      text(file.url(), 0, 1000, path + ".url");
      text(file.name(), 0, 255, path + ".name");
      wall(file.date(), path + ".date");
    }
  }

  private static void require(boolean valid, String path) {
    if (!valid) {
      throw new ValidationException(DomainMessages.invalidField(path));
    }
  }

  private static void index(int index, List<?> target, String path) {
    require(index >= 0 && index < target.size(), path);
  }

  private static void text(String value, int min, int max, String path) {
    int length = value.codePointCount(0, value.length());
    require(length >= min && length <= max, path);
  }

  private static void optionalText(@Nullable String value, int max, String path) {
    if (value != null) {
      text(value, 0, max, path);
    }
  }

  private static void wall(String value, String path) {
    require(WALL.matcher(value).matches(), path);
    try {
      LocalDateTime.parse(value, WALL_FORMAT);
    } catch (DateTimeParseException e) {
      require(false, path);
    }
  }

  private static void optionalWall(@Nullable String value, String path) {
    if (value != null) {
      wall(value, path);
    }
  }
}

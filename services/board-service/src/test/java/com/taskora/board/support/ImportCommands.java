package com.taskora.board.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.core.io.ClassPathResource;

/**
 * Commandes {@code TrelloImportCommand/v1} des tests. Les commandes {@code trello-import/*.json}
 * sont la sortie, figée, de l'analyseur d'import-service (T0, parité PHP prouvée) sur les exports
 * de l'oracle, importateur 1 et voisins de {@code t0-cases.json} ; « maintenant » y vaut {@link
 * #PARSER_NOW}. Les commandes construites ici sont synthétiques et modifiables.
 */
public final class ImportCommands {
  /** « Maintenant » de l'analyseur dans les commandes figées (2001-01-01T00:00:00Z, à Paris). */
  public static final String PARSER_NOW = "2001-01-01 01:00:00";

  private ImportCommands() {}

  /** Octets d'une commande figée : {@code reference}, {@code edge}, {@code numbering-248}. */
  public static byte[] frozen(String name) {
    try (InputStream in =
        new ClassPathResource("trello-import/" + name + "-command.json").getInputStream()) {
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Objet JSON ordonné et modifiable ({@code clé, valeur, …}). */
  public static Map<String, Object> obj(@Nullable Object... pairs) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      out.put((String) pairs[i], pairs[i + 1]);
    }
    return out;
  }

  public static List<Object> arr(Object... items) {
    return new ArrayList<>(Arrays.asList(items));
  }

  public static Map<String, Object> card(int number, int position, @Nullable String description) {
    return obj(
        "list",
        0,
        "title",
        "Carte " + number,
        "position",
        position,
        "number",
        number,
        "createdAt",
        "2025-01-01 08:00:00",
        "archivedAt",
        null,
        "description",
        description,
        "dueDate",
        null,
        "completed",
        false,
        "cover",
        null,
        "labels",
        arr(),
        "assigneeIds",
        arr(),
        "checklist",
        arr(),
        "shortLink",
        null);
  }

  public static Map<String, Object> file(int card, String trelloId) {
    return obj(
        "card",
        card,
        "trelloId",
        trelloId,
        "url",
        "https://trello.com/1/cards/x/attachments/y/download/f.pdf",
        "name",
        "f.pdf",
        "bytes",
        10,
        "date",
        "2025-02-02 09:00:00",
        "uploaderId",
        2,
        "cover",
        false);
  }

  /**
   * Petite commande qui écrit dans <b>chaque</b> table (dont une description à lien interne) :
   * propriétaire 1, membre 2, 2 cartes, {@code cardSeq} 2.
   */
  public static Map<String, Object> small() {
    Map<String, Object> first = card(1, 0, "voir https://trello.com/c/BbBb2222/2-x ici");
    first.put("labels", arr(0));
    first.put("assigneeIds", arr(2));
    first.put("checklist", arr(obj("title", "à faire", "done", false)));
    first.put("shortLink", "AaAa1111");
    Map<String, Object> second = card(2, 1, null);
    second.put("shortLink", "BbBb2222");
    return obj(
        "version", 1,
        "ownerId", 1,
        "board", obj("title", "Petit import", "description", null, "background", "ocean"),
        "memberIds", arr(2),
        "labels", arr(obj("name", "Urgent", "color", "#f87168")),
        "lists", arr(obj("title", "À faire", "position", 0, "archivedAt", null)),
        "cards", arr(first, second),
        "comments",
            arr(
                obj(
                    "card",
                    0,
                    "authorId",
                    2,
                    "externalAuthor",
                    null,
                    "content",
                    "bonjour",
                    "createdAt",
                    "2025-04-01 09:00:00")),
        "activities",
            arr(
                obj(
                    "card",
                    0,
                    "userId",
                    2,
                    "type",
                    "created",
                    "data",
                    obj("list", "À faire"),
                    "createdAt",
                    "2025-01-01 08:00:00",
                    "externalActor",
                    null)),
        "files", arr(file(0, "67c2daa0165be31978af1c44")),
        "cardSeq", 2);
  }

  /** Grande commande : {@code cards} cartes numérotées 1..n, descriptions de {@code size} car. */
  public static Map<String, Object> large(int cards, int size) {
    Map<String, Object> command = small();
    List<Object> list = arr();
    String description = "d".repeat(size);
    for (int i = 0; i < cards; i++) {
      Map<String, Object> card = card(i + 1, i, description);
      card.put("checklist", arr(obj("title", "élément " + (i + 1), "done", i % 2 == 0)));
      list.add(card);
    }
    command.put("cards", list);
    command.put("comments", arr());
    command.put("activities", arr());
    command.put("files", arr());
    command.put("cardSeq", cards);
    return command;
  }

  public static byte[] bytes(Map<String, Object> command) {
    return Json.write(command).getBytes(StandardCharsets.UTF_8);
  }

  /** La commande, complétée d'espaces <b>avant l'accolade finale</b> jusqu'à la taille exacte. */
  public static byte[] padded(Map<String, Object> command, int size) {
    byte[] json = bytes(command);
    byte[] out = new byte[size];
    Arrays.fill(out, (byte) ' ');
    System.arraycopy(json, 0, out, 0, json.length - 1);
    out[size - 1] = '}';
    return out;
  }
}

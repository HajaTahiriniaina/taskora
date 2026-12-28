package com.taskora.gateway.compat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liste FERMÉE des valeurs qui changent forcément d'une passe à l'autre. La substitution porte sur
 * le texte reçu, sans réécriture JSON : ordre des champs, échappements et espaces restent comparés
 * à l'octet près. Toute valeur hors de cette liste doit être identique ; un écart constaté ne
 * s'ajoute pas ici.
 */
final class MirrorNormalizer {
  /** Champs d'identifiants attribués par la base. */
  static final List<String> ID_FIELDS =
      List.of(
          "id",
          "userId",
          "boardId",
          "listId",
          "cardId",
          "commentId",
          "attachmentId",
          "coverAttachmentId",
          "fieldId");

  /**
   * Champs d'horodatages posés par le serveur ({@code dueDate}, choisi par le test, est comparé).
   */
  static final List<String> DATE_FIELDS =
      List.of(
          "createdAt",
          "updatedAt",
          "joinedAt",
          "archivedAt",
          "deletedAt",
          "purgeAt",
          "lastSuccessAt");

  private static final String SLASH = "(?:\\\\?/)";

  private static final Pattern IDS =
      Pattern.compile("(\"(?:" + String.join("|", ID_FIELDS) + ")\":\\s*)[1-9][0-9]*");
  private static final Pattern DATES =
      Pattern.compile(
          "(\"(?:"
              + String.join("|", DATE_FIELDS)
              + ")\":\\s*\")([0-9]{4}-[0-9]{2}-[0-9]{2}T[^\"]*)");
  private static final Pattern ID_ARRAYS = Pattern.compile("(\"labelIds\":\\[)([0-9, ]+)(\\])");
  private static final Pattern CUSTOM_KEYS =
      Pattern.compile("(\"customValues\":\\{)((?:[^{}])*)(\\})");
  // /api/boards/{id}/cards : un objet dont chaque clé est un identifiant de liste et chaque valeur
  // {"items":[…]}. Seule cette forme est masquée ; les autres clés numériques restent comparées.
  private static final Pattern LIST_KEYS =
      Pattern.compile("(?<=[{,])\"[1-9][0-9]*\"(?=:\\{\"items\":\\[)");
  private static final Pattern COLOR = Pattern.compile("(\"avatarColor\":\")#[0-9a-fA-F]{6}");
  private static final Pattern TOKEN =
      Pattern.compile("(\"token\":\")[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
  private static final Pattern ENDPOINT_HASH = Pattern.compile("(\"endpointHash\":\")[0-9a-f]+");
  // /uploads/AAAA/MM/<32 hexadécimaux>/nom
  private static final Pattern STORAGE =
      Pattern.compile(
          "uploads(" + SLASH + ")[0-9]{4}" + SLASH + "[0-9]{2}" + SLASH + "[0-9a-f]{32}");
  // Chemin cité dans « No route found for … » : segment numérique d'une URL à barres échappées.
  private static final Pattern QUOTED_PATH_ID =
      Pattern.compile("(?<=\\\\/)[0-9]+(?=\\\\/|:|\\\\u0022)");

  private MirrorNormalizer() {}

  /** Texte normalisé d'un corps JSON ; {@code run} est le suffixe unique de la passe. */
  static String normalize(String body, String run) {
    String text = body.replace(run, "<run>");
    text = STORAGE.matcher(text).replaceAll("uploads$1<date>$1<hex>");
    text = IDS.matcher(text).replaceAll("$1<id>");
    text = DATES.matcher(text).replaceAll(MirrorNormalizer::maskedDate);
    text = ID_ARRAYS.matcher(text).replaceAll(m -> arrays(m, "[0-9]+", "<id>"));
    text = CUSTOM_KEYS.matcher(text).replaceAll(m -> arrays(m, "\"[0-9]+\":", "\"<id>\":"));
    text = LIST_KEYS.matcher(text).replaceAll("\"<id>\"");
    text = COLOR.matcher(text).replaceAll("$1<color>");
    text = TOKEN.matcher(text).replaceAll("$1<jwt>");
    text = ENDPOINT_HASH.matcher(text).replaceAll("$1<hash>");
    return QUOTED_PATH_ID.matcher(text).replaceAll("<id>");
  }

  static byte[] normalize(byte[] body, String run) {
    return normalize(new String(body, StandardCharsets.UTF_8), run)
        .getBytes(StandardCharsets.UTF_8);
  }

  // Le format (séparateurs, décalage) reste comparé : seuls les chiffres sont masqués.
  private static String maskedDate(java.util.regex.MatchResult m) {
    return Matcher.quoteReplacement(m.group(1) + m.group(2).replaceAll("[0-9]", "0"));
  }

  private static String arrays(java.util.regex.MatchResult m, String regex, String by) {
    return Matcher.quoteReplacement(m.group(1) + m.group(2).replaceAll(regex, by) + m.group(3));
  }
}

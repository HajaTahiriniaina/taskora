package com.taskora.board.domain.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Fichiers postés dans un commentaire ({@code CommentAttachments::collect}, B-ADR-6 révisé,
 * B-ADR-16) : clés et noms dans l'ordre du document, première occurrence gagnante, coupe à 50 sur
 * toutes les clés trouvées <b>avant</b> le retrait des clés connues, égalité de clés selon la
 * collation {@code utf8mb4_unicode_ci}.
 */
public final class CommentFiles {
  /** Clés considérées au plus. */
  public static final int MAX_FILES = 50;

  /** Colonne {@code attachment.name}. */
  public static final int NAME_MAX = 255;

  /** Colonne {@code attachment.mime_type}. */
  public static final int MIME_MAX = 120;

  /** Trombone « 📎 » retiré en tête du libellé. */
  private static final int PAPERCLIP = 0x1F4CE;

  /** U+0085, blanc pour {@code \s} de PCRE2 10.44 en mode {@code UCP} (mesuré par l'oracle). */
  private static final int NEXT_LINE = 0x85;

  private CommentFiles() {}

  /**
   * Fichier trouvé.
   *
   * @param key clé de stockage
   * @param name nom calculé comme Symfony (non tronqué)
   */
  public record Found(String key, String name) {}

  /**
   * Pièce jointe à créer.
   *
   * @param key clé de stockage
   * @param name nom (255 points de code au plus)
   * @param mimeType type (120 points de code au plus)
   * @param size taille en octets
   */
  public record NewFile(String key, String name, String mimeType, int size) {}

  /**
   * Toutes les clés trouvées, première occurrence (à la casse près, comme {@code
   * isset($found[$key])}), nom = libellé rogné, préfixe « 📎 » et ses blancs retirés, rogné ; vide
   * ou {@code "0"} → nom de base de la clé.
   *
   * @param links éléments du document, dans l'ordre
   * @return fichiers trouvés, dans l'ordre
   */
  public static List<Found> found(List<HtmlLink> links) {
    List<Found> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (HtmlLink link : links) {
      Optional<String> key = UploadKey.fromUrl(link.url());
      if (key.isEmpty() || !seen.add(key.get())) {
        continue;
      }
      String label = PhpString.trim(withoutPaperclip(PhpString.trim(link.label())));
      String name = label.isEmpty() || "0".equals(label) ? basename(key.get()) : label;
      out.add(new Found(key.get(), name));
    }
    return out;
  }

  /**
   * Retrait du préfixe {@code ^\x{1F4CE}\s*} ({@code preg_replace} en mode {@code u}) : {@code \s}
   * de PCRE2 en mode {@code UCP} (blancs ASCII et séparateurs Unicode {@code Z*}, sans U+0085 ni
   * U+200B).
   */
  private static String withoutPaperclip(String label) {
    if (!label.startsWith(Character.toString(PAPERCLIP))) {
      return label;
    }
    int i = Character.charCount(PAPERCLIP);
    while (i < label.length()) {
      int cp = label.codePointAt(i);
      if (!isPcreSpace(cp)) {
        break;
      }
      i += Character.charCount(cp);
    }
    return label.substring(i);
  }

  private static boolean isPcreSpace(int cp) {
    if (cp == ' ' || (cp >= '\t' && cp <= '\r') || cp == NEXT_LINE) {
      return true;
    }
    int type = Character.getType(cp);
    return type == Character.SPACE_SEPARATOR
        || type == Character.LINE_SEPARATOR
        || type == Character.PARAGRAPH_SEPARATOR;
  }

  /** {@code basename($key)} : dernier segment de la clé (jamais terminée par {@code /}). */
  private static String basename(String key) {
    return key.substring(key.lastIndexOf('/') + 1);
  }

  /**
   * Les {@value #MAX_FILES} premiers fichiers trouvés, puis, parmi eux, les clés égales selon la
   * collation à une clé précédente retirées.
   *
   * @param found fichiers trouvés
   * @return fichiers retenus
   */
  public static List<Found> retained(List<Found> found) {
    List<Found> out = new ArrayList<>();
    for (Found f : found.subList(0, Math.min(MAX_FILES, found.size()))) {
      if (out.stream().noneMatch(kept -> sameKey(kept.key(), f.key()))) {
        out.add(f);
      }
    }
    return out;
  }

  /**
   * Fichiers retenus dont la clé n'est égale (selon la collation) à aucune clé stockée.
   *
   * @param retained fichiers retenus
   * @param storedKeys clés stockées renvoyées par la recherche {@code IN (…)}
   * @return candidats à l'inspection
   */
  public static List<Found> unknown(List<Found> retained, Collection<String> storedKeys) {
    List<Found> out = new ArrayList<>();
    for (Found f : retained) {
      if (storedKeys.stream().noneMatch(stored -> sameKey(stored, f.key()))) {
        out.add(f);
      }
    }
    return out;
  }

  /**
   * Pièces jointes à créer d'après l'inspection : objet absent → ignoré ; type tronqué à {@value
   * #MIME_MAX} ; taille au-delà de {@code Integer.MAX_VALUE} → ignoré ; nom tronqué à {@value
   * #NAME_MAX}.
   *
   * @param candidates candidats, dans l'ordre
   * @param inspected réponse de l'inspection (une entrée par candidat)
   * @return pièces jointes, dans l'ordre
   */
  public static List<NewFile> toCreate(
      List<Found> candidates, Map<String, Optional<StoredObject>> inspected) {
    List<NewFile> out = new ArrayList<>();
    for (Found f : candidates) {
      Optional<StoredObject> answer = inspected.getOrDefault(f.key(), Optional.empty());
      if (answer.isEmpty()) {
        continue;
      }
      StoredObject object = answer.get();
      if (object.size() < 0 || object.size() > Integer.MAX_VALUE) {
        continue;
      }
      out.add(
          new NewFile(
              f.key(),
              PhpString.truncate(f.name(), NAME_MAX),
              PhpString.truncate(object.type(), MIME_MAX),
              (int) object.size()));
    }
    return out;
  }

  /**
   * Égalité de deux clés selon la collation {@code utf8mb4_unicode_ci}.
   *
   * @param a clé
   * @param b clé
   * @return vrai si MariaDB les tient pour égales
   */
  public static boolean sameKey(String a, String b) {
    // Les clés de téléversement sont ASCII (KEY_PATTERN) : la collation s'y réduit à la casse.
    return PhpCaseFold.fold(withoutTrailingSpaces(a))
        .equals(PhpCaseFold.fold(withoutTrailingSpaces(b)));
  }

  /** {@code PAD SPACE} de la collation : espaces finaux ignorés. */
  private static String withoutTrailingSpaces(String s) {
    int end = s.length();
    while (end > 0 && s.charAt(end - 1) == ' ') {
      end--;
    }
    return s.substring(0, end);
  }
}

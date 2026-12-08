package com.taskora.attachment.domain.model;

import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Renommage (AF11) : {@code ApiController::requireString} puis {@code AttachmentController::rename}
 * et {@code Attachment::setName}, parité stricte par défaut (A-ATT-10, DV-8), troncature comprise.
 */
public final class RenameRule {
  /** Message de {@code requireString} pour le champ {@code name}. */
  static final String REQUIRED = "Le champ \"name\" est obligatoire.";

  private static final int MAX = 255;

  private RenameRule() {}

  /**
   * Applique la règle.
   *
   * @param oldName nom actuel
   * @param rawName valeur JSON de {@code name} (chaîne, nombre, booléen, liste, table) ou nul si
   *     absente ou {@code null}
   * @return nom final ou refus
   */
  public static RenameResult apply(String oldName, @Nullable Object rawName) {
    // requireString : trim((string) ($data['name'] ?? '')), vide → 400, puis mb_substr(…, 0, 255)
    String trimmed = PhpString.trim(phpString(rawName));
    if (trimmed.isEmpty()) {
      return new RenameResult.Rejected(REQUIRED);
    }
    String name = PhpString.mbSubstr(trimmed, 0, MAX);
    // « Rapport » pour « rapport.pdf » garde l'extension
    String ext = PhpPathinfo.extension(oldName);
    if (!PhpString.falsy(ext) && PhpString.falsy(PhpPathinfo.extension(name))) {
      name = name + "." + ext;
    }
    // Attachment::setName : mb_substr($name, 0, 255), l'extension ajoutée peut se perdre (DV-8)
    return new RenameResult.Renamed(PhpString.mbSubstr(name, 0, MAX));
  }

  /** Conversion {@code (string)} de PHP d'une valeur JSON décodée. */
  private static String phpString(@Nullable Object value) {
    return switch (value) {
      case null -> "";
      case String s -> s;
      case Boolean b -> b ? "1" : "";
      case Double d -> PhpFloatFormat.display(d);
      case List<?> _, Map<?, ?> _ -> "Array";
      // entiers JSON (Integer, Long, BigInteger) : écriture décimale, comme PHP
      default -> value.toString();
    };
  }
}

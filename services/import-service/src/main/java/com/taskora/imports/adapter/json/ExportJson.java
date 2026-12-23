package com.taskora.imports.adapter.json;

import com.taskora.imports.domain.model.ImportValidationException;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Décodage JSON d'un export, partagé par le web et la commande en ligne (I-ADR-13 point 5) :
 * sémantique de {@code json_decode} (I-ADR-1 point 5 : UTF-8 strict, flottants en {@code
 * BigDecimal}, dernier doublon de clé retenu, profondeur bornée, objet ou tableau exigé) et borne
 * de jetons d'I-ADR-11.
 */
public final class ExportJson {
  private static final int MAX_DEPTH = 512;
  private static final int MAX_STRING = 20 * 1024 * 1024;
  private static final long MAX_TOKENS = 5_000_000L;
  private static final String INVALID = "JSON invalide.";

  private static final JsonMapper JSON =
      JsonMapper.builder(
              JsonFactory.builder()
                  .streamReadConstraints(
                      StreamReadConstraints.builder()
                          .maxNestingDepth(MAX_DEPTH)
                          .maxStringLength(MAX_STRING)
                          .maxTokenCount(MAX_TOKENS)
                          .build())
                  .build())
          .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .build();

  private ExportJson() {}

  /**
   * Décode un export.
   *
   * @param content octets reçus
   * @return objet ({@code Map}) ou tableau ({@code List}) sous forme neutre
   * @throws com.taskora.imports.domain.model.ImportValidationException {@code JSON invalide.}
   */
  public static Object decode(byte[] content) {
    if (hasLoneSurrogate(content)) {
      throw new ImportValidationException(INVALID);
    }
    Object value;
    try {
      // newDecoder() signale les octets hors UTF-8 ; la lecture au fil de l'eau évite une copie.
      value =
          read(
              new InputStreamReader(
                  new ByteArrayInputStream(content), StandardCharsets.UTF_8.newDecoder()));
    } catch (JacksonException e) {
      throw new ImportValidationException(INVALID);
    } catch (NumberFormatException | ArithmeticException e) {
      // Nombre bien écrit mais hors des bornes de BigDecimal : Jackson le laisse sortir (ID5).
      throw ImportValidationException.notAnExport();
    }
    if (value instanceof Map<?, ?> || value instanceof List<?>) {
      return value;
    }
    throw new ImportValidationException(INVALID);
  }

  private static @Nullable Object read(InputStreamReader reader) {
    return JSON.readValue(reader, Object.class);
  }

  /**
   * Demi-codet UTF-16 isolé, refusé par {@code json_decode}. L'UTF-8 strict n'en contient pas :
   * seul un échappement {@code \\uXXXX} peut en produire, et un {@code \\} n'est valide que dans
   * une chaîne.
   */
  private static boolean hasLoneSurrogate(byte[] content) {
    int i = 0;
    while (i < content.length) {
      if (content[i] != '\\') {
        i++;
        continue;
      }
      int unit = escapedUnit(content, i);
      if (unit >= 0 && Character.isLowSurrogate((char) unit)) {
        return true;
      }
      if (unit >= 0 && Character.isHighSurrogate((char) unit)) {
        int next = escapedUnit(content, i + 6);
        if (next < 0 || !Character.isLowSurrogate((char) next)) {
          return true;
        }
        i += 12;
      } else {
        i += 2;
      }
    }
    return false;
  }

  /** Valeur de l'échappement {@code \\uXXXX} débutant en {@code at}, ou -1. */
  private static int escapedUnit(byte[] content, int at) {
    if (at + 6 > content.length || content[at] != '\\' || content[at + 1] != 'u') {
      return -1;
    }
    int unit = 0;
    for (int i = at + 2; i < at + 6; i++) {
      int digit = Character.digit(content[i], 16);
      if (digit < 0) {
        return -1;
      }
      unit = unit * 16 + digit;
    }
    return unit;
  }
}

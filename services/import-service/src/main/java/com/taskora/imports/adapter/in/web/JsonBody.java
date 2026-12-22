package com.taskora.imports.adapter.in.web;

import com.taskora.imports.domain.model.ImportValidationException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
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
 * {@code json_decode} de PHP (I-ADR-1 point 5) : UTF-8 strict, flottants en {@code BigDecimal},
 * doublons de clé (le dernier l'emporte), profondeur bornée ; objet ou tableau exigé.
 */
final class JsonBody {
  private static final int MAX_DEPTH = 512;
  private static final int MAX_STRING = 20 * 1024 * 1024;
  private static final String INVALID = "JSON invalide.";

  private static final JsonMapper JSON =
      JsonMapper.builder(
              JsonFactory.builder()
                  .streamReadConstraints(
                      StreamReadConstraints.builder()
                          .maxNestingDepth(MAX_DEPTH)
                          .maxStringLength(MAX_STRING)
                          .build())
                  .build())
          .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .build();

  private JsonBody() {}

  static Object decode(byte[] content) {
    Object value;
    try {
      String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString();
      value = read(text);
    } catch (CharacterCodingException | JacksonException e) {
      throw new ImportValidationException(INVALID);
    }
    if (value instanceof Map<?, ?> || value instanceof List<?>) {
      return value;
    }
    throw new ImportValidationException(INVALID);
  }

  private static @Nullable Object read(String text) {
    return JSON.readValue(text, Object.class);
  }
}

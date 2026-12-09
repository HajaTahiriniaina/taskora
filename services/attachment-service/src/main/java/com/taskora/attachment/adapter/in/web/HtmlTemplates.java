package com.taskora.attachment.adapter.in.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Lecture des gabarits du classpath : octets exacts, UTF-8, aucun saut de ligne ajouté. */
final class HtmlTemplates {
  private HtmlTemplates() {}

  static String load(String resource) {
    try (InputStream in = HtmlTemplates.class.getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("gabarit introuvable : " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}

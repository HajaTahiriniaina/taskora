package com.taskora.attachment.adapter.out.text;

import com.taskora.attachment.domain.model.Slugger;

/**
 * {@code AsciiSlugger::slug} sans locale (Symfony String 8.1, A-ATT-4 point 3) : NFD, table {@code
 * latin-ascii} de Symfony, ICU4J {@code Any-Latin/BGN}, NFKD, retrait de {@code \\p{Mn}}, {@code ?}
 * pour le reste, puis {@code [^A-Za-z0-9]++} → {@code -} et rognage des {@code -}.
 */
public final class IcuAsciiSlugger implements Slugger {

  @Override
  public String slug(String input) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

package com.taskora.imports.adapter.in.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;

/**
 * Seul {@code POST /api/import/trello}, qui passe par la place d'import, est lu comme multipart.
 * Ailleurs (autre route, autre méthode, page d'erreur) rien n'est écrit sur disque (SC-IMPORT-041).
 */
public final class ImportMultipartResolver extends StandardServletMultipartResolver {

  @Override
  public boolean isMultipart(HttpServletRequest request) {
    return ImportSlotFilter.UPLOAD.matches(request) && super.isMultipart(request);
  }
}

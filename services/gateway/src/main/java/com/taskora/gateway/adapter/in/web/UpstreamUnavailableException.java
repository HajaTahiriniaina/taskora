package com.taskora.gateway.adapter.in.web;

import java.io.Serial;

/** Aucun amont utilisable pour la route (réglage hors plage) : réponse 503. */
final class UpstreamUnavailableException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  UpstreamUnavailableException() {
    super("Aucun amont utilisable", null, false, false);
  }
}

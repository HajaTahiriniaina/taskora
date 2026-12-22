package com.taskora.notification.adapter.out.persistence;

import java.sql.SQLException;

/** Codes d'erreur du serveur, relus dans la chaîne des causes. */
final class SqlErrors {
  /** Clé dupliquée. */
  static final int DUPLICATE_KEY = 1062;

  /** Interblocage. */
  static final int DEADLOCK = 1213;

  /** Ligne modifiée depuis la dernière lecture. */
  static final int RECORD_CHANGED = 1020;

  private SqlErrors() {}

  static boolean has(Throwable error, int... codes) {
    for (Throwable t = error; t != null; t = t.getCause()) {
      if (t instanceof SQLException sql) {
        for (int code : codes) {
          if (sql.getErrorCode() == code) {
            return true;
          }
        }
      }
      if (t.getCause() == t) {
        break;
      }
    }
    return false;
  }
}

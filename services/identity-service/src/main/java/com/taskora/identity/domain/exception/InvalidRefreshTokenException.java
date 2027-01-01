package com.taskora.identity.domain.exception;

import com.taskora.identity.domain.model.UserId;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Jeton de rafraîchissement refusé (401), sans dire pourquoi au client ni citer le jeton. */
public class InvalidRefreshTokenException extends RuntimeException {
  private final transient @Nullable UserId reusedFor;

  /** Crée l'exception, identique pour un jeton inconnu, expiré, révoqué ou mal formé. */
  public InvalidRefreshTokenException() {
    this(null);
  }

  private InvalidRefreshTokenException(@Nullable UserId reusedFor) {
    super();
    this.reusedFor = reusedFor;
  }

  /**
   * Refus d'un jeton déjà remplacé ou annulé ; la session vient d'être révoquée.
   *
   * @param userId compte de la session
   * @return exception
   */
  public static InvalidRefreshTokenException reused(UserId userId) {
    return new InvalidRefreshTokenException(userId);
  }

  /**
   * Compte dont un jeton a été réutilisé, pour le journal seulement.
   *
   * @return compte, ou vide pour tout autre refus
   */
  public Optional<UserId> reusedFor() {
    return Optional.ofNullable(reusedFor);
  }
}

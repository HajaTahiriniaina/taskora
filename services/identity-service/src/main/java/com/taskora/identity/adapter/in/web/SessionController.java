package com.taskora.identity.adapter.in.web;

import com.taskora.identity.application.port.in.RefreshSessionUseCase;
import com.taskora.identity.domain.exception.ValidationException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Renouvellement et fermeture d'une session mobile (lot 2) ; routes publiques. */
@RestController
public class SessionController {
  private final RefreshSessionUseCase sessions;

  public SessionController(RefreshSessionUseCase sessions) {
    this.sessions = sessions;
  }

  /** Tout refus, corps inutilisable compris, est le même 401. */
  @PostMapping("/api/auth/refresh")
  public SessionResponse refresh(HttpServletRequest request) {
    return SessionResponse.of(sessions.renew(refreshToken(request)));
  }

  /** Toujours 204 : rien ne dit si le jeton était valable. */
  @PostMapping("/api/auth/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void logout(HttpServletRequest request) {
    sessions.close(refreshToken(request));
  }

  /** Jeton du corps ; "" (mal formé, donc refusé sans accès à la base) s'il est illisible. */
  private static String refreshToken(HttpServletRequest request) {
    byte[] body = RequestBodies.read(request);
    try {
      return Objects.requireNonNullElse(
          PhpJsonBody.parseWithoutDuplicates(body).stringOrAbsent("refreshToken"), "");
    } catch (ValidationException e) {
      return "";
    }
  }
}

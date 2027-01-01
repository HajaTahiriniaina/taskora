package com.taskora.identity.adapter.in.web;

import com.taskora.identity.application.port.in.AuthenticateUseCase;
import com.taskora.identity.application.port.in.LoginCommand;
import com.taskora.identity.application.port.in.RefreshSessionUseCase;
import com.taskora.identity.application.port.in.RegisterUserCommand;
import com.taskora.identity.application.port.in.RegisterUserUseCase;
import com.taskora.identity.application.port.in.ResetPasswordCommand;
import com.taskora.identity.application.port.in.ResetPasswordUseCase;
import com.taskora.identity.domain.model.RegistrationMode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Routes publiques /api/auth/** : mode d'inscription, inscription, connexion, mot de passe. */
@RestController
public class AuthController {
  private final RegisterUserUseCase register;
  private final AuthenticateUseCase authenticate;
  private final RefreshSessionUseCase sessions;
  private final ResetPasswordUseCase resetPassword;
  private final RegistrationMode registrationMode;

  public AuthController(
      RegisterUserUseCase register,
      AuthenticateUseCase authenticate,
      RefreshSessionUseCase sessions,
      ResetPasswordUseCase resetPassword,
      RegistrationMode registrationMode) {
    this.register = register;
    this.authenticate = authenticate;
    this.sessions = sessions;
    this.resetPassword = resetPassword;
    this.registrationMode = registrationMode;
  }

  /** Mode d'inscription seul, fixé au démarrage. */
  @GetMapping("/api/auth/config")
  public Map<String, String> config() {
    return Map.of("registration", registrationMode.name().toLowerCase(Locale.ROOT));
  }

  /** Forme puis type de token et password ; les refus de jeton sont identiques. */
  @PostMapping("/api/auth/password-reset")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void passwordReset(HttpServletRequest request) {
    PhpJsonBody body = PhpJsonBody.parse(RequestBodies.read(request));
    // Absent = "" : refusé comme tout autre jeton.
    String token = Objects.requireNonNullElse(body.requiredString("token"), "");
    String password = Objects.requireNonNullElse(body.requiredString("password"), "");
    resetPassword.reset(new ResetPasswordCommand(token, password));
  }

  /** Forme (E16, E20) puis type de name, email, password (E17), avant tout contrôle de contenu. */
  @PostMapping("/api/auth/register")
  @ResponseStatus(HttpStatus.CREATED)
  public AuthResponse register(HttpServletRequest request) {
    PhpJsonBody body = PhpJsonBody.parse(RequestBodies.read(request));
    // Clé absente = "" : mêmes messages que le domaine (obligatoire, longueur minimale).
    String name = Objects.requireNonNullElse(body.requiredString("name"), "");
    String email = Objects.requireNonNullElse(body.requiredString("email"), "");
    String password = Objects.requireNonNullElse(body.requiredString("password"), "");
    String inviteToken = Objects.requireNonNullElse(body.stringOrAbsent("inviteToken"), "");
    return AuthResponse.of(
        register.register(new RegisterUserCommand(name, email, password, inviteToken)));
  }

  /**
   * Règles françaises d'E19 ; Content-Type non contrôlé ; identifiants refusés → 401 Lexik. Le
   * booléen {@code refresh: true} ouvre une session mobile (lot 2) ; toute autre valeur est
   * ignorée.
   */
  @PostMapping("/api/auth/login")
  public LoginResponse login(HttpServletRequest request) {
    PhpJsonBody body = PhpJsonBody.parse(RequestBodies.read(request));
    LoginCommand command = JsonLoginRequestParser.parse(body);
    return body.isTrue("refresh")
        ? SessionResponse.of(sessions.open(command))
        : AuthResponse.of(authenticate.authenticate(command));
  }
}

package com.taskora.identity.adapter.in.web;

import com.taskora.identity.domain.exception.EmailAlreadyUsedException;
import com.taskora.identity.domain.exception.InvalidCredentialsException;
import com.taskora.identity.domain.exception.InvalidCurrentPasswordException;
import com.taskora.identity.domain.exception.InvalidRefreshTokenException;
import com.taskora.identity.domain.exception.InvitationRequiredException;
import com.taskora.identity.domain.exception.LegacyUserIdTakenException;
import com.taskora.identity.domain.exception.LinkRejectedException;
import com.taskora.identity.domain.exception.PasswordTooLongException;
import com.taskora.identity.domain.exception.TokenRejectedException;
import com.taskora.identity.domain.exception.ValidationException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Format unique des erreurs (A4) : {"error"} ou, pour les 401, {"code":401,"message"}. */
@RestControllerAdvice
public class ApiErrorHandler {
  private static final Logger LOG = LoggerFactory.getLogger(ApiErrorHandler.class);

  @ExceptionHandler(ValidationException.class)
  public ResponseEntity<Map<String, String>> validation(ValidationException e) {
    String message = e.getMessage();
    return error(HttpStatus.BAD_REQUEST, message == null ? ErrorMessages.INVALID_JSON : message);
  }

  /** Corps au-delà de 64 Kio (A18, SC-IDENT-035). */
  @ExceptionHandler(RequestBodyTooLargeException.class)
  public ResponseEntity<Map<String, String>> bodyTooLarge() {
    return error(HttpStatus.CONTENT_TOO_LARGE, ErrorMessages.BODY_TOO_LARGE);
  }

  @ExceptionHandler(PasswordTooLongException.class)
  public ResponseEntity<Map<String, String>> passwordTooLong() {
    return error(HttpStatus.BAD_REQUEST, ErrorMessages.PASSWORD_TOO_LONG);
  }

  @ExceptionHandler(InvalidCurrentPasswordException.class)
  public ResponseEntity<Map<String, String>> wrongCurrentPassword() {
    return error(HttpStatus.BAD_REQUEST, ErrorMessages.WRONG_CURRENT_PASSWORD);
  }

  @ExceptionHandler(EmailAlreadyUsedException.class)
  public ResponseEntity<Map<String, String>> emailAlreadyUsed() {
    return error(HttpStatus.CONFLICT, ErrorMessages.EMAIL_ALREADY_USED);
  }

  @ExceptionHandler(InvitationRequiredException.class)
  public ResponseEntity<Map<String, String>> invitationRequired() {
    return error(HttpStatus.FORBIDDEN, ErrorMessages.INVITATION_REQUIRED);
  }

  @ExceptionHandler(LinkRejectedException.class)
  public ResponseEntity<Map<String, String>> linkRejected() {
    return error(HttpStatus.BAD_REQUEST, ErrorMessages.LINK_REJECTED);
  }

  /** Id déjà pris dans taskora.user (A9) : rien n'est écrit, un nouvel essai prend le suivant. */
  @ExceptionHandler(LegacyUserIdTakenException.class)
  public ResponseEntity<Map<String, String>> legacyUserIdTaken(LegacyUserIdTakenException e) {
    LOG.error(
        "Inscription refusée : l'identifiant {} est déjà pris dans taskora.user", e.id().value());
    return error(HttpStatus.SERVICE_UNAVAILABLE, ErrorMessages.REGISTRATION_UNAVAILABLE);
  }

  @ExceptionHandler(InvalidCredentialsException.class)
  public ResponseEntity<Map<String, Object>> invalidCredentials() {
    return unauthorized(ErrorMessages.INVALID_CREDENTIALS);
  }

  /** Une copie probable se voit dans le journal : compte seul, jamais le jeton. */
  @ExceptionHandler(InvalidRefreshTokenException.class)
  public ResponseEntity<Map<String, Object>> invalidRefreshToken(InvalidRefreshTokenException e) {
    e.reusedFor()
        .ifPresent(id ->
            LOG.warn(
                "Jeton de rafraîchissement réutilisé : session révoquée, compte {}", id.value()));
    return unauthorized(ErrorMessages.INVALID_REFRESH_TOKEN);
  }

  /** Compte disparu pendant la requête (même réponse que le filtre JWT). */
  @ExceptionHandler(TokenRejectedException.class)
  public ResponseEntity<Map<String, Object>> tokenRejected() {
    return unauthorized(ErrorMessages.INVALID_CREDENTIALS);
  }

  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  public ResponseEntity<Map<String, String>> methodNotAllowed(
      HttpRequestMethodNotSupportedException e) {
    HttpHeaders headers = new HttpHeaders();
    Set<HttpMethod> supported = e.getSupportedHttpMethods();
    headers.setAllow(supported == null ? Set.of() : supported);
    return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
        .headers(headers)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("error", ErrorMessages.METHOD_NOT_ALLOWED));
  }

  @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
  public ResponseEntity<Map<String, String>> notFound() {
    return error(HttpStatus.NOT_FOUND, ErrorMessages.NOT_FOUND);
  }

  @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
  public ResponseEntity<Map<String, String>> notAcceptable() {
    return error(HttpStatus.NOT_ACCEPTABLE, "Format de réponse non disponible.");
  }

  /** 5xx : jamais de trace ni de message d'exception (qui pourrait contenir des données). */
  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, String>> internal(Exception e) {
    RuntimeException sanitized = new RuntimeException(e.getClass().getName());
    sanitized.setStackTrace(e.getStackTrace());
    LOG.error("Erreur interne non gérée", sanitized);
    return error(HttpStatus.INTERNAL_SERVER_ERROR, ErrorMessages.INTERNAL_ERROR);
  }

  private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("error", message));
  }

  private static ResponseEntity<Map<String, Object>> unauthorized(String message) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("code", HttpStatus.UNAUTHORIZED.value());
    body.put("message", message);
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        .contentType(MediaType.APPLICATION_JSON)
        .body(body);
  }
}

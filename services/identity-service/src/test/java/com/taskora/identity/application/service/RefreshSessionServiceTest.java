package com.taskora.identity.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.taskora.identity.application.port.in.LoginCommand;
import com.taskora.identity.application.port.in.SessionResult;
import com.taskora.identity.application.port.out.PasswordHasherPort;
import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort;
import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort.SessionRef;
import com.taskora.identity.application.port.out.RefreshTokenPort;
import com.taskora.identity.application.port.out.TokenIssuerPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.exception.InvalidCredentialsException;
import com.taskora.identity.domain.exception.InvalidRefreshTokenException;
import com.taskora.identity.domain.model.Fingerprint;
import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.domain.model.RefreshSession;
import com.taskora.identity.domain.model.RefreshToken;
import com.taskora.identity.domain.model.User;
import com.taskora.identity.domain.model.UserId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** SC-MOB-021 à 028 : sessions mobiles, ordre des accès et des verrous. */
class RefreshSessionServiceTest {
  private static final Instant NOW = Instant.parse("2027-01-01T10:00:00.987654Z");
  private static final Instant SECOND = Instant.parse("2027-01-01T10:00:00Z");
  private static final String PRESENTED = "p".repeat(43);
  private static final String NEXT = "n".repeat(43);
  private static final Fingerprint PRESENTED_HASH = new Fingerprint("présenté");
  private static final Fingerprint NEXT_HASH = new Fingerprint("suivant");
  private static final Fingerprint PASSWORD_HASH = new Fingerprint("mot de passe");
  private static final UserId ID = new UserId(4);
  private static final LoginCommand LOGIN = new LoginCommand("camille@exemple.fr", "motdepasse");

  private UserRepositoryPort users;
  private PasswordHasherPort hasher;
  private RefreshSessionRepositoryPort sessions;
  private FakeUnitOfWork uow;
  private RefreshSessionService service;

  @BeforeEach
  void setUp() {
    users = mock(UserRepositoryPort.class);
    hasher = mock(PasswordHasherPort.class);
    sessions = mock(RefreshSessionRepositoryPort.class);
    uow = new FakeUnitOfWork();
    TokenIssuerPort accessTokens = mock(TokenIssuerPort.class);
    when(accessTokens.issue(any())).thenReturn("jeton.d.acces");
    RefreshTokenPort tokens = mock(RefreshTokenPort.class);
    when(tokens.generate()).thenReturn(new RefreshToken(NEXT));
    when(tokens.fingerprint(new RefreshToken(PRESENTED))).thenReturn(PRESENTED_HASH);
    when(tokens.fingerprint(new RefreshToken(NEXT))).thenReturn(NEXT_HASH);
    when(tokens.fingerprint(new HashedPassword(Users.HASH))).thenReturn(PASSWORD_HASH);
    service =
        new RefreshSessionService(
            users, hasher, accessTokens, tokens, sessions, uow, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static RefreshSession session(Fingerprint current) {
    return RefreshSession.open(ID, PASSWORD_HASH, current, SECOND.minus(Duration.ofDays(1)));
  }

  private void stored(RefreshSession session) {
    when(sessions.findByToken(PRESENTED_HASH)).thenReturn(Optional.of(new SessionRef(9, ID)));
    when(users.findByIdForUpdate(ID))
        .thenAnswer(i -> {
          uow.assertActive("verrou du compte");
          return Optional.of(Users.camille());
        });
    when(sessions.lock(9))
        .thenAnswer(i -> {
          uow.assertActive("verrou de la session");
          return Optional.of(session);
        });
  }

  @Test
  @DisplayName("SC-MOB-021 ouverture : compte verrouillé, puis empreinte seule enregistrée")
  void open() {
    User camille = Users.camille();
    when(users.findByLoginEmail(LOGIN.email())).thenReturn(Optional.of(camille));
    when(hasher.matches(any(), any())).thenReturn(true);
    when(users.findByIdForUpdate(ID)).thenReturn(Optional.of(camille));

    SessionResult r = service.open(LOGIN);

    assertThat(r.token()).isEqualTo("jeton.d.acces");
    assertThat(r.refreshToken()).isEqualTo(NEXT);
    assertThat(r.refreshExpiresAt()).isEqualTo(SECOND.plus(Duration.ofDays(60)));
    assertThat(r.user().id()).isEqualTo(4);
    assertThat(r.toString()).doesNotContain(NEXT).doesNotContain("jeton.d.acces");
    InOrder order = inOrder(users, sessions);
    order.verify(users).findByIdForUpdate(ID);
    order.verify(sessions).insert(RefreshSession.open(ID, PASSWORD_HASH, NEXT_HASH, SECOND));
  }

  @Test
  @DisplayName("SC-MOB-025 mot de passe changé depuis sa vérification : aucune session ouverte")
  void openAfterPasswordChange() {
    when(users.findByLoginEmail(LOGIN.email())).thenReturn(Optional.of(Users.camille()));
    when(hasher.matches(any(), any())).thenReturn(true);
    when(users.findByIdForUpdate(ID))
        .thenReturn(Optional.of(Users.camille().withPassword(new HashedPassword("$2y$04$x"))));

    assertThatThrownBy(() -> service.open(LOGIN)).isInstanceOf(InvalidCredentialsException.class);
    verifyNoInteractions(sessions);
  }

  @Test
  @DisplayName("SC-MOB-021 identifiants faux : même refus que le web, aucun accès aux sessions")
  void openRefused() {
    when(users.findByLoginEmail(LOGIN.email())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.open(LOGIN)).isInstanceOf(InvalidCredentialsException.class);
    verify(hasher).verifyAgainstDummy(any());
    verifyNoInteractions(sessions);
    assertThat(uow.transactions).isZero();
  }

  @Test
  @DisplayName("SC-MOB-022 renouvellement : verrou du compte, puis de la session, puis rotation")
  void renew() {
    stored(session(PRESENTED_HASH));

    SessionResult r = service.renew(PRESENTED);

    assertThat(r.refreshToken()).isEqualTo(NEXT);
    assertThat(r.refreshExpiresAt()).isEqualTo(SECOND.plus(Duration.ofDays(60)));
    InOrder order = inOrder(users, sessions);
    order.verify(sessions).findByToken(PRESENTED_HASH);
    order.verify(users).findByIdForUpdate(ID);
    order.verify(sessions).lock(9);
    ArgumentCaptor<RefreshSession> saved = ArgumentCaptor.forClass(RefreshSession.class);
    order.verify(sessions).rotate(org.mockito.ArgumentMatchers.eq(9L), saved.capture());
    assertThat(saved.getValue().current()).isEqualTo(NEXT_HASH);
    assertThat(saved.getValue().previous()).contains(PRESENTED_HASH);
  }

  @Test
  @DisplayName("SC-MOB-024 réutilisation : révocation validée, le refus n'est levé qu'ensuite")
  void reuseIsCommitted() {
    stored(session(new Fingerprint("autre")));
    org.mockito.Mockito.doAnswer(
            i -> {
              uow.assertActive("révocation");
              return null;
            })
        .when(sessions)
        .revoke(anyLong(), any());

    assertThatThrownBy(() -> service.renew(PRESENTED))
        .isInstanceOf(InvalidRefreshTokenException.class)
        .hasMessage(null);

    verify(sessions).revoke(9, SECOND);
    verify(sessions, never()).rotate(anyLong(), any());
    assertThat(uow.completed).as("transaction terminée sans exception").isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "x", "jeton.d.acces"})
  @DisplayName("SC-MOB-027 jeton mal formé : aucun accès à la base")
  void malformed(String raw) {
    assertThatThrownBy(() -> service.renew(raw)).isInstanceOf(InvalidRefreshTokenException.class);
    service.close(raw);

    verifyNoInteractions(users, sessions);
    assertThat(uow.transactions).isZero();
  }

  @Test
  @DisplayName("SC-MOB-027 jeton inconnu : une seule lecture, aucun verrou ni transaction")
  void unknown() {
    when(sessions.findByToken(any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.renew(PRESENTED))
        .isInstanceOf(InvalidRefreshTokenException.class);

    verify(sessions).findByToken(PRESENTED_HASH);
    verifyNoMoreInteractions(sessions);
    verifyNoInteractions(users);
    assertThat(uow.transactions).isZero();
  }

  @Test
  @DisplayName("SC-MOB-027 compte ou session disparus entre la recherche et le verrou : refus")
  void vanished() {
    when(sessions.findByToken(PRESENTED_HASH)).thenReturn(Optional.of(new SessionRef(9, ID)));
    when(users.findByIdForUpdate(ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.renew(PRESENTED))
        .isInstanceOf(InvalidRefreshTokenException.class);

    when(users.findByIdForUpdate(ID)).thenReturn(Optional.of(Users.camille()));
    when(sessions.lock(9)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.renew(PRESENTED))
        .isInstanceOf(InvalidRefreshTokenException.class);

    verify(sessions, never()).rotate(anyLong(), any());
  }

  @Test
  @DisplayName("SC-MOB-026 déconnexion : la session du jeton est révoquée")
  void close() {
    when(sessions.findByToken(PRESENTED_HASH)).thenReturn(Optional.of(new SessionRef(9, ID)));

    service.close(PRESENTED);

    verify(sessions).revoke(9, SECOND);
  }

  @Test
  @DisplayName("SC-MOB-028 purge : sessions finies depuis 30 jours, par lot, dans une transaction")
  void purge() {
    when(sessions.purgeEndedBefore(any(), anyInt()))
        .thenAnswer(i -> {
          uow.assertActive("purge");
          return 7;
        });

    assertThat(service.purge(50)).isEqualTo(7);
    verify(sessions).purgeEndedBefore(SECOND.minus(Duration.ofDays(30)), 50);
  }
}

package com.taskora.identity.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.identity.application.port.in.ResetPasswordCommand;
import com.taskora.identity.application.port.out.LegacyUserProjectionPort;
import com.taskora.identity.application.port.out.LinkTokenPort;
import com.taskora.identity.application.port.out.OutboxPort;
import com.taskora.identity.application.port.out.PasswordHasherPort;
import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.exception.InvalidCurrentPasswordException;
import com.taskora.identity.domain.exception.LinkRejectedException;
import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.domain.model.ProfileUpdate;
import com.taskora.identity.domain.model.UserId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** SC-MOB-025 : tout changement de mot de passe révoque les sessions, dans sa transaction. */
class PasswordChangeRevokesSessionsTest {
  private static final Instant NOW = Instant.parse("2027-01-01T10:00:00Z");
  private static final UserId ID = new UserId(4);

  private final UserRepositoryPort users = mock(UserRepositoryPort.class);
  private final PasswordHasherPort hasher = mock(PasswordHasherPort.class);
  private final LegacyUserProjectionPort projection = mock(LegacyUserProjectionPort.class);
  private final LinkTokenPort links = mock(LinkTokenPort.class);
  private final RefreshSessionRepositoryPort sessions = mock(RefreshSessionRepositoryPort.class);
  private final FakeUnitOfWork uow = new FakeUnitOfWork();
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final ProfileService profile =
      new ProfileService(users, hasher, projection, mock(OutboxPort.class), sessions, uow, clock);
  private final PasswordResetService reset =
      new PasswordResetService(users, hasher, projection, links, sessions, uow, clock);

  @BeforeEach
  void setUp() {
    when(users.findByIdForUpdate(ID)).thenReturn(Optional.of(Users.camille()));
    when(users.findByEmail(any())).thenReturn(Optional.of(Users.camille()));
    when(hasher.hash(any())).thenReturn(new HashedPassword("$2y$04$nouveau"));
    when(links.claimedResetEmail("jeton")).thenReturn(Optional.of("camille@exemple.fr"));
    when(links.isValidReset(any(), any(), any(), any())).thenReturn(true);
    doAnswer(
            i -> {
              uow.assertActive("révocation des sessions");
              return null;
            })
        .when(sessions)
        .revokeAll(any(), any());
  }

  private static ProfileUpdate update(Optional<String> name, Optional<String> newPassword) {
    return new ProfileUpdate(name, Optional.empty(), Optional.of("ancienmdp1"), newPassword);
  }

  @Test
  @DisplayName("SC-MOB-025 changement dans le profil : compte verrouillé, puis sessions révoquées")
  void profileChange() {
    when(hasher.matches(any(), any())).thenReturn(true);

    profile.update(ID, update(Optional.empty(), Optional.of("nouveaumdp1")));

    InOrder order = inOrder(users, sessions);
    order.verify(users).findByIdForUpdate(ID);
    order.verify(sessions).revokeAll(ID, NOW);
  }

  @Test
  @DisplayName("SC-MOB-025 nom seul, ou changement refusé : aucune session touchée")
  void otherProfileUpdates() {
    profile.update(ID, update(Optional.of("Camille M."), Optional.empty()));
    assertThatThrownBy(
            () -> profile.update(ID, update(Optional.empty(), Optional.of("nouveaumdp1"))))
        .isInstanceOf(InvalidCurrentPasswordException.class);

    verifyNoInteractions(sessions);
  }

  @Test
  @DisplayName("SC-MOB-025 lien : révocation après l'écriture, avant toute lecture sans verrou")
  void passwordReset() {
    when(users.replacePassword(any(), any(), any())).thenReturn(true);

    reset.reset(new ResetPasswordCommand("jeton", "nouveaumdp1"));

    InOrder order = inOrder(users, sessions);
    order.verify(users).replacePassword(any(), any(), any());
    order.verify(sessions).revokeAll(ID, NOW);
    order.verify(users).findById(ID);
  }

  @Test
  @DisplayName("SC-MOB-025 lien déjà servi : aucune session touchée")
  void lostReset() {
    assertThatThrownBy(() -> reset.reset(new ResetPasswordCommand("jeton", "nouveaumdp1")))
        .isInstanceOf(LinkRejectedException.class);

    verifyNoInteractions(sessions);
  }
}

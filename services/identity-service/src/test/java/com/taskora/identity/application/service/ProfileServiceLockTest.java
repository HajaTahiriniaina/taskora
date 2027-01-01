package com.taskora.identity.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.identity.application.port.out.LegacyUserProjectionPort;
import com.taskora.identity.application.port.out.OutboxPort;
import com.taskora.identity.application.port.out.PasswordHasherPort;
import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.exception.TokenRejectedException;
import com.taskora.identity.domain.model.ProfileUpdate;
import com.taskora.identity.domain.model.UserId;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-PROD-108 : la modification du profil lit le compte sous verrou, la lecture seule non. */
class ProfileServiceLockTest {
  private static final UserId ID = new UserId(4);
  private static final ProfileUpdate RENAME =
      new ProfileUpdate(
          Optional.of("Camille M."), Optional.empty(), Optional.empty(), Optional.empty());

  private UserRepositoryPort users;
  private LegacyUserProjectionPort projection;
  private OutboxPort outbox;
  private FakeUnitOfWork uow;
  private ProfileService service;

  @BeforeEach
  void setUp() {
    users = mock(UserRepositoryPort.class);
    projection = mock(LegacyUserProjectionPort.class);
    outbox = mock(OutboxPort.class);
    uow = new FakeUnitOfWork();
    service =
        new ProfileService(
            users,
            mock(PasswordHasherPort.class),
            projection,
            outbox,
            mock(RefreshSessionRepositoryPort.class),
            uow,
            Clock.systemUTC());
  }

  @Test
  @DisplayName("SC-PROD-108 update : findByIdForUpdate dans la transaction, jamais findById")
  void updateLocksTheAccount() {
    when(users.findByIdForUpdate(ID))
        .thenAnswer(inv -> {
          uow.assertActive("users.findByIdForUpdate");
          return Optional.of(Users.camille());
        });

    service.update(ID, RENAME);

    verify(users).findByIdForUpdate(ID);
    verify(users, never()).findById(any());
  }

  @Test
  @DisplayName("SC-PROD-108 update d'un compte disparu : même refus que la lecture, rien d'écrit")
  void updateUnknownAccount() {
    when(users.findByIdForUpdate(ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.update(ID, RENAME)).isInstanceOf(TokenRejectedException.class);

    verify(users, never()).update(any());
    verifyNoInteractions(projection, outbox);
  }

  @Test
  @DisplayName("SC-PROD-108 get : aucune prise de verrou")
  void getDoesNotLock() {
    when(users.findById(ID)).thenReturn(Optional.of(Users.camille()));

    service.get(ID);

    verify(users, never()).findByIdForUpdate(any());
  }
}

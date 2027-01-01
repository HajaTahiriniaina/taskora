package com.taskora.identity.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.identity.application.port.in.ResetPasswordCommand;
import com.taskora.identity.application.port.out.LegacyUserProjectionPort;
import com.taskora.identity.application.port.out.LinkTokenPort;
import com.taskora.identity.application.port.out.PasswordHasherPort;
import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.exception.LinkRejectedException;
import com.taskora.identity.domain.exception.PasswordTooLongException;
import com.taskora.identity.domain.exception.ValidationException;
import com.taskora.identity.domain.model.Email;
import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.domain.model.User;
import com.taskora.identity.domain.model.UserId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** SC-PROD-108 : nouveau mot de passe par lien. */
class PasswordResetServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-31T09:00:00Z");
  private static final Email CAMILLE = new Email("camille@exemple.fr");
  private static final HashedPassword OLD = new HashedPassword(Users.HASH);
  private static final HashedPassword NEXT = new HashedPassword("$2y$04$nouveau.hachage.de.test");

  private UserRepositoryPort users;
  private PasswordHasherPort hasher;
  private LegacyUserProjectionPort projection;
  private LinkTokenPort links;
  private FakeUnitOfWork uow;
  private PasswordResetService service;

  @BeforeEach
  void setUp() {
    users = mock(UserRepositoryPort.class);
    hasher = mock(PasswordHasherPort.class);
    projection = mock(LegacyUserProjectionPort.class);
    links = mock(LinkTokenPort.class);
    uow = new FakeUnitOfWork();
    service =
        new PasswordResetService(
            users,
            hasher,
            projection,
            links,
            mock(RefreshSessionRepositoryPort.class),
            uow,
            Clock.fixed(NOW, ZoneOffset.UTC));
    when(hasher.hash(any())).thenReturn(NEXT);
    when(links.claimedResetEmail("jeton")).thenReturn(Optional.of(CAMILLE.value()));
  }

  private void accountExists() {
    User camille = Users.camille();
    when(users.findByEmail(CAMILLE)).thenReturn(Optional.of(camille));
    when(users.findByLoginEmail(CAMILLE.value())).thenReturn(Optional.of(camille));
  }

  private void reset(String token, String password) {
    service.reset(new ResetPasswordCommand(token, password));
  }

  private long lookups() {
    return mockingDetails(users).getInvocations().stream()
        .filter(i -> List.of("findByEmail", "findByLoginEmail").contains(i.getMethod().getName()))
        .count();
  }

  @Test
  @DisplayName("SC-PROD-108 jeton valable : écriture conditionnée au hachage lu, puis projection")
  void nominal() {
    accountExists();
    when(links.isValidReset("jeton", CAMILLE, OLD, NOW)).thenReturn(true);
    when(users.replacePassword(new UserId(4), OLD, NEXT))
        .thenAnswer(inv -> {
          uow.assertActive("replacePassword");
          return true;
        });

    reset("jeton", "nouveaumdp1");

    verify(users).replacePassword(new UserId(4), OLD, NEXT);
    ArgumentCaptor<User> projected = ArgumentCaptor.forClass(User.class);
    verify(projection).upsert(projected.capture());
    assertThat(projected.getValue().id()).isEqualTo(new UserId(4));
    assertThat(projected.getValue().password()).isEqualTo(NEXT);
  }

  @Test
  @DisplayName("SC-PROD-108 course perdue (hachage déjà changé) → refus, aucune projection")
  void lostRace() {
    accountExists();
    when(links.isValidReset("jeton", CAMILLE, OLD, NOW)).thenReturn(true);
    when(users.replacePassword(any(), any(), any())).thenReturn(false);
    assertThatThrownBy(() -> reset("jeton", "nouveaumdp1"))
        .isInstanceOf(LinkRejectedException.class);
    verifyNoInteractions(projection);
  }

  @Test
  @DisplayName("SC-PROD-108 jeton faux : une recherche, une vérification, aucun bcrypt")
  void forgedToken() {
    accountExists();
    assertThatThrownBy(() -> reset("jeton", "nouveaumdp1"))
        .isInstanceOf(LinkRejectedException.class);
    assertThat(lookups()).isEqualTo(1);
    verify(links).isValidReset(eq("jeton"), eq(CAMILLE), eq(OLD), eq(NOW));
    verifyNoInteractions(hasher, projection);
    verify(users, never()).replacePassword(any(), any(), any());
  }

  @Test
  @DisplayName(
      "SC-PROD-108 compte inconnu : mêmes appels, vérification sur un hachage factice, aucun bcrypt")
  void unknownAccount() {
    // Même si la signature était jugée bonne, un compte inconnu reste refusé.
    when(links.isValidReset(any(), any(), any(), any())).thenReturn(true);
    assertThatThrownBy(() -> reset("jeton", "nouveaumdp1"))
        .isInstanceOf(LinkRejectedException.class);
    assertThat(lookups()).isEqualTo(1);
    ArgumentCaptor<HashedPassword> dummy = ArgumentCaptor.forClass(HashedPassword.class);
    verify(links).isValidReset(eq("jeton"), eq(CAMILLE), dummy.capture(), eq(NOW));
    assertThat(dummy.getValue().value()).isNotBlank();
    verifyNoInteractions(hasher, projection);
    verify(users, never()).replacePassword(any(), any(), any());
  }

  @Test
  @DisplayName("SC-PROD-108 jeton absent ou illisible → refus sans écriture")
  void unreadableToken() {
    for (String token : new String[] {null, "", "illisible"}) {
      assertThatThrownBy(() -> reset(token, "nouveaumdp1"))
          .isInstanceOf(LinkRejectedException.class);
    }
    verifyNoInteractions(hasher, projection);
    verify(users, never()).replacePassword(any(), any(), any());
  }

  @Test
  @DisplayName("SC-PROD-108 mot de passe refusé avant tout examen du jeton ou du compte")
  void passwordFirst() {
    for (String password : new String[] {null, "court"}) {
      assertThatThrownBy(() -> reset("jeton", password))
          .isInstanceOf(ValidationException.class)
          .hasMessage("Le mot de passe doit contenir au moins 8 caractères.");
    }
    assertThatThrownBy(() -> reset("jeton", "a".repeat(4097)))
        .isInstanceOf(PasswordTooLongException.class);
    verifyNoInteractions(users, hasher, projection, links);
  }
}

package com.taskora.identity.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.identity.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.identity.application.port.in.RegisterUserCommand;
import com.taskora.identity.application.port.out.LegacyUserProjectionPort;
import com.taskora.identity.application.port.out.LinkTokenPort;
import com.taskora.identity.application.port.out.OutboxPort;
import com.taskora.identity.application.port.out.PasswordHasherPort;
import com.taskora.identity.application.port.out.TokenIssuerPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.exception.EmailAlreadyUsedException;
import com.taskora.identity.domain.exception.InvitationRequiredException;
import com.taskora.identity.domain.exception.PasswordTooLongException;
import com.taskora.identity.domain.exception.ValidationException;
import com.taskora.identity.domain.model.Email;
import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.domain.model.NewUser;
import com.taskora.identity.domain.model.RegistrationMode;
import com.taskora.identity.domain.model.User;
import com.taskora.identity.domain.model.UserId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.SplittableRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-PROD-101 à 104 : contrôle du jeton d'inscription dans le cas d'utilisation. */
class RegisterUserInvitationTest {
  private static final Instant NOW = Instant.parse("2026-12-31T09:00:00Z");
  private static final Email CAMILLE = new Email("camille@exemple.test");

  private UserRepositoryPort users;
  private PasswordHasherPort hasher;
  private TokenIssuerPort tokens;
  private LegacyUserProjectionPort projection;
  private OutboxPort outbox;
  private DeliverPendingMessagesUseCase delivery;
  private LinkTokenPort links;

  @BeforeEach
  void setUp() {
    users = mock(UserRepositoryPort.class);
    hasher = mock(PasswordHasherPort.class);
    tokens = mock(TokenIssuerPort.class);
    projection = mock(LegacyUserProjectionPort.class);
    outbox = mock(OutboxPort.class);
    delivery = mock(DeliverPendingMessagesUseCase.class);
    links = mock(LinkTokenPort.class);
    when(hasher.hash(any())).thenReturn(new HashedPassword(Users.HASH));
    when(tokens.issue(any())).thenReturn("jeton.de.test");
    when(delivery.deliverNow(any())).thenReturn(true);
    when(users.insert(any()))
        .thenAnswer(inv -> {
          NewUser n = inv.getArgument(0);
          return User.rehydrate(
              new UserId(4),
              n.email(),
              n.name(),
              n.password(),
              n.avatarColor(),
              n.roles(),
              n.createdAt());
        });
  }

  private RegisterUserService service(RegistrationMode mode) {
    return new RegisterUserService(
        users,
        hasher,
        tokens,
        projection,
        outbox,
        new FakeUnitOfWork(),
        delivery,
        Clock.fixed(NOW, ZoneOffset.UTC),
        ZoneId.of("Europe/Paris"),
        new SplittableRandom(7),
        mode,
        links);
  }

  private static RegisterUserCommand command(String inviteToken) {
    return new RegisterUserCommand("Camille", " Camille@Exemple.TEST ", "motdepasse", inviteToken);
  }

  @ParameterizedTest(name = "jeton {0}")
  @NullSource
  @ValueSource(strings = {"", "refuse.parLePort"})
  @DisplayName("SC-PROD-101 / 103 invitation : sans jeton valable, refus avant toute lecture")
  void refusedBeforeAnyAccess(String token) {
    assertThatThrownBy(() -> service(RegistrationMode.INVITATION).register(command(token)))
        .isInstanceOf(InvitationRequiredException.class);
    verifyNoInteractions(users, hasher, projection, outbox, delivery, tokens);
  }

  @Test
  @DisplayName("SC-PROD-102 invitation : jeton contrôlé sur l'e-mail normalisé, à l'heure courante")
  void acceptedWithValidToken() {
    when(links.isValidSignup("bon.jeton", CAMILLE, NOW)).thenReturn(true);
    assertThat(service(RegistrationMode.INVITATION).register(command("bon.jeton")).user().email())
        .isEqualTo("camille@exemple.test");
    verify(links).isValidSignup("bon.jeton", CAMILLE, NOW);
  }

  @Test
  @DisplayName("SC-PROD-102 invitation : jeton valable mais compte existant → 409")
  void validTokenExistingAccount() {
    when(links.isValidSignup("bon.jeton", CAMILLE, NOW)).thenReturn(true);
    when(users.existsByEmail(CAMILLE)).thenReturn(true);
    assertThatThrownBy(() -> service(RegistrationMode.INVITATION).register(command("bon.jeton")))
        .isInstanceOf(EmailAlreadyUsedException.class);
    verifyNoInteractions(projection, outbox, delivery, tokens);
  }

  @Test
  @DisplayName("SC-PROD-101 les 400 de nom, e-mail et mot de passe passent avant le 403")
  void formBeforeInvitation() {
    RegisterUserService service = service(RegistrationMode.INVITATION);
    assertThatThrownBy(() ->
            service.register(
                new RegisterUserCommand(" ", "camille@exemple.test", "motdepasse", null)))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Le champ \"name\" est obligatoire.");
    assertThatThrownBy(() ->
            service.register(
                new RegisterUserCommand("Camille", "pas-un-email", "motdepasse", null)))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Adresse e-mail invalide.");
    assertThatThrownBy(() ->
            service.register(
                new RegisterUserCommand("Camille", "camille@exemple.test", "court", null)))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Le mot de passe doit contenir au moins 8 caractères.");
    assertThatThrownBy(() ->
            service.register(
                new RegisterUserCommand("Camille", "camille@exemple.test", "a".repeat(4097), null)))
        .isInstanceOf(PasswordTooLongException.class);
    verifyNoInteractions(users, hasher);
  }

  @ParameterizedTest(name = "jeton {0}")
  @NullSource
  @ValueSource(strings = {"", "nimporte.quoi"})
  @DisplayName("SC-PROD-104 public : inscription sans contrôle de jeton")
  void publicModeIgnoresToken(String token) {
    assertThat(service(RegistrationMode.PUBLIC).register(command(token)).user().id()).isEqualTo(4);
    verifyNoInteractions(links);
  }

  @Test
  @DisplayName("SC-PROD-104 le constructeur à trois arguments de la commande reste utilisable")
  void threeArgumentCommand() {
    RegisterUserCommand command =
        new RegisterUserCommand("Camille", "camille@exemple.test", "motdepasse");
    assertThat(command.inviteToken()).isNull();
  }
}

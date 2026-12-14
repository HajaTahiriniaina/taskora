package com.taskora.attachment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.taskora.attachment.application.port.in.AuthenticatedUser;
import com.taskora.attachment.application.port.out.TokenVerifierPort;
import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.application.port.out.UserDirectoryPort.MatchedUser;
import com.taskora.attachment.application.port.out.VerifiedToken;
import com.taskora.attachment.domain.exception.TokenRejectedException;
import com.taskora.attachment.domain.exception.TokenRejection;
import com.taskora.attachment.domain.model.UserSummaryRow;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * SC-ATTACH-039 (B-ADR-2 repris, M1 de la revue) : la décision d'authentification est prise par
 * {@code AuthenticatedUserResolver} ; ports simulés. {@code uid} et {@code username} ensemble : une
 * seule lecture, {@code findByIdMatching} ; {@code uid} seul : {@code findById} ; {@code username}
 * seul : {@code findByEmail} ; rien : {@code NO_USERNAME} sans lecture.
 */
@ExtendWith(MockitoExtension.class)
class AuthenticatedUserResolverTest {
  private static final UserSummaryRow ALICE =
      new UserSummaryRow(1, "alice@exemple.test", "Alice Martin", "#6366f1");
  private static final UserSummaryRow BOB =
      new UserSummaryRow(2, "bruno@exemple.test", "Bruno Admin", "#ef4444");

  @Mock private TokenVerifierPort tokens;
  @Mock private UserDirectoryPort users;

  private AuthenticatedUser resolve(Integer uid, String username) {
    when(tokens.verify("jeton")).thenReturn(new VerifiedToken(uid, username));
    return new AuthenticatedUserResolver(tokens, users).resolve("jeton");
  }

  private void assertRejected(Integer uid, String username, TokenRejection expected) {
    assertThatThrownBy(() -> resolve(uid, username))
        .isInstanceOfSatisfying(
            TokenRejectedException.class, e -> assertThat(e.rejection()).isEqualTo(expected))
        .hasMessage(expected.message());
  }

  @Test
  @DisplayName("SC-ATTACH-039 - jeton identity (uid + username cohérents) : compte par uid")
  void identityToken() {
    when(users.findByIdMatching(1L, "alice@exemple.test"))
        .thenReturn(Optional.of(new MatchedUser(ALICE, true)));

    AuthenticatedUser u = resolve(1, "alice@exemple.test");

    assertThat(u).isEqualTo(new AuthenticatedUser(1L, "alice@exemple.test"));
    verify(users).findByIdMatching(1L, "alice@exemple.test");
    verifyNoMoreInteractions(users);
  }

  @Test
  @DisplayName("SC-ATTACH-039 - e-mail renvoyé relu en base, jamais pris dans le jeton")
  void emailComesFromDirectory() {
    when(users.findByIdMatching(1L, "ALICE@Exemple.test  "))
        .thenReturn(Optional.of(new MatchedUser(ALICE, true)));

    assertThat(resolve(1, "ALICE@Exemple.test  ").email()).isEqualTo("alice@exemple.test");
  }

  @Test
  @DisplayName("SC-ATTACH-039 - jeton Symfony (sans uid) : compte par username")
  void symfonyToken() {
    when(users.findByEmail("alice@exemple.test")).thenReturn(Optional.of(ALICE));

    AuthenticatedUser u = resolve(null, "alice@exemple.test");

    assertThat(u).isEqualTo(new AuthenticatedUser(1L, "alice@exemple.test"));
    verify(users).findByEmail("alice@exemple.test");
    verifyNoMoreInteractions(users);
  }

  @Test
  @DisplayName("SC-ATTACH-039 - uid seul (sans username) : compte par uid")
  void uidOnly() {
    when(users.findById(2L)).thenReturn(Optional.of(BOB));

    assertThat(resolve(2, null)).isEqualTo(new AuthenticatedUser(2L, "bruno@exemple.test"));
    verify(users).findById(2L);
    verifyNoMoreInteractions(users);
  }

  @Test
  @DisplayName("SC-ATTACH-039 - uid et username incohérents : INVALID (Invalid JWT Token)")
  void incoherent() {
    when(users.findByIdMatching(1L, "bruno@exemple.test"))
        .thenReturn(Optional.of(new MatchedUser(ALICE, false)));

    assertRejected(1, "bruno@exemple.test", TokenRejection.INVALID);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 - quand uid et username sont présents, uid prime : "
          + "pas de recherche par e-mail")
  void uidTakesPrecedenceOverUsername() {
    when(users.findByIdMatching(1L, "bruno@exemple.test"))
        .thenReturn(Optional.of(new MatchedUser(ALICE, false)));

    assertRejected(1, "bruno@exemple.test", TokenRejection.INVALID);
    verify(users, org.mockito.Mockito.never()).findByEmail(anyString());
    verify(users, org.mockito.Mockito.never()).findById(anyLong());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 - uid et username, compte disparu : "
          + "UNKNOWN_ACCOUNT (Invalid credentials.)")
  void vanishedAccountWithBothClaims() {
    when(users.findByIdMatching(42L, "alice@exemple.test")).thenReturn(Optional.empty());

    assertRejected(42, "alice@exemple.test", TokenRejection.UNKNOWN_ACCOUNT);
  }

  @Test
  @DisplayName("SC-ATTACH-039 - uid seul inconnu : UNKNOWN_ACCOUNT")
  void vanishedAccountByUid() {
    when(users.findById(42L)).thenReturn(Optional.empty());

    assertRejected(42, null, TokenRejection.UNKNOWN_ACCOUNT);
  }

  @Test
  @DisplayName("SC-ATTACH-039 - username seul inconnu : UNKNOWN_ACCOUNT")
  void vanishedAccountByUsername() {
    when(users.findByEmail("disparu@exemple.test")).thenReturn(Optional.empty());

    assertRejected(null, "disparu@exemple.test", TokenRejection.UNKNOWN_ACCOUNT);
  }

  @Test
  @DisplayName("SC-ATTACH-039 - ni uid ni username : NO_USERNAME, annuaire non lu")
  void noIdentity() {
    assertRejected(null, null, TokenRejection.NO_USERNAME);
    verifyNoInteractions(users);
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(
      value = TokenRejection.class,
      names = {"NOT_FOUND", "INVALID", "EXPIRED"})
  @DisplayName("SC-ATTACH-039 - refus du vérificateur propagé tel quel, annuaire non lu")
  void verifierRejectionPropagated(TokenRejection rejection) {
    when(tokens.verify(any())).thenThrow(new TokenRejectedException(rejection));

    assertThatThrownBy(() -> new AuthenticatedUserResolver(tokens, users).resolve("jeton"))
        .isInstanceOfSatisfying(
            TokenRejectedException.class, e -> assertThat(e.rejection()).isEqualTo(rejection))
        .hasMessage(rejection.message());
    verifyNoInteractions(users);
  }

  @Test
  @DisplayName("SC-ATTACH-039 - messages Lexik exacts des motifs existants")
  void lexikMessages() {
    assertThat(TokenRejection.NOT_FOUND.message()).isEqualTo("JWT Token not found");
    assertThat(TokenRejection.INVALID.message()).isEqualTo("Invalid JWT Token");
    assertThat(TokenRejection.EXPIRED.message()).isEqualTo("Expired JWT Token");
    assertThat(TokenRejection.NO_USERNAME.message())
        .isEqualTo("Unable to find key \"username\" in the token payload.");
    assertThat(TokenRejection.UNKNOWN_ACCOUNT.message()).isEqualTo("Invalid credentials.");
  }
}

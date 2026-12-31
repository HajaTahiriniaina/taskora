package com.taskora.board.application.service;

import com.taskora.board.application.port.in.IssueSignupLinkUseCase;
import com.taskora.board.application.port.out.SignupTokenPort;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Seules les adresses de TASKORA_INVITERS reçoivent un jeton, comparées sans casse ni espaces. */
public class SignupTokenService implements IssueSignupLinkUseCase {
  private static final Duration LIFETIME = Duration.ofDays(7);

  private final Set<String> inviters;
  private final SignupTokenPort tokens;
  private final Clock clock;

  /**
   * Assemble le cas d'utilisation.
   *
   * @param inviters adresses autorisées (les vides sont ignorées)
   * @param tokens émission
   * @param clock horloge
   */
  public SignupTokenService(List<String> inviters, SignupTokenPort tokens, Clock clock) {
    this.inviters =
        inviters.stream()
            .map(SignupTokenService::normalize)
            .filter(address -> !address.isEmpty())
            .collect(Collectors.toUnmodifiableSet());
    this.tokens = tokens;
    this.clock = clock;
  }

  @Override
  public Optional<String> issue(String callerEmail, String invitedEmail) {
    if (!inviters.contains(normalize(callerEmail))) {
      return Optional.empty();
    }
    return tokens.issue(invitedEmail, clock.instant().plus(LIFETIME));
  }

  private static String normalize(String address) {
    return address.strip().toLowerCase(Locale.ROOT);
  }
}

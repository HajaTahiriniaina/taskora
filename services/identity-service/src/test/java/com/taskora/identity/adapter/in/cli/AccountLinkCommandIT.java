package com.taskora.identity.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.IdentityServiceApplication;
import com.taskora.identity.adapter.in.scheduling.OutboxRelayScheduler;
import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.AppArgs;
import com.taskora.identity.support.Json;
import com.taskora.identity.support.LinkTokenForge;
import com.taskora.identity.support.MariaDbContainerSupport;
import com.taskora.identity.support.TestKeys;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringApplicationHook;
import org.springframework.boot.SpringApplicationRunListener;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * SC-PROD-107 : {@code --identity.invite} et {@code --identity.reset-link}, lancées par {@code
 * launch} contre la base du service en marche ; le lien affiché est joué sur son API.
 */
@ExtendWith(OutputCaptureExtension.class)
class AccountLinkCommandIT extends ApiTestBase {
  private static final String BASE_URL = "https://taskora.exemple.test";
  private static final String EMAIL = "camille@exemple.test";
  private static final Pattern INVITE =
      Pattern.compile(
          Pattern.quote(BASE_URL + "/register#invite=") + "([A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+)");
  private static final Pattern RESET =
      Pattern.compile(
          Pattern.quote(BASE_URL + "/reset-password#token=") + "([A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+)");
  private static final long DAY = 86_400;

  @DynamicPropertySource
  static void invitationMode(DynamicPropertyRegistry r) {
    r.add("TASKORA_REGISTRATION", () -> "invitation");
    r.add("SIGNUP_INVITE_SECRET", () -> LinkTokenForge.SECRET);
  }

  private record Run(OptionalInt exit, String out, String err, List<Boolean> relayScheduled) {
    String all() {
      return out + err;
    }
  }

  private static List<String> settings(String mode, String secret, String publicUrl) {
    List<String> args = new ArrayList<>();
    args.add("--TASKORA_REGISTRATION=" + mode);
    args.add("--SIGNUP_INVITE_SECRET=" + secret);
    if (publicUrl != null) {
      args.add("--TASKORA_PUBLIC_URL=" + publicUrl);
    }
    return args;
  }

  private static List<String> nominal() {
    return settings("invitation", LinkTokenForge.SECRET, BASE_URL);
  }

  /** Lance la commande, les deux ports du service étant déjà pris par le test. */
  private static Run run(CapturedOutput output, List<String> settings, String... command)
      throws IOException {
    try (ServerSocket http = new ServerSocket(0);
        ServerSocket management = new ServerSocket(0)) {
      List<String> args = AppArgs.base();
      args.add("--server.port=" + http.getLocalPort());
      args.add("--management.server.port=" + management.getLocalPort());
      args.addAll(settings);
      args.addAll(List.of(command));

      List<Boolean> relay = new ArrayList<>();
      SpringApplicationHook hook =
          application ->
              new SpringApplicationRunListener() {
                @Override
                public void started(
                    ConfigurableApplicationContext context, java.time.Duration timeTaken) {
                  relay.add(context.getBeanNamesForType(OutboxRelayScheduler.class).length > 0);
                }
              };
      int outBefore = output.getOut().length();
      int errBefore = output.getErr().length();
      AtomicReference<OptionalInt> exit = new AtomicReference<>();
      Runnable launch =
          () -> exit.set(IdentityServiceApplication.launch(args.toArray(String[]::new)));
      SpringApplication.withHook(hook, launch);
      return new Run(
          exit.get(),
          output.getOut().substring(outBefore),
          output.getErr().substring(errBefore),
          relay);
    }
  }

  private static void assertNoSecret(Run run) {
    assertThat(run.all())
        .doesNotContain(LinkTokenForge.SECRET)
        .doesNotContain(AppArgs.CLAIM_SECRET)
        .doesNotContain(TestKeys.shared().passphrase())
        .doesNotContain(MariaDbContainerSupport.IDENTITY_PASSWORD)
        .doesNotContain("$2y$");
  }

  /** Code 0, un seul lien, sur la sortie standard et hors des lignes de journal. */
  private static String linkToken(Run run, Pattern pattern) {
    assertThat(run.exit()).as("sortie = %s", run.all()).isEqualTo(OptionalInt.of(0));
    Matcher m = pattern.matcher(run.out());
    assertThat(m.find()).as("lien affiché sur la sortie standard : %s", run.all()).isTrue();
    String token = m.group(1);
    assertThat(run.all().split(Pattern.quote(token), -1)).as("jeton écrit une fois").hasSize(2);
    assertThat(run.out().lines().filter(l -> l.contains(token)))
        .singleElement()
        .satisfies(
            line -> assertThat(line).doesNotContainPattern("\\b(TRACE|DEBUG|INFO|WARN|ERROR)\\b"));
    assertThat(run.relayScheduled()).as("relais non planifié").containsExactly(false);
    assertNoSecret(run);
    return token;
  }

  private static void assertFailed(Run run) {
    assertThat(run.exit()).as("sortie = %s", run.all()).isEqualTo(OptionalInt.of(1));
    assertThat(run.all()).doesNotContain("#invite=").doesNotContain("#token=");
    assertNoSecret(run);
  }

  private static void assertExpiresIn(String token, long seconds, long before) {
    long x = LinkTokenForge.claims(token).get("x").asLong();
    assertThat(x).isBetween(before + seconds, Instant.now().getEpochSecond() + seconds);
  }

  private MvcResult registerInvited(String token) throws Exception {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("name", "Camille");
    body.put("email", EMAIL);
    body.put("password", "motdepasse");
    body.put("inviteToken", token);
    return postJson("/api/auth/register", Json.write(body));
  }

  @Test
  @DisplayName(
      "SC-PROD-107 invitation puis nouveau mot de passe : les deux liens affichés fonctionnent")
  void linksWork(CapturedOutput output) throws Exception {
    long before = Instant.now().getEpochSecond();
    Run invite = run(output, nominal(), "--identity.invite= Camille@Exemple.TEST ");
    String signup = linkToken(invite, INVITE);
    assertThat(LinkTokenForge.claims(signup).get("p").asString()).isEqualTo("signup");
    assertThat(LinkTokenForge.claims(signup).get("e").asString()).isEqualTo(EMAIL);
    assertExpiresIn(signup, 7 * DAY, before);
    assertThat(registerInvited(signup).getResponse().getStatus()).isEqualTo(201);

    before = Instant.now().getEpochSecond();
    Run resetLink = run(output, nominal(), "--identity.reset-link=Camille@EXEMPLE.test");
    String reset = linkToken(resetLink, RESET);
    assertThat(LinkTokenForge.claims(reset).get("e").asString()).isEqualTo(EMAIL);
    assertExpiresIn(reset, 3600, before);
    MvcResult done =
        postJson(
            "/api/auth/password-reset",
            "{\"token\":\"" + reset + "\",\"password\":\"nouveaumdp1\"}");
    assertThat(done.getResponse().getStatus()).as(body(done)).isEqualTo(204);
    assertThat(login(EMAIL, "nouveaumdp1").getResponse().getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("SC-PROD-107 barre finale de TASKORA_PUBLIC_URL tolérée ; mode public avec secret")
  void trailingSlashAndPublicMode(CapturedOutput output) throws Exception {
    Run r =
        run(
            output,
            settings("public", LinkTokenForge.SECRET, BASE_URL + "/"),
            "--identity.invite=" + EMAIL);
    linkToken(r, INVITE);
    assertThat(r.out()).doesNotContain(BASE_URL + "//");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "--spring.main.web-application-type=servlet",
        "--spring.main.webApplicationType=servlet"
      })
  @DisplayName("SC-PROD-107 commande : un type web demandé en argument n'ouvre aucun port")
  void webTypeArgumentIgnored(String override, CapturedOutput output) throws Exception {
    linkToken(run(output, nominal(), "--identity.invite=" + EMAIL, override), INVITE);
  }

  @Test
  @DisplayName("SC-PROD-107 commande : un type web en propriété système n'ouvre aucun port")
  void webTypeSystemPropertyIgnored(CapturedOutput output) throws Exception {
    String key = "spring.main.web-application-type";
    String previous = System.getProperty(key);
    System.setProperty(key, "servlet");
    try {
      linkToken(run(output, nominal(), "--identity.invite=" + EMAIL), INVITE);
    } finally {
      if (previous == null) {
        System.clearProperty(key);
      } else {
        System.setProperty(key, previous);
      }
    }
  }

  static Stream<Arguments> failures() {
    List<String> ok = nominal();
    return Stream.of(
        Arguments.of("adresse invalide (invite)", ok, List.of("--identity.invite=pas-un-email")),
        Arguments.of("adresse invalide (reset)", ok, List.of("--identity.reset-link=pas-un-email")),
        Arguments.of("adresse vide", ok, List.of("--identity.invite=")),
        Arguments.of("adresse absente (invite)", ok, List.of("--identity.invite")),
        Arguments.of("adresse absente (reset)", ok, List.of("--identity.reset-link")),
        Arguments.of("compte inconnu", ok, List.of("--identity.reset-link=inconnu@exemple.test")),
        Arguments.of(
            "TASKORA_PUBLIC_URL absente",
            settings("invitation", LinkTokenForge.SECRET, null),
            List.of("--identity.invite=" + EMAIL)),
        Arguments.of(
            "TASKORA_PUBLIC_URL vide",
            settings("invitation", LinkTokenForge.SECRET, ""),
            List.of("--identity.invite=" + EMAIL)),
        Arguments.of(
            "TASKORA_PUBLIC_URL sans schéma",
            settings("invitation", LinkTokenForge.SECRET, "taskora.exemple.test"),
            List.of("--identity.invite=" + EMAIL)),
        Arguments.of(
            "TASKORA_PUBLIC_URL ftp",
            settings("invitation", LinkTokenForge.SECRET, "ftp://taskora.exemple.test"),
            List.of("--identity.invite=" + EMAIL)),
        Arguments.of(
            "public sans secret (invite)",
            settings("public", "", BASE_URL),
            List.of("--identity.invite=" + EMAIL)),
        Arguments.of("option mal écrite (invites)", ok, List.of("--identity.invites=" + EMAIL)),
        Arguments.of(
            "option mal écrite (reset-links)", ok, List.of("--identity.reset-links=" + EMAIL)),
        Arguments.of(
            "invite et reset-link",
            ok,
            List.of("--identity.invite=" + EMAIL, "--identity.reset-link=" + EMAIL)),
        Arguments.of(
            "invite et outbox-drain",
            ok,
            List.of("--identity.invite=" + EMAIL, "--identity.outbox-drain")),
        Arguments.of(
            "invite et legacy-import",
            ok,
            List.of("--identity.invite=" + EMAIL, "--identity.legacy-import=verify")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("failures")
  @DisplayName("SC-PROD-107 code 1, aucun lien, aucun port ouvert")
  void commandFails(
      String label, List<String> settings, List<String> command, CapturedOutput output)
      throws IOException {
    assertFailed(run(output, settings, command.toArray(String[]::new)));
    assertThat(count("SELECT COUNT(*) FROM identity.user_account")).isZero();
  }

  @Test
  @DisplayName("SC-PROD-107 public sans secret : pas de lien de mot de passe non plus")
  void resetWithoutSecret(CapturedOutput output) throws Exception {
    assertThat(registerInvited(signupToken()).getResponse().getStatus()).isEqualTo(201);
    assertFailed(run(output, settings("public", "", BASE_URL), "--identity.reset-link=" + EMAIL));
  }

  @Test
  @DisplayName("SC-PROD-107 inviter un compte existant : code 1, renvoi à --identity.reset-link")
  void inviteExistingAccount(CapturedOutput output) throws Exception {
    assertThat(registerInvited(signupToken()).getResponse().getStatus()).isEqualTo(201);
    Run r = run(output, nominal(), "--identity.invite= CAMILLE@exemple.test");
    assertFailed(r);
    assertThat(r.all()).contains("--identity.reset-link");
  }

  private static String signupToken() {
    return LinkTokenForge.signup(
        LinkTokenForge.SECRET, EMAIL, CLOCK.instant().getEpochSecond() + 600);
  }
}

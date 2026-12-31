package com.taskora.identity.adapter.in.cli;

import com.taskora.identity.application.port.in.CreateAccountLinkUseCase;
import com.taskora.identity.domain.exception.EmailAlreadyUsedException;
import com.taskora.identity.domain.exception.UnknownAccountException;
import com.taskora.identity.domain.exception.ValidationException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.function.UnaryOperator;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;

/**
 * Commandes {@code --identity.invite=ADRESSE} et {@code --identity.reset-link=ADRESSE} (P-ADR-2
 * point 5) : le lien sur la sortie standard, code 0 ; sinon un message sans adresse ni valeur sur
 * la sortie d'erreur, code 1.
 */
public class AccountLinkRunner implements ApplicationRunner, ExitCodeGenerator {
  public static final String INVITE_OPTION = "identity.invite";
  public static final String RESET_OPTION = "identity.reset-link";

  private final CreateAccountLinkUseCase links;
  private final String publicUrl;
  private final boolean secretDefined;
  private int exitCode;

  public AccountLinkRunner(
      CreateAccountLinkUseCase links, @Nullable String publicUrl, boolean secretDefined) {
    this.links = links;
    this.publicUrl = publicUrl == null ? "" : publicUrl;
    this.secretDefined = secretDefined;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (args.containsOption(INVITE_OPTION)) {
      print(args.getOptionValues(INVITE_OPTION), "/register#invite=", links::signupToken);
    } else if (args.containsOption(RESET_OPTION)) {
      print(args.getOptionValues(RESET_OPTION), "/reset-password#token=", links::resetToken);
    }
  }

  @Override
  public int getExitCode() {
    return exitCode;
  }

  private void print(@Nullable List<String> values, String path, UnaryOperator<String> tokenFor) {
    String base = baseUrl(publicUrl);
    if (!secretDefined) {
      fail("SIGNUP_INVITE_SECRET n'est pas défini : aucun lien possible.");
    } else if (base == null) {
      fail("TASKORA_PUBLIC_URL doit être une URL http(s) absolue.");
    } else if (values == null || values.size() != 1) {
      fail("Une adresse e-mail est attendue après « = ».");
    } else {
      try {
        IO.println(base + path + tokenFor.apply(values.getFirst()));
      } catch (ValidationException e) {
        fail("Adresse e-mail absente ou invalide.");
      } catch (EmailAlreadyUsedException e) {
        fail("Un compte existe déjà pour cette adresse : utilisez --" + RESET_OPTION + ".");
      } catch (UnknownAccountException e) {
        fail("Aucun compte pour cette adresse.");
      } catch (RuntimeException e) {
        fail("Commande impossible (" + e.getClass().getSimpleName() + ").");
      }
    }
  }

  private void fail(String message) {
    System.err.println(message);
    exitCode = 1;
  }

  /** URL http(s) absolue sans barre finale, paramètres, fragment ni identifiants ; sinon null. */
  private static @Nullable String baseUrl(String url) {
    URI uri;
    try {
      uri = new URI(url);
    } catch (URISyntaxException e) {
      return null;
    }
    String scheme = uri.getScheme();
    if (scheme == null
        || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
        || uri.getHost() == null
        || uri.getRawUserInfo() != null
        || uri.getRawQuery() != null
        || uri.getRawFragment() != null) {
      return null;
    }
    int end = url.length();
    while (url.charAt(end - 1) == '/') {
      end--;
    }
    return url.substring(0, end);
  }
}

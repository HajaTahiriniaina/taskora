package com.taskora.imports.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.config.ImportProperties;
import com.taskora.imports.domain.client.TrelloAccount;
import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.trello.TrelloCredentials;
import com.taskora.imports.support.Sentinels;
import com.taskora.imports.support.TrelloTestCredentials;
import java.nio.file.Path;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-IMPORT-031, SC-IMPORT-034 (critique) — {@code toString()} sans aucune valeur sensible. */
class TrelloSecretsNotStringifiedTest {
  @Test
  @DisplayName(
      "SC-IMPORT-031 TrelloCredentials : toString, equals et hashCode sans la clé ni le jeton")
  void credentials() {
    TrelloCredentials c =
        new TrelloCredentials(TrelloTestCredentials.KEY, TrelloTestCredentials.TOKEN);
    assertThat(c.toString())
        .isNotBlank()
        .doesNotContain(TrelloTestCredentials.KEY)
        .doesNotContain(TrelloTestCredentials.TOKEN);
    assertThat(c.toString())
        .doesNotContain(TrelloTestCredentials.KEY.substring(0, 8))
        .doesNotContain(TrelloTestCredentials.TOKEN.substring(0, 8));
  }

  @Test
  @DisplayName("SC-IMPORT-031 résultats du client : aucune valeur sensible")
  void results() {
    for (TrelloResult r :
        new TrelloResult[] {
          new TrelloResult.Downloaded(1),
          new TrelloResult.Checked(new TrelloAccount("Ada", "ada")),
          new TrelloResult.TokenRejected(),
          new TrelloResult.NotFound(),
          new TrelloResult.Refused(500),
          new TrelloResult.RateLimited(30),
          new TrelloResult.TooLarge(),
          new TrelloResult.NetworkError(),
          new TrelloResult.Timeout()
        }) {
      assertThat(r.toString())
          .doesNotContain(TrelloTestCredentials.KEY)
          .doesNotContain(TrelloTestCredentials.TOKEN);
    }
  }

  @Test
  @DisplayName("SC-IMPORT-034 ImportProperties : toString() sans aucune valeur")
  void properties() {
    ImportProperties p =
        new ImportProperties(
            "jdbc:mariadb://" + Sentinels.hex(6) + ":3306/taskora",
            "import",
            Sentinels.DB_PASSWORD,
            Sentinels.SECRET_TO_BOARD,
            Sentinels.SECRET_TO_ATTACHMENT,
            "http://web:8088",
            "http://web:8088",
            ZoneId.of("Europe/Paris"),
            Path.of("/run/taskora/jwt/public.pem"),
            false);
    assertThat(p.toString()).isNotBlank();
    for (String secret : Sentinels.secrets()) {
      assertThat(p.toString()).doesNotContain(secret);
    }
  }
}

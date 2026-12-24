package com.taskora.imports.adapter.out.trello;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.trello.TrelloCredentials;
import com.taskora.imports.support.TrelloSimulator;
import com.taskora.imports.support.TrelloTestCredentials;
import java.io.OutputStream;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-IMPORT-053 — au-delà de 100 Mio, le flux Trello est coupé : la fermeture de la réponse ne le
 * vide pas.
 */
class HttpTrelloClientDrainTest {
  private static final long MIB = 1024 * 1024;
  private static final long MAX_FILE = 100 * MIB;

  @BeforeEach
  void streams() {
    TrelloSimulator.reset();
    TrelloSimulator.routeToStreams("trello.com");
  }

  @Test
  @DisplayName("SC-IMPORT-053 fichier de 400 Mio sans longueur annoncée : abandonné, pas vidé")
  void tooLargeStreamIsNotDrained() {
    try (HttpTrelloClient client =
        new HttpTrelloClient(new TrelloSimulator.Resolver(), TrelloSimulator.trustingContext())) {

      TrelloResult result =
          client.download(
              new TrelloCredentials(TrelloTestCredentials.KEY, TrelloTestCredentials.TOKEN),
              "https://trello.com/1/cards/"
                  + "c".repeat(24)
                  + "/attachments/"
                  + "d".repeat(24)
                  + "/download/"
                  + 4 * MAX_FILE,
              OutputStream.nullOutputStream(),
              Duration.ofSeconds(30));

      assertThat(result).isEqualTo(new TrelloResult.TooLarge());
      assertThat(TrelloSimulator.streamedBytes())
          .as("octets que le serveur a pu envoyer")
          .isLessThan(MAX_FILE + 32 * MIB);
    }
  }
}

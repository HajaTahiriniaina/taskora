package com.taskora.attachment.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.TrelloImport.Copy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base des tests de l'import T2 : service complet, secret d'import, monde de T2 et droits du §4
 * accordés le temps de la classe.
 */
public abstract class TrelloImportTestBase extends T4WebTestBase {
  public static final int ALICE = T2Data.ALICE;
  public static final int CARD = T2Data.CARD;
  public static final int BOARD = TrelloImport.BOARD;

  @DynamicPropertySource
  static void importProperties(DynamicPropertyRegistry r) {
    var overrides = localDriver();
    overrides.put("INTERNAL_SECRET_IMPORT_TO_ATTACHMENT", () -> TrelloImport.SECRET);
    configure(r, overrides);
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  @BeforeAll
  static void grantImportRights() {
    AttachmentDatabase.container();
    TrelloImport.grant();
  }

  @AfterAll
  static void revokeImportRights() {
    TrelloImport.revoke();
  }

  @BeforeEach
  void importWorld() {
    T2Data.world();
    TrelloImport.clearReceipts();
  }

  /** Réponse {@code ImportedFile} exacte du contrat. */
  public record Imported(long attachmentId, String key, boolean image) {}

  protected static Imported imported(Wire.Answer answer, int status) {
    assertThat(answer.status()).as("corps %s", answer.body()).isEqualTo(status);
    var json = answer.json();
    assertThat(json.propertyNames()).containsExactlyInAnyOrder("attachmentId", "key", "image");
    return new Imported(
        json.get("attachmentId").asLong(),
        json.get("key").asString(),
        json.get("image").asBoolean());
  }

  protected Imported copy(Copy copy) {
    return imported(copy.send(port), 201);
  }

  /** Ce qu'un refus ne doit pas changer : lignes, reçus et objets. */
  protected record State(
      long attachments, long receipts, Set<String> objects, List<Map<String, Object>> cards) {}

  protected State state() {
    return new State(
        T2Data.attachmentCount(),
        // La table n'existe qu'avec la migration V4 : son absence n'est pas une erreur de montage.
        TrelloImport.receiptTableExists()
            ? AttachmentDatabase.count("SELECT COUNT(*) FROM attachment.import_file_receipt")
            : 0,
        storage().keys(),
        AttachmentDatabase.query(
            "SELECT id, description, cover, cover_attachment_id FROM taskora.card WHERE id >= 9500"
                + " ORDER BY id"));
  }
}

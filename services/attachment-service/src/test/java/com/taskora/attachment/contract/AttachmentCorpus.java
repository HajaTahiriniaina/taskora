package com.taskora.attachment.contract;

import java.sql.SQLException;
import tools.jackson.databind.node.ObjectNode;

/** Les trois corpus, joués à l'identique à l'enregistrement et au rejeu. */
final class AttachmentCorpus {
  private AttachmentCorpus() {}

  static ObjectNode run(AttachmentWorld w) throws SQLException {
    ObjectNode out = Golden.JSON.createObjectNode();
    SharedObjectsCorpus.run(w, out);
    UploadCorpus.run(w, out);
    StorageCorpus.run(w, out);
    return out;
  }
}

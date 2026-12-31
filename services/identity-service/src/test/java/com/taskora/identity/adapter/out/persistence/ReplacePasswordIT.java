package com.taskora.identity.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.application.port.out.UnitOfWorkPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.domain.model.UserId;
import com.taskora.identity.support.ApiTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** SC-PROD-108 : écriture conditionnelle du mot de passe, contre la vraie base. */
class ReplacePasswordIT extends ApiTestBase {
  private static final String EMAIL = "camille@exemple.test";

  @Autowired UserRepositoryPort users;
  @Autowired UnitOfWorkPort unitOfWork;

  private boolean replace(UserId id, String expected, String next) {
    return unitOfWork.inTransaction(
        () -> users.replacePassword(id, new HashedPassword(expected), new HashedPassword(next)));
  }

  @Test
  @DisplayName("SC-PROD-108 replacePassword n'écrit que si le hachage attendu est encore en place")
  void conditionalWrite() throws Exception {
    registeredToken("Camille", EMAIL, "motdepasse");
    String old = storedHash(EMAIL);
    UserId id =
        new UserId(
            ((Number)
                    query("SELECT id FROM identity.user_account WHERE email = ?", EMAIL)
                        .getFirst()
                        .get("id"))
                .intValue());
    String next = "$2y$04$premier.hachage.de.test";

    assertThat(replace(id, old, next)).isTrue();
    assertThat(storedHash(EMAIL)).isEqualTo(next);
    assertThat(replace(id, old, "$2y$04$second.hachage.de.test")).isFalse();
    assertThat(storedHash(EMAIL)).isEqualTo(next);
    assertThat(replace(new UserId(id.value() + 1000), next, old)).isFalse();
    assertThat(storedHash(EMAIL)).isEqualTo(next);
  }
}

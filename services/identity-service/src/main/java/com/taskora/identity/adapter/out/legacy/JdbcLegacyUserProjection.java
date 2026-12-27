package com.taskora.identity.adapter.out.legacy;

import com.taskora.identity.application.port.out.LegacyUserProjectionPort;
import com.taskora.identity.domain.exception.EmailAlreadyUsedException;
import com.taskora.identity.domain.exception.LegacyUserIdTakenException;
import com.taskora.identity.domain.model.User;
import com.taskora.identity.domain.model.UserId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Projection dans taskora.user (U1-B, A9), dans la transaction de l'écriture identity (même
 * DataSource). Id explicite, roles « [] », created_at jamais modifié, jamais de DELETE.
 *
 * <p>Inscription : INSERT seul, pour ne jamais écraser un compte créé par Symfony sous le même id
 * pendant un retour arrière. Violation d'unicité (rollback) : id présent dans la table →
 * LegacyUserIdTakenException (503), sinon EmailAlreadyUsedException (409, A7).
 *
 * <p>Modification du profil : UPDATE par id puis, si la ligne n'existe pas, INSERT avec l'id
 * explicite. Un « INSERT … ON DUPLICATE KEY UPDATE » écraserait une autre ligne qui aurait le même
 * e-mail (index unique) au lieu d'échouer.
 */
public class JdbcLegacyUserProjection implements LegacyUserProjectionPort {
  private final JdbcClient jdbc;
  private final String updateSql;
  private final String insertSql;
  private final String lockByIdSql;

  public JdbcLegacyUserProjection(JdbcClient jdbc, LegacySchema schema) {
    this.jdbc = jdbc;
    this.updateSql =
        "UPDATE "
            + schema.userTable()
            + " SET email = :email, name = :name, password = :password,"
            + " avatar_color = :avatarColor, roles = :roles WHERE id = :id";
    this.insertSql =
        "INSERT INTO "
            + schema.userTable()
            + " (id, email, name, password, avatar_color, roles, created_at)"
            + " VALUES (:id, :email, :name, :password, :avatarColor, :roles, :createdAt)";
    // Lecture verrouillante : voit la dernière version validée, même en REPEATABLE READ.
    this.lockByIdSql =
        "SELECT id FROM " + schema.userTable() + " WHERE id = :id LOCK IN SHARE MODE";
  }

  @Override
  public void insert(User user) {
    try {
      insertRow(user);
    } catch (DuplicateKeyException e) {
      // La cause se lit en base : le texte de l'erreur SQL contient l'e-mail.
      if (idExists(user.id())) {
        throw new LegacyUserIdTakenException(user.id());
      }
      throw new EmailAlreadyUsedException();
    }
  }

  @Override
  public void upsert(User user) {
    try {
      // MariaDB Connector/J renvoie les lignes trouvées (useAffectedRows=false par défaut).
      int found = params(jdbc.sql(updateSql), user).update();
      if (found == 0) {
        insertRow(user);
      }
    } catch (DuplicateKeyException e) {
      throw new EmailAlreadyUsedException();
    }
  }

  private void insertRow(User user) {
    params(jdbc.sql(insertSql), user).param("createdAt", user.createdAt()).update();
  }

  private boolean idExists(UserId id) {
    return jdbc.sql(lockByIdSql)
        .param("id", id.value())
        .query(Integer.class)
        .optional()
        .isPresent();
  }

  private static JdbcClient.StatementSpec params(JdbcClient.StatementSpec spec, User user) {
    return spec.param("id", user.id().value())
        .param("email", user.email().value())
        .param("name", user.name().value())
        .param("password", user.password().value())
        .param("avatarColor", user.avatarColor().value())
        .param("roles", rolesJson(user));
  }

  /** Les rôles stockés (toujours [] aujourd'hui), au format json_encode de PHP. */
  private static String rolesJson(User user) {
    StringBuilder json = new StringBuilder("[");
    for (String role : user.roles().stored()) {
      if (json.length() > 1) {
        json.append(',');
      }
      json.append('"').append(role.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
    }
    return json.append(']').toString();
  }
}

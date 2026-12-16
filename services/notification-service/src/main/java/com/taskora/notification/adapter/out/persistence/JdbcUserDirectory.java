package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.UserDirectoryPort;
import com.taskora.notification.domain.model.UserSummary;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Squelette de T1 (BackTesteur) : lecture de {@code taskora.user}, à écrire par BackCodeur. */
public final class JdbcUserDirectory implements UserDirectoryPort {

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcUserDirectory(JdbcClient jdbc) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public Optional<UserSummary> findById(long id) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public Optional<UserSummary> findByEmail(String email) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public Optional<MatchedUser> findByIdMatching(long id, String username) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

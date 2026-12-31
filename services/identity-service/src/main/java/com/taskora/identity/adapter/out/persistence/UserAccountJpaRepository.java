package com.taskora.identity.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Accès Spring Data (non exporté : pas de Spring Data REST, A5). */
public interface UserAccountJpaRepository extends JpaRepository<UserAccountEntity, Integer> {
  /** Égalité SQL simple sur la colonne : la collation utf8mb4_unicode_ci décide (A7). */
  Optional<UserAccountEntity> findByEmail(String email);

  boolean existsByEmail(String email);

  /** SELECT … FOR UPDATE : les écritures concurrentes du compte attendent la fin de transaction. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select u from UserAccountEntity u where u.id = :id")
  Optional<UserAccountEntity> findForUpdateById(@Param("id") Integer id);

  /** Écriture conditionnée au hash lu : une seule de deux demandes simultanées aboutit. */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update UserAccountEntity u set u.passwordHash = :next, u.updatedAt = :at"
          + " where u.id = :id and u.passwordHash = :expected")
  int replacePasswordHash(
      @Param("id") Integer id,
      @Param("expected") String expected,
      @Param("next") String next,
      @Param("at") LocalDateTime at);
}

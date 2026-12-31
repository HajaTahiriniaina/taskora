package com.taskora.board.config;

import com.taskora.board.adapter.in.scheduling.TrashPurgeScheduler;
import com.taskora.board.adapter.out.persistence.JdbcExpiredTrashQuery;
import com.taskora.board.adapter.out.persistence.JdbcSchedulerLock;
import com.taskora.board.adapter.out.persistence.JdbcTrashAccessQuery;
import com.taskora.board.adapter.out.persistence.JdbcTrashPurgeCommands;
import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.adapter.out.persistence.LegacyTrashClock;
import com.taskora.board.adapter.out.persistence.MariaDbNamedLock;
import com.taskora.board.adapter.out.purgeswitch.FileTrashPurgeSwitch;
import com.taskora.board.adapter.out.symfony.SymfonyStorageReleaseClient;
import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.ExpiredTrashQueryPort;
import com.taskora.board.application.port.out.FileUsagePort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.PurgeLockPort;
import com.taskora.board.application.port.out.TrashAccessQueryPort;
import com.taskora.board.application.port.out.TrashClockPort;
import com.taskora.board.application.port.out.TrashPurgeCommandPort;
import com.taskora.board.application.port.out.TrashPurgeSwitchPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.service.ExpiredTrashPurgeService;
import com.taskora.board.application.service.PurgeTrashService;
import com.taskora.board.application.service.ReleaseUnusedFilesService;
import com.taskora.board.application.service.TrashPurger;
import com.taskora.board.domain.model.PurgeCadence;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Locale;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Assemblage de la tranche T5 (B-ADR-17) : suppression définitive à la demande et purge planifiée.
 * Complète les configurations précédentes sans les modifier.
 */
@Configuration(proxyBeanMethods = false)
public class T5Config {

  @Bean
  public JdbcTrashAccessQuery trashAccessQuery(JdbcClient jdbc) {
    return new JdbcTrashAccessQuery(jdbc);
  }

  @Bean
  public JdbcTrashPurgeCommands trashPurgeCommands(JdbcClient jdbc) {
    return new JdbcTrashPurgeCommands(jdbc);
  }

  @Bean
  public JdbcExpiredTrashQuery expiredTrashQuery(JdbcClient jdbc) {
    return new JdbcExpiredTrashQuery(jdbc);
  }

  @Bean
  public LegacyTrashClock trashClock(LegacyClock legacy, Clock clock) {
    return new LegacyTrashClock(legacy, clock);
  }

  @Bean
  public FileTrashPurgeSwitch trashPurgeSwitch(BoardProperties properties) {
    return new FileTrashPurgeSwitch(Path.of(properties.purge().effectiveSwitchFile()));
  }

  @Bean
  @DependsOnDatabaseInitialization
  public MariaDbNamedLock trashPurgeNamedLock(DataSource dataSource) {
    return new MariaDbNamedLock(dataSource);
  }

  @Bean
  public JdbcSchedulerLock trashPurgeLocks(
      JdbcClient jdbc, Clock clock, MariaDbNamedLock namedLock) {
    return new JdbcSchedulerLock(jdbc, clock, namedLock);
  }

  @Bean
  public SymfonyStorageReleaseClient storageReleaseClient(
      BoardProperties properties,
      StorageEndpointProperties storage,
      NotificationEndpointProperties notification) {
    StorageEndpointProperties.Target target = storage.target(properties, notification);
    return new SymfonyStorageReleaseClient(target.url(), target.secret());
  }

  @Bean
  public TrashPurger trashPurger(
      TrashPurgeCommandPort commands,
      FileUsagePort usages,
      CommentHtmlPort html,
      OutboxPort outbox,
      UnitOfWorkPort unitOfWork,
      Clock clock) {
    return new TrashPurger(commands, usages, html, outbox, unitOfWork, clock);
  }

  @Bean
  public ReleaseUnusedFilesService releaseUnusedFilesService(
      FileUsagePort usages, OutboxPort outbox, UnitOfWorkPort unitOfWork, Clock clock) {
    return new ReleaseUnusedFilesService(usages, outbox, unitOfWork, clock);
  }

  @Bean
  public PurgeTrashService purgeTrashService(
      TrashAccessQueryPort access, TrashPurger purger, TrashClockPort clock) {
    return new PurgeTrashService(access, purger, clock);
  }

  @Bean
  public ExpiredTrashPurgeService expiredTrashPurgeService(
      BoardProperties properties,
      TrashPurgeSwitchPort purgeSwitch,
      PurgeLockPort locks,
      ExpiredTrashQueryPort expired,
      TrashPurger purger,
      TrashClockPort clock) {
    return new ExpiredTrashPurgeService(
        properties.purge().enabled(), purgeSwitch, locks, expired, purger, clock);
  }

  @Bean
  public TrashPurgeScheduler trashPurgeScheduler(
      ExpiredTrashPurgeService purge,
      TrashPurgeSwitchPort purgeSwitch,
      BoardProperties properties,
      Clock clock,
      ObjectProvider<MeterRegistry> meters) {
    PurgeCadence cadence =
        new PurgeCadence(
            clock.instant(),
            properties.purge().effectiveFirstDelay(),
            properties.purge().effectiveInterval());
    TrashPurgeScheduler scheduler =
        new TrashPurgeScheduler(
            purge,
            purgeSwitch,
            cadence,
            clock,
            properties.purge().enabled(),
            outcome ->
                meters.ifAvailable(m ->
                    m.counter(
                            "board.trash.purge.passes",
                            "outcome",
                            outcome.name().toLowerCase(Locale.ROOT))
                        .increment()));
    meters.ifAvailable(m ->
        Gauge.builder("board.trash.purge.active", scheduler, s -> s.isActive() ? 1 : 0)
            .register(m));
    return scheduler;
  }
}

package com.taskora.board.config;

import com.taskora.board.adapter.out.persistence.JdbcChecklistCommands;
import com.taskora.board.adapter.out.persistence.JdbcCustomFieldCommands;
import com.taskora.board.adapter.out.persistence.JdbcCustomValues;
import com.taskora.board.adapter.out.persistence.JdbcLabelCommands;
import com.taskora.board.adapter.out.random.SecureRandomOptionIdGenerator;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.ChecklistCommandPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CustomFieldCommandPort;
import com.taskora.board.application.port.out.CustomValuePort;
import com.taskora.board.application.port.out.LabelCommandPort;
import com.taskora.board.application.port.out.OptionIdGeneratorPort;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.service.ChecklistCommandService;
import com.taskora.board.application.service.CustomFieldCommandService;
import com.taskora.board.application.service.LabelCommandService;
import com.taskora.board.application.service.SetCustomValueService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Assemblage de la tranche T3 : étiquettes, champs personnalisés et leurs valeurs, checklists.
 * Complète les configurations T2 sans les modifier.
 */
@Configuration(proxyBeanMethods = false)
public class T3Config {

  @Bean
  public JdbcLabelCommands labelCommands(JdbcClient jdbc) {
    return new JdbcLabelCommands(jdbc);
  }

  @Bean
  public JdbcCustomFieldCommands customFieldCommands(JdbcClient jdbc) {
    return new JdbcCustomFieldCommands(jdbc);
  }

  @Bean
  public JdbcCustomValues customValues(JdbcClient jdbc) {
    return new JdbcCustomValues(jdbc);
  }

  @Bean
  public JdbcChecklistCommands checklistCommands(JdbcClient jdbc) {
    return new JdbcChecklistCommands(jdbc);
  }

  @Bean
  public SecureRandomOptionIdGenerator optionIdGenerator() {
    return new SecureRandomOptionIdGenerator();
  }

  @Bean
  public LabelCommandService labelCommandService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort boardAccess,
      ChildAccessQueryPort access,
      LabelCommandPort labels,
      RequestBodyParser parser) {
    return new LabelCommandService(unitOfWork, boardAccess, access, labels, parser);
  }

  @Bean
  public CustomFieldCommandService customFieldCommandService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort boardAccess,
      ChildAccessQueryPort access,
      CustomFieldCommandPort fields,
      RequestBodyParser parser,
      OptionIdGeneratorPort optionIds) {
    return new CustomFieldCommandService(
        unitOfWork, boardAccess, access, fields, parser, optionIds);
  }

  @Bean
  public SetCustomValueService setCustomValueService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      CustomValuePort values,
      ActivityWriterPort activities,
      CardReadModelPort reads,
      RequestBodyParser parser) {
    return new SetCustomValueService(unitOfWork, access, values, activities, reads, parser);
  }

  @Bean
  public ChecklistCommandService checklistCommandService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      ChecklistCommandPort checklist,
      ActivityWriterPort activities,
      RequestBodyParser parser) {
    return new ChecklistCommandService(unitOfWork, access, checklist, activities, parser);
  }
}

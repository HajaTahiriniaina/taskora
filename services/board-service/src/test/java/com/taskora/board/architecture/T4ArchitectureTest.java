package com.taskora.board.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.StorageInspectionPort;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * B-ADR-16 (T4) — placement des ajouts de T4 dans l'hexagone : l'inspection du stockage n'est
 * implémentée que par {@code adapter.out.symfony}, l'analyse HTML5 des commentaires que par {@code
 * adapter.out.html} ; les cas d'utilisation de T4 ne dépendent d'aucun adapter ni du cadriciel web
 * ; les valeurs dérivées des commentaires (domaine) ne dépendent pas de jsoup.
 */
@AnalyzeClasses(
    packages = "com.taskora.board",
    importOptions = ImportOption.DoNotIncludeTests.class)
class T4ArchitectureTest {
  private static final String ROOT = "com.taskora.board";

  @ArchTest
  static final ArchRule inspectionOnlyInSymfonyAdapter =
      classes()
          .that()
          .implement(StorageInspectionPort.class)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.symfony..")
          .as("B-ADR-16 — StorageInspectionPort implémenté seulement dans adapter.out.symfony");

  @ArchTest
  static final ArchRule commentHtmlOnlyInHtmlAdapter =
      classes()
          .that()
          .implement(CommentHtmlPort.class)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.html..")
          .as("B-ADR-16 — CommentHtmlPort implémenté seulement dans adapter.out.html");

  @ArchTest
  static final ArchRule commentServicesWithoutAdapters =
      noClasses()
          .that()
          .haveSimpleNameEndingWith("CommentService")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".adapter..", "org.springframework..", "org.jsoup..")
          .as("B-ADR-16 — AddCommentService et DeleteCommentService : ports seulement");

  @ArchTest
  static final ArchRule commentDomainWithoutJsoup =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".domain..")
          .and()
          .haveSimpleNameStartingWith("Comment")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.jsoup..", "java.net.http..")
          .as("B-ADR-16 point 2 — valeurs dérivées des commentaires sans jsoup ni client HTTP");
}

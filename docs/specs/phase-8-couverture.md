# Phase 8, lot R1b : couverture des scénarios du §4.2 sans Symfony

Référence : `phase-8-retrait-symfony.md` §4.2, réponse Q2 du §7 (repli retenu), SC-RETRAIT-015.
Ce tableau est la preuve demandée à R4 avant de supprimer les miroirs `compat`.

## 1. Lecture du tableau

- **couvert** : un test Java hors `compat` porte la même exigence. Le test cité a été lu ; quand plusieurs
  tests portent l'identifiant, seul le plus représentatif (ou les deux principaux) est cité.
- **figé** : aucun test hors `compat` avant R1b. Un contrat figé rejoue, contre le service seul, les réponses
  et les données enregistrées depuis Symfony (`src/test/resources/contract-golden/symfony-*.json`).
- **couvert, et figé** : couvert, et en plus relu sur des données écrites par Symfony.
- **sans objet** : ne dépend pas de Symfony.

Les jobs sont ceux de `.github/workflows/<service>-service.yml` (`./mvnw -pl <service> -am verify`, sans le
groupe `compat`). `*Test` : surefire ; `*IT` : failsafe. Les enregistreurs (`Symfony*Recorder`) ne
correspondent à aucun de ces motifs : ils ne tournent que dans `retrait-enregistrement`.

Comparer à Symfony n'est plus possible après le retrait : « couvert » veut dire que l'exigence (statut,
message, effet en base) est affirmée par le test en valeurs exactes, pas qu'une parité reste vérifiée.

## 2. Tableau

Bilan : 142 couverts, 8 figés, 8 sans objet (front), 0 trou.

### identity

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-IDENT-001 | critique | couvert | `RegisterApiIT#nominal` ; `LegacyProjectionIT#registrationProjected` | identity-build |
| SC-IDENT-002 | critique | couvert | `RegisterApiIT#duplicate` ; `ConcurrentRegistrationIT#parallelRegistrations` | identity-build |
| SC-IDENT-003 | critique | couvert | `RegisterApiIT#validation` | identity-build |
| SC-IDENT-007 | critique | couvert | `LoginApiIT#nominal` | identity-build |
| SC-IDENT-008 | critique | couvert | `LoginApiIT#sameBodyForUnknownAndWrong` ; `LoginTimingIT#comparableTimes` | identity-build |
| SC-IDENT-009 | important | couvert | `LoginApiIT#frenchValidation` | identity-build |
| SC-IDENT-012 | critique | couvert | `JwtSecurityApiIT#invalidToken` | identity-build |
| SC-IDENT-014 | critique | couvert | `MeApiIT#getMe` ; `JwtSecurityApiIT#onlyOwnAccount` | identity-build |
| SC-IDENT-015 | important | couvert | `MeApiIT#rename` | identity-build |
| SC-IDENT-016 | secondaire | couvert | `MeApiIT#color` | identity-build |
| SC-IDENT-017 | critique | couvert | `MeApiIT#changePassword` ; `LoginApiIT#afterPasswordChange` | identity-build |
| SC-IDENT-018 | critique | couvert | `MeApiIT#wrongCurrent` | identity-build |
| SC-IDENT-020 | important | couvert | `UserProfileUpdateTest#emailNeverChanges` | identity-build |
| SC-IDENT-010 | critique | couvert, et figé | `JwtSecurityApiIT#symfonyToken` ; contrat `SymfonyDataContractIT` du module | identity-build |
| SC-IDENT-023 | critique | couvert, et figé | `LegacyImportIT#targetEmailConflictAborts` ; contrat `SymfonyDataContractIT` du module | identity-build |

### board : tableaux

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-BOARD-001 | critique | couvert | `CreateBoardIT#nominal` | board-build |
| SC-BOARD-005 | important | couvert | `UpdateBoardIT#nominal` | board-build |
| SC-BOARD-006 | critique | couvert | `AccessMatrixIT#nonMemberIndistinguishable` | board-build |
| SC-BOARD-007 | critique | couvert | `TrashBoardIT#ownerTrashes` ; `TrashBoardIT#adminCannotTrash` | board-build |
| SC-BOARD-008 | important | couvert | `ListMyBoardsIT#toggleFavorite` | board-build |
| SC-BOARD-009 | critique | couvert | `AddMemberIT#addExisting` | board-build |
| SC-BOARD-010 | critique | couvert | `AccessMatrixIT#roles` | board-build |
| SC-BOARD-011 | critique | couvert | `AddMemberIT#invite` | board-build |
| SC-BOARD-012 | important | couvert | `CancelInvitationIT#otherBoardInvitation` | board-build |
| SC-BOARD-013 | secondaire | couvert | `ClaimInvitationsIT#e24AndNoExpiry` | board-build |
| SC-BOARD-014 | important | couvert | `ChangeMemberRoleIT#promote` ; `ChangeMemberRoleIT#ownerTargeted` | board-build |
| SC-BOARD-015 | critique | couvert | `RemoveMemberIT#removal` | board-build |
| SC-BOARD-016 | important | couvert | `RemoveMemberIT#leave` | board-build |
| SC-BOARD-021 | critique | couvert | `AccessMatrixIT#idor` ; `AccessMatrixIT#nonMemberIndistinguishable` | board-build |
| SC-BOARD-029 | critique | couvert | `GetBoardIT#shell` | board-build |
| SC-BOARD-023 | critique | couvert, et figé | `ListMyBoardsIT#noCache` ; contrat `SymfonyDataContractIT` du module | board-build |
| SC-BOARD-030 | critique | couvert | `ClaimInvitationsIT#claimTwoBoards` | board-build |
| SC-BOARD-034 | critique | couvert, et figé | `TrashBoardIT#ownerTrashes` ; `AccessMatrixIT#t2TrashedBoardForNonMemberAndMember` ; contrat `SymfonyDataContractIT` du module | board-build |

### board : listes

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-LIST-001 | critique | couvert | `CreateListIT#createsAfterAllLists` | board-build |
| SC-LIST-002 | important | couvert | `UpdateListIT#invalidJsonIsRefused` | board-build |
| SC-LIST-003 | critique | couvert | `ReorderListsIT#archivedAndTrashedListsAreUntouched` | board-build |
| SC-LIST-004 | secondaire | sans objet (front, sans miroir) | aucun test ne porte l'exigence (« Déplacer en position… » joué nulle part) | — |
| SC-LIST-005 | critique | couvert | `ListCardsPageIT#richCardFields` | board-build |
| SC-LIST-006 | critique | couvert | `ListCardsPageIT#groupedEqualsListRoute` | board-build |
| SC-LIST-007 | important | couvert | `TrashedListIT#nonMemberLearnsNothingAboutTrashedLists` | board-build |
| SC-LIST-008 | critique | couvert | `AccessMatrixIT#t2CrossBoardIdor` | board-build |
| SC-LIST-009 | important | couvert | `ListCardsPageIT#columnsRevealedTogether` | board-build |
| SC-LIST-010 | secondaire | sans objet (front, sans miroir) | porté, sans l'identifiant, par le test e2e `SC-LIST-009` de `frontend/e2e/board-lists.spec.ts` (saut à une colonne par son nom dans le sélecteur « colonnes … / 300 ») | — |
| SC-LIST-011 | important | couvert | `ReorderListsIT#invalidJsonIsRefused` | board-build |
| SC-LIST-012 | secondaire | couvert | `ListConcurrencyIT#tenParallelCreationsGetDistinctPositions` | board-build |
| SC-LIST-013 | important | couvert | `ListArchiveVsMoveConcurrencyIT#archiveVersusMove` | board-build |
| SC-LIST-014 | secondaire | couvert | `ListCardsPageIT#tiedPositionsOrderedById` | board-build |

### board : cartes

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-CARD-001 | critique | couvert | `CreateCardIT#createsAtTheBottomWithTheNextNumber` | board-build |
| SC-CARD-002 | critique | couvert | `CardNumberingBehindSeqIT#parallelCreationsWithSeqBehindHighestNumber` | board-build |
| SC-CARD-003 | critique | couvert | `CreateCardIT#numberIsNeverReusedAfterPurge` | board-build |
| SC-CARD-004 | critique | couvert | `GetCardIT#fullDetail` ; `GetCardIT#queryCountIsConstant` | board-build |
| SC-CARD-005 | important | couvert | `UpdateCardIT#emptyBodyAndUnknownKeys` | board-build |
| SC-CARD-006 | critique | couvert | `MoveCardIT#usesGroupedUpdates` | board-build |
| SC-CARD-007 | critique | couvert | `MoveCardIT#movesToAnotherList` | board-build |
| SC-CARD-008 | important | couvert | `PositionConcurrencyIT#twoMembersMoveTwoCardsOfTheSameList` | board-build |
| SC-CARD-009 | critique | couvert | `AssignMemberIT#toggle` | board-build |
| SC-CARD-010 | important | couvert | `CardLabelsIT#onlyForeignLabelLeavesTheCardWithoutLabels` | board-build |
| SC-CARD-011 | important | couvert | `BoardLabelsIT#delete` | board-build |
| SC-CARD-012 | important | couvert | `ChecklistIT#add` ; `ChecklistIT#counters` | board-build |
| SC-CARD-013 | critique | couvert | `CardDueDateIT#falsyValueRemovesTheDueDate` | board-build |
| SC-CARD-014 | important | couvert | `CardDueDateIT#invalidDateAbortsTheWholeRequest` | board-build |
| SC-CARD-015 | important | couvert | `CardFieldsIT#completeAndReopen` | board-build |
| SC-CARD-016 | secondaire | couvert | `CardFieldsIT#priorityValues` | board-build |
| SC-CARD-017 | secondaire | couvert | `CardFieldsIT#colourReplacesTheImage` | board-build |
| SC-CARD-018 | important | couvert | `CoverImageIT#imageClearsTheColour` | board-build |
| SC-CARD-019 | important | couvert | `CustomFieldDefinitionIT#createSelectWithCleanedOptions` | board-build |
| SC-CARD-020 | critique | couvert | `CustomValueIT#dateAndCheckbox` | board-build |
| SC-CARD-021 | critique | couvert | `T3AccessMatrixIT#crossBoardIdor` | board-build |
| SC-CARD-022 | important | couvert | `CustomFieldDefinitionIT#delete` | board-build |
| SC-CARD-023 | critique | couvert | `FilterInjectionIT#hostileQ` | board-build |
| SC-CARD-024 | critique | couvert | `CardFilterIT#totalOfFilteredPartialPage` | board-build |
| SC-CARD-025 | important | couvert | `CardFilterIT#customFieldIgnored` | board-build |
| SC-CARD-026 | important | sans objet (front, sans miroir) | e2e `frontend/e2e/board-cards.spec.ts` | — |
| SC-CARD-027 | secondaire | sans objet (front, sans miroir) | aucun test ne porte l'exigence (nombre de rendus jamais mesuré) | — |
| SC-CARD-028 | important | couvert | `GetCardIT#otherBoardAndMissingCardsAreIndistinguishable` | board-build |
| SC-CARD-029 | secondaire | sans objet (front, sans miroir) | aucun test ne porte l'exigence (`showCardNumbers:false` jamais affiché) | — |
| SC-CARD-030 | critique | couvert | `AccessMatrixIT#t2RemovedMemberGetsNonMemberAnswer` | board-build |
| SC-CARD-031 | secondaire | couvert | `ErrorFormatIT#t2BadIdIsNotFound` | board-build |
| SC-CARD-032 | critique | couvert, et figé | `CardCreationSqlOrderIT#sameOrderWhenSeqIsBehind` ; contrat `SymfonyDataContractIT` du module | board-build |
| SC-CARD-033 | critique | couvert | `PositionConcurrencyIT#mixedOperationsKeepPositionsContiguous` | board-build |
| SC-CARD-034 | important | couvert | `CrossMoveDeadlockIT#crossedMovesNeverFail` | board-build |
| SC-CARD-035 | important | couvert | `ConcurrentRestoreIT#simultaneousRestoresTakeTheTwoBottomPositions` | board-build |
| SC-CARD-036 | important | couvert | `MoveCardAccessIT#foreignCardIsNotFoundWhateverTheTarget` | board-build |
| SC-CARD-037 | important | couvert | `CoverImageIT#garbageAnswerFallsBackToTheOriginal` | board-build |
| SC-CARD-038 | critique | couvert | `CardNotificationOutboxIT#assignMoveDue` | board-build |
| SC-CARD-039 | important | couvert | `GetCardIT#everythingWrittenBySymfonyIsReadFresh` | board-build |
| SC-CARD-040 | critique | couvert | `CardFilterDeepNestingIT#deepNestedCustomFieldFollowsPhpNestingLimit` | board-build |
| SC-CARD-041 | critique | couvert | `UpdateCardIT#descriptionMatchesSymfonyOnTheWholeCorpus` | board-build |
| SC-CARD-042 | critique | couvert | `CardDueDateIT#symfonyWrittenDueDateIsJudgedInUtc` | board-build |
| SC-CARD-043 | important | couvert | `JsonTypesIT#wrongTypeIsRefused` | board-build |
| SC-CARD-044 | critique | couvert | `CustomValueIT#oracleEntryThroughApi` | board-build |
| SC-CARD-045 | important | couvert | `LabelFieldDeletionConcurrencyIT#deletionRacesWithWrites` | board-build |
| SC-CARD-046 | secondaire | couvert | `CustomFieldDefinitionIT#positionIsMaxPlusOne` | board-build |
| SC-CARD-047 | secondaire | couvert | `CustomValueHistoryIT#sameNumberTwice` | board-build |
| SC-CARD-048 | critique | couvert | `LogHygieneIT#t3Journey` | board-build |
| SC-CARD-051 | critique | figé (relecture) ; retour sans objet | `SymfonyDataContractIT#symfonyDataIsReadAndModifiedIdentically` | board-build |

### board : commentaires

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-COMMENT-001 | critique | couvert | `AddCommentIT#memberComments` | board-build |
| SC-COMMENT-002 | important | couvert | `CommentBodyIT#sameStatusAsSymfony` | board-build |
| SC-COMMENT-003 | critique | couvert | `CommentDerivedValuesTest#mentionedMembers` | board-build |
| SC-COMMENT-004 | important | couvert | `CommentDerivedValuesTest#mentionedMembers` | board-build |
| SC-COMMENT-005 | critique | couvert | `CommentDerivedValuesTest#sameStoredContent` | board-build |
| SC-COMMENT-006 | secondaire | couvert | `HtmlSanitizerCorpusTest#linksAreForced` | board-build |
| SC-COMMENT-007 | critique | couvert | `CommentFilesIT#oneOfThree` | board-build |
| SC-COMMENT-008 | critique | couvert | `DeleteCommentIT#concurrentDeletes` | board-build |
| SC-COMMENT-009 | critique (révisé le 31/12/2026) | couvert | `DeleteCommentIT#cascades`, `CommentFileReleaseIT#exactMessage` | board-build |
| SC-COMMENT-010 | secondaire | couvert | `AddCommentIT#externalAuthorReadBack` | board-build |
| SC-COMMENT-011 | secondaire | sans objet (front, sans miroir) | en partie seulement : e2e `SC-CARD-041` (`board-card-fields.spec.ts`) affiche un Markdown hérité ; mise en forme et conversion à la modification non vérifiées | — |
| SC-COMMENT-012 | important | couvert | `CommentBodyIT#longTextTruncated` | board-build |
| SC-COMMENT-013 | critique | couvert | `CommentFilesIT#noTransactionDuringInspection` | board-build |
| SC-COMMENT-014 | critique | couvert | `CommentSanitizerCorpusTest#mentionsKeptInBothAttributeOrders` | board-build |
| SC-COMMENT-015 | critique | couvert | `CommentNotificationOutboxIT#recipientsInContractOrder` | board-build |
| SC-COMMENT-020 | critique | figé (relecture) ; retour sans objet | `SymfonyDataContractIT#symfonyDataIsReadAndModifiedIdentically` | board-build |

### board : activité

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-ACTIVITY-001 | critique | couvert | `CardFieldsIT#oneRequestFiveEntries` | board-build |
| SC-ACTIVITY-002 | important | couvert | `CardFieldsIT#coverEntriesAreExclusive` | board-build |
| SC-ACTIVITY-003 | critique | couvert | `CardActivityIT#limitBounds` | board-build |
| SC-ACTIVITY-004 | important | couvert | `CardActivityIT#fullPage` | board-build |
| SC-ACTIVITY-005 | important | sans objet (front, sans miroir) | e2e `frontend/e2e/board-activity.spec.ts` | — |
| SC-ACTIVITY-006 | secondaire | sans objet (front, sans miroir) | en partie seulement : e2e `SC-ACTIVITY-005` affiche deux textes (création, renommage) ; pas de cas par type pour `activity-text.ts` | — |
| SC-ACTIVITY-007 | critique | couvert | `CardActivityIT#accessRules` | board-build |
| SC-ACTIVITY-008 | important | couvert | `CardActivityIT#mixedBackendsSameSecond` | board-build |

### board : archives

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-ARCHIVE-001 | critique | couvert | `ArchiveCardIT#archivesACard` | board-build |
| SC-ARCHIVE-002 | important | couvert | `ArchiveCardIT#archivingTwiceChangesNothing` | board-build |
| SC-ARCHIVE-003 | critique | couvert | `ArchiveCardIT#restoresAtTheBottom` | board-build |
| SC-ARCHIVE-004 | important | couvert | `ArchiveCardIT#archivedCheckComesBeforeTheBody` | board-build |
| SC-ARCHIVE-005 | critique | couvert | `ArchiveListIT#archivesAListWithItsCards` | board-build |
| SC-ARCHIVE-006 | important | couvert | `ArchivedSearchIT#pagesOf30` | board-build |
| SC-ARCHIVE-007 | secondaire | couvert | `GetCardIT#archivedCardIsReadable` | board-build |

### board : corbeille

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-TRASH-001 | critique | couvert | `BoardTrashIT#threeHundredCardsMaximum` | board-build |
| SC-TRASH-002 | critique | couvert | `BoardTrashIT#cardCountIncludesArchivedNotTrashed` | board-build |
| SC-TRASH-003 | critique | couvert | `TrashCardIT#restoresAtTheBottom` | board-build |
| SC-TRASH-004 | important | couvert | `TrashListIT#restoresAList` | board-build |
| SC-TRASH-005 | critique | couvert | `PurgeCardIT#ownerPurges` ; `PurgeCardIT#memberForbidden` | board-build |
| SC-TRASH-006 | critique | couvert | `PurgeBoardIT#takesEverything` ; `PurgeBoardIT#boardPurgedEvent` | board-build |
| SC-TRASH-007 | critique | couvert | `TrashBoardIT#restore` | board-build |
| SC-TRASH-008 | critique | couvert | `TrashPurgeSchedulerIT#scheduledEvents` | board-build |
| SC-TRASH-009 | critique | couvert | `AccessMatrixIT#t2TrashedBoardForNonMemberAndMember` | board-build |

### attachment

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-ATTACH-037 | critique | couvert | `ContentContract#ok` (par `LocalContentIT`, `S3ContentIT`) ; `RedirectBodyOracleTest#longUrlIsCovered` | attachment-build |
| SC-ATTACH-039 | critique | couvert | `ContentContract#noToken` (par `LocalContentIT`, `S3ContentIT`) ; `ContentContract#lowercaseSchemeIsExtracted` (par `LocalContentIT`, `S3ContentIT`) | attachment-build |
| SC-ATTACH-041 | important | couvert | `StorageFailureIT#healthStaysGreenWhenStorageStopped` | attachment-build |
| SC-ATTACH-049 | critique | figé | `SymfonyDataS3ContractIT`, `SymfonyDataLocalContractIT` | attachment-build |
| SC-ATTACH-058 | critique | couvert | `AttachmentPreviewContract#firstCallConverts` (par `AttachmentPreviewIT`, `AttachmentPreviewS3IT`) ; `AttachmentPreviewContract#officeExtensionConverts` (par `AttachmentPreviewIT`, `AttachmentPreviewS3IT`) ; `T3AccessMatrixIT#methodBeforeEverything` ; `PreviewTransactionIT#noConnectionHeld` ; `PreviewFailureIT#gotenbergDown` | attachment-build |
| SC-ATTACH-061 | critique | couvert | `InspectStorageContract#presentAbsentAndOutOfPattern` (par `InspectStorageIT`, `InspectStorageLocalIT`) ; `InspectStorageContract#limits` (par `InspectStorageIT`, `InspectStorageLocalIT`) | attachment-build |
| SC-ATTACH-062 | critique | couvert | `ReleaseStorageContract#mixedKeys` (par `ReleaseStorageIT`, `ReleaseStorageS3IT`) | attachment-build |
| SC-ATTACH-064 | critique | couvert | `EnsureThumbnailS3IT#objectOptions` | attachment-build |
| SC-ATTACH-069 | critique | figé | `SymfonyDataS3ContractIT`, `SymfonyDataLocalContractIT` | attachment-build |
| SC-ATTACH-025 | critique | figé | `SymfonyDataS3ContractIT`, `SymfonyDataLocalContractIT` | attachment-build |
| SC-ATTACH-038 | critique | figé | `SymfonyDataS3ContractIT`, `SymfonyDataLocalContractIT` | attachment-build |
| SC-ATTACH-051 | critique | couvert | `LocalWritePermissionsIT#writtenFilesAreReadableByApi` | attachment-build |

### notification et push

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-NOTIF-021 | critique | couvert | `NotificationAuthIT#methodNotAllowedBeforeAuthentication` ; `NotificationEdgeCasesIT#trailingSlashRedirects` | notification-build |
| SC-NOTIF-024 | critique | couvert | `PushAuthIT#methodNotAllowed` ; `PushSubscribeConcurrencyIT#newEndpoint` | notification-build |
| SC-NOTIF-026 | critique | couvert | `CreateNotificationsIT#fiveHundredRecipients` ; `InternalNotificationSecurityIT#validationMessages` | notification-build |
| SC-NOTIF-027 | critique | couvert | `CreateNotificationsIT#replay` ; `CrossReceiptIT#twentyConcurrentDeliveries` | notification-build |
| SC-NOTIF-031 | important | couvert | `PushTwoWritersIT#readableBySymfony` | notification-build |
| SC-NOTIF-029 | critique | figé (relecture) ; retour sans objet | `SymfonyDataContractIT#symfonyDataIsReadAndModifiedIdentically` | notification-build |
| SC-PUSH-002 | critique | couvert | `PushSubscribeIT#allowed` | notification-build |
| SC-PUSH-003 | important | couvert | `PushSubscribeIT#keyUpperBounds` | notification-build |

### import

| Scénario | Criticité | Verdict | Test hors compat (fichier#méthode) | Job |
|---|---|---|---|---|
| SC-IMPORT-019 | critique | figé | `SymfonyImportContractIT` | import-build |
| SC-IMPORT-046 | critique | couvert | `TrelloImportNumberingIT#numberingContinues` | board-build |

## 3. Routage : cas exacts pour R2 (gateway) et R3 (nginx)

Aucun de ces scénarios n'est écrit par R1b. Les tests `*Routing*CompatTest` qui les portent comparent deux
amonts ; sans Symfony, il reste un amont par route. Les cas ci-dessous sont repris de ces tests. Ils sont à
vérifier par la table de routage de la gateway (R2) et les scripts `frontend/docker/tests/nginx-routing-*.sh`
(R3). Chaque identifiant `{x}` est joué avec un nombre et avec `abc`.

### 3.1 SC-BOARD-022 : routes vers board

| Tranche | Méthodes et chemins |
|---|---|
| T1 | `GET /api/boards` ; `GET /api/boards/{id}` ; `POST /api/boards/{id}/favorite` ; `DELETE /api/boards/{id}/invitations/{n}` ; `PATCH /api/boards/{id}/members/{n}` ; `GET /api/trash/boards` ; `POST /api/trash/boards/{id}/restore` |
| T2 | `POST /api/boards/{id}/lists` ; `POST /api/boards/{id}/lists/reorder` ; `GET /api/boards/{id}/{cards,archived,archived-lists,trash}` ; `PATCH`, `DELETE /api/lists/{id}` ; `POST /api/lists/{id}/{archive,restore}` ; `GET`, `POST /api/lists/{id}/cards` ; `GET`, `PATCH`, `DELETE /api/cards/{id}` ; `POST /api/cards/{id}/{move,archive,restore,assignees}` ; `GET /api/cards/{id}/activity` ; `POST /api/trash/{cards,lists}/{id}/restore` |
| T3 | `POST /api/boards/{id}/labels` ; `PATCH`, `DELETE /api/labels/{id}` ; `POST /api/boards/{id}/custom-fields` ; `PATCH`, `DELETE /api/custom-fields/{id}` ; `PUT /api/cards/{id}/custom-fields/{fieldId}` ; `POST /api/cards/{id}/checklist` ; `PATCH`, `DELETE /api/checklist/{id}` |
| T4 | `POST /api/cards/{id}/comments` ; `DELETE /api/comments/{id}` |
| T5 | `DELETE /api/trash/{cards,lists,boards}/{id}` |

Voisins qui ne vont **pas** à board : `/api/cards/{id}/attachments`, `/api/attachments/**`, `/api/uploads`,
`/uploads/**` (attachment) ; `/api/boards/{id}/trello-files[/transfer|/retry]`, `/api/import/trello` (import) ;
`/api/notifications` (notification) ; `/api/health` (gateway).

Chemins presque identiques, qui ne doivent atteindre aucune route de board (404 du §3 en mode gateway comme
legacy) : `GET /api/cards/1/unknown`, `GET /api/cards/1/move/extra`, `GET /api/lists/1/cards/extra`,
`GET /api/boards/1/lists/extra`, `GET /api/boards/1/cards/extra`, `POST /api/trash/cards/1/restore/extra`,
`POST /api/trash/other/1/restore`, `GET` et `PATCH /api/labels/1/extra`, `PATCH /api/custom-fields/1/extra`,
`PUT /api/cards/1/custom-fields/1/extra`, `PUT /api/cards/1/custom-fields`, `POST /api/cards/1/checklist/extra`,
`PATCH /api/checklist/1/extra`, `POST /api/boards/1/labels/extra`, `POST /api/boards/1/custom-fields/extra`,
`PATCH /api/checklists/1`, `PATCH /api/label/1`, `DELETE /api/trash/other/1`.

### 3.2 SC-ATTACH-050 : routes de T2

- `GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS` sur `/api/cards/{id}/attachments`, `/api/attachments/{id}`
  et `/api/uploads` : attachment, jamais 502.
- Voisins : `GET`, `HEAD /api/attachments/{id}/content`, `GET /uploads/2026/12/<32 hex>/absent.pdf`,
  `GET /api/attachments/{id}/preview` : attachment ; `GET /api/cards/{id}` et `/api/cards/{id}/comments` : board ;
  `/api/boards/{id}/trello-files/x` : pas attachment.
- Corps envoyé à `POST /api/uploads` : 104 Mio accepté par nginx (201 ou 400 de l'amont), 106 Mio refusé en
  413 par nginx. La borne de 2 Mio du §3 ne doit pas s'appliquer à ces routes.

### 3.3 SC-ATTACH-059 : route de T3

- `GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS /api/attachments/{id}/preview` : attachment, jamais 502.
- `GET .../content`, `GET /uploads/**`, `PATCH` et `DELETE /api/attachments/{id}`,
  `GET /api/cards/{id}/attachments` : attachment ; `GET /api/cards/{id}` et `.../comments` : board.

### 3.4 SC-NOTIF-036 : adresse fixe `POST /internal/notifications` (écoute 8088)

- Relayé à notification, chemin fixe, `X-Internal-Secret` transmis : bon secret et `{}` → 400
  `Le champ "eventId" est obligatoire.` ; corps de 9 Kio → 400 ; sans secret ou secret faux → 401
  `Accès interne refusé.` ; avec `?x=1`, chaîne de requête retirée.
- Une notification créée par `web:8088` (200 `{"created":1}`) est lue par son destinataire.
- Corps de 17 Kio : 413 de nginx, jamais relayé.
- 404 `{"error":"Ressource introuvable."}` de nginx : `GET, PUT, PATCH, DELETE, OPTIONS` sur ce chemin ;
  `POST` sur `/internal/notifications/`, `/internal/notifications/1`, `/internal/notificationsX`,
  `/internal/notification`, `/internal/Notifications`, `/api/notifications` (sur 8088) ; `GET` et `POST`
  sur le même chemin à l'écoute 80, secret compris.
- `POST /internal/invitations/claim` reste servi par son propre emplacement (401 sans secret).

### 3.5 SC-IMPORT-052 : routes de l'import

- `POST /api/import/trello` et `POST /api/import/trello/check` : import. `check` avec
  `{"key":"x","token":"y"}` → 400 `Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.`
- `GET /api/boards/{id}/trello-files` → 200, `POST .../transfer` avec la même clé mal formée → 400,
  `POST .../retry` → 200, `DELETE .../trello-files` → 200, sur un tableau importé : import.

SC-ATTACH-018 et 036, SC-NOTIF-008 et 020, SC-IMPORT-017 et 066 suivent la même règle (§4.2) : table de la
gateway et scripts nginx.

## 4. Sans objet

- SC-CARD-051, SC-COMMENT-020, SC-NOTIF-029 : le retour arrière vers Symfony n'existe plus ; le volet « Java
  relit ce que Symfony a écrit » est figé.
- Sens « Symfony relit ce que Java a écrit » (SC-IDENT-010, 023 ; SC-ATTACH-051, 059, 069) et commutations
  d'amont : sans objet.
- SC-ATTACH-069, divergences nommées exclues du rejeu : voir `StorageCorpus` et `UploadCorpus`.
- SC-GW-001 à 006, 009, 010, 020, 029 : `gateway-compat` est gardé (legacy contre gateway), lot R2.
- SC-RETRAIT-015 ne porte pas sur les scénarios de front du tableau : ils n'ont jamais été comparés à
  Symfony. SC-CARD-027 et 029, SC-LIST-004 et 010, SC-ACTIVITY-006, SC-COMMENT-011 n'ont aucun test qui porte
  leur identifiant : constat antérieur au retrait (aucun n'est critique). Après relecture des tests du front :
  SC-LIST-010 est porté par le test e2e `SC-LIST-009` ; SC-ACTIVITY-006 et SC-COMMENT-011 ne le sont qu'en
  partie ; SC-LIST-004, SC-CARD-027 et 029 ne le sont pas. Écrire ces tests reste hors de ce lot.

## 5. Ordre des ex aequo

Les jeux figés des notifications et du tableau sont enregistrés sans horodatage égal : entre deux dates
égales, Symfony n'a pas d'ordre défini. L'ordre des ex aequo de notification-service (N-DV-8) reste vérifié
par ses tests d'intégration.

## 5 bis. Écart accepté par les rejeux (D-RETRAIT-LOTS)

`Cache-Control` : Symfony rendait `no-cache, private` ; identity, import et board rendent
`no-cache, no-store, max-age=0, must-revalidate`. Statuts, corps, rapports et lignes sont identiques. Paul a
accepté l'écart : la valeur des services est plus stricte. Les contrats figés d'identity, d'import et de board
comparent toujours l'en-tête : là où Symfony a enregistré `no-cache, private`, et seulement là, ils exigent
exactement la valeur des services. L'enregistrement de Symfony n'est pas modifié. Une exception, constatée par
le rejeu : sans jeton, board-service répond 401 avec `no-cache, private` (correction du ticket TK-1) ; il n'y a
pas d'écart sur ces deux observations, et la valeur de Symfony y reste exigée.
`CacheControlDivergenceTest` (les trois modules) prouve qu'une valeur absente, `private`, avec cache ou celle
de Symfony reste rouge. Aucun code de `frontend/src` ne dépend d'une mise en cache de ces réponses (pas de
cache HTTP applicatif ; `push-sw.js` n'intercepte aucune requête).

Pour SC-IMPORT-019, import-service n'écrit aucune ligne : le rejeu déduit les lignes de la commande envoyée à
board-service et les compare à celles que Symfony a écrites. L'écriture de la commande par board-service
reste prouvée par ses tests.

## 6. Ce que R4 pourra supprimer

- Les paquets `src/test/java/com/taskora/{identity,board,attachment,notification,imports}/compat/`, le profil
  et les options `compat` de leurs `pom.xml`, et les workflows
  `{identity,board,attachment,notification,import}-compat.yml`, après le déplacement des contrôles listés au
  §4.2 (« À déplacer avant de supprimer un workflow »).
- `.github/workflows/retrait-enregistrement.yml`.
- Les cinq `Symfony*Recorder`, avec R5 au plus tard. Les corpus, `Golden`, les `*ContractIT` et les fichiers
  `contract-golden/` restent.

Non supprimable : `gateway-compat`, `src/test/resources/php-source/`, les oracles PHP déjà en JSON.

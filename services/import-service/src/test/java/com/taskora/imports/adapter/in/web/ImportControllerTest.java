package com.taskora.imports.adapter.in.web;

import static com.taskora.imports.support.Fixtures.NOT_AN_EXPORT;
import static com.taskora.imports.support.Fixtures.NOW;
import static com.taskora.imports.support.Fixtures.OWNER;
import static com.taskora.imports.support.Fixtures.PARIS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.taskora.imports.adapter.in.web.security.AuthenticatedUser;
import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.application.port.out.KnownUsersPort;
import com.taskora.imports.application.port.out.LegacyClockPort;
import com.taskora.imports.application.service.ImportTrelloService;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.domain.trello.TrelloExportParser;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.PhpOracle;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-028 (critique) — contrôleur seul, {@code BoardImportPort} doublé : messages exacts
 * d'IF4 et d'EI2, port jamais appelé sur une entrée refusée ; export valide : 201 {@code {boardId,
 * report}} (rapport dans l'ordre de Symfony). SC-IMPORT-003 (fichier refusé, aucun effet).
 */
class ImportControllerTest {
  private static final String MISSING = "Fichier manquant ou trop volumineux (20 Mo max).";
  private static final String TOO_BIG = "Fichier trop volumineux (20 Mo max).";
  private static final String INVALID_JSON = "JSON invalide.";
  private static final int MAX = 20 * 1024 * 1024;
  private static final List<String> REPORT_KEYS =
      List.of(
          "lists",
          "cards",
          "labels",
          "comments",
          "history",
          "commentsInTrello",
          "attachments",
          "files",
          "filesBytes",
          "filesMalicious",
          "cardLinks",
          "assignments",
          "archivedLists",
          "skippedArchivedLists",
          "archivedCards",
          "skippedArchivedCards",
          "membersMatched",
          "membersUnmatched",
          "nextCardNumber");

  private BoardImportPort board;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    board = mock(BoardImportPort.class);
    KnownUsersPort known = mock(KnownUsersPort.class);
    LegacyClockPort clock = mock(LegacyClockPort.class);
    when(known.knownUsers(OWNER)).thenReturn(Fixtures.knownUsers());
    when(clock.now()).thenReturn(NOW);
    when(board.apply(any())).thenReturn(new BoardImportPort.Result(42L, 3));
    ImportTrelloService service =
        new ImportTrelloService(new TrelloExportParser(PARIS), known, board, clock);
    mvc =
        MockMvcBuilders.standaloneSetup(new ImportController(service))
            .setControllerAdvice(new ApiErrorHandler())
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .build();
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(new AuthenticatedUser(OWNER), null, List.of()));
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  private static byte[] bytes(String s) {
    return s.getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] padded(String json, int size) {
    byte[] out = new byte[size];
    Arrays.fill(out, (byte) ' ');
    System.arraycopy(bytes(json), 0, out, 0, bytes(json).length);
    return out;
  }

  private static final String LIST = "{\"id\":\"l\",\"name\":\"L\",\"pos\":1}";

  static Stream<Arguments> refused() {
    return Stream.of(
        Arguments.of("fichier vide", bytes(""), INVALID_JSON),
        Arguments.of(
            "20 Mio + 1 octet",
            padded("{\"name\":\"x\",\"lists\":[],\"cards\":[]}", MAX + 1),
            TOO_BIG),
        Arguments.of("texte non JSON", bytes("ceci n'est pas du JSON"), INVALID_JSON),
        Arguments.of("scalaire JSON : chaîne", bytes("\"abc\""), INVALID_JSON),
        Arguments.of("scalaire JSON : nombre", bytes("12"), INVALID_JSON),
        Arguments.of("scalaire JSON : null", bytes("null"), INVALID_JSON),
        Arguments.of(
            "octets non UTF-8",
            new byte[] {'{', '"', 'a', '"', ':', '"', (byte) 0xff, '"', '}'},
            INVALID_JSON),
        Arguments.of(
            "imbrication de 1000 niveaux",
            bytes("[".repeat(1000) + "]".repeat(1000)),
            INVALID_JSON),
        Arguments.of("[] (tableau vide)", bytes("[]"), NOT_AN_EXPORT),
        Arguments.of("JSON sans lists", bytes("{\"name\":\"x\",\"cards\":[]}"), NOT_AN_EXPORT),
        Arguments.of(
            "EI2 name tableau",
            bytes("{\"name\":[\"a\"],\"lists\":[],\"cards\":[]}"),
            NOT_AN_EXPORT),
        Arguments.of(
            "EI2 idShort « x »",
            bytes(
                "{\"name\":\"x\",\"lists\":["
                    + LIST
                    + "],\"cards\":[{\"id\":\"c\",\"idList\":\"l\",\"name\":\"C\",\"idShort\":\"x\"}]}"),
            NOT_AN_EXPORT),
        Arguments.of(
            "EI2 due invalide",
            bytes(
                "{\"name\":\"x\",\"lists\":["
                    + LIST
                    + "],\"cards\":[{\"id\":\"c\",\"idList\":\"l\",\"name\":\"C\",\"due\":\"pas une date\"}]}"),
            NOT_AN_EXPORT));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("refused")
  @DisplayName("SC-IMPORT-028 fichier refusé : 400, message exact, board-service jamais appelé")
  void refusedFile(String label, byte[] content, String message) throws Exception {
    mvc.perform(
            multipart("/api/import/trello")
                .file(new MockMultipartFile("file", "export.json", "application/json", content)))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/json"))
        .andExpect(jsonPath("$.error").value(message));
    verifyNoInteractions(board);
  }

  @Test
  @DisplayName("SC-IMPORT-028 champ file absent : 400, message exact, board-service jamais appelé")
  void fileMissing() throws Exception {
    mvc.perform(multipart("/api/import/trello"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value(MISSING));
    verifyNoInteractions(board);
  }

  @Test
  @DisplayName("SC-IMPORT-028 exactement 20 Mio : accepté (la limite est stricte)")
  void exactlyTwentyMebibytes() throws Exception {
    mvc.perform(
            multipart("/api/import/trello")
                .file(
                    new MockMultipartFile(
                        "file",
                        "export.json",
                        "application/json",
                        padded("{\"name\":\"x\",\"lists\":[],\"cards\":[]}", MAX))))
        .andExpect(status().isCreated());
  }

  @Test
  @DisplayName(
      "SC-IMPORT-001 export de référence : 201 {boardId, report}, un seul appel à board-service")
  void created() throws Exception {
    byte[] export = PhpOracle.JSON.writeValueAsBytes(PhpOracle.export("reference"));
    String body =
        mvc.perform(
                multipart("/api/import/trello")
                    .file(new MockMultipartFile("file", "export.json", "application/json", export)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.boardId").value(42))
            .andExpect(jsonPath("$.report.cardLinks").value(3))
            .andExpect(jsonPath("$.report.cards").value(39))
            .andExpect(jsonPath("$.report.files").value(5))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode json = PhpOracle.JSON.readTree(body);
    assertThat(json.propertyNames()).containsExactly("boardId", "report");
    assertThat(json.get("report").propertyNames()).containsExactlyElementsOf(REPORT_KEYS);
    ArgumentCaptor<TrelloImportCommand> command =
        ArgumentCaptor.forClass(TrelloImportCommand.class);
    verify(board).apply(command.capture());
    assertThat(command.getValue().ownerId()).isEqualTo(OWNER);
    assertThat(command.getValue().version()).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-IMPORT-018 clés en double : la dernière l'emporte, comme json_decode")
  void duplicateKeysLastWins() throws Exception {
    mvc.perform(
            multipart("/api/import/trello")
                .file(
                    new MockMultipartFile(
                        "file",
                        "export.json",
                        "application/json",
                        bytes(
                            "{\"name\":\"premier\",\"name\":\"dernier\",\"lists\":[],\"cards\":[]}"))))
        .andExpect(status().isCreated());
    ArgumentCaptor<TrelloImportCommand> command =
        ArgumentCaptor.forClass(TrelloImportCommand.class);
    verify(board).apply(command.capture());
    assertThat(command.getValue().board().title()).isEqualTo("dernier");
  }

  @Test
  @DisplayName("SC-IMPORT-018 positions décimales lues en BigDecimal : tri exact des listes")
  void decimalPositionsKeepPrecision() throws Exception {
    String json =
        "{\"name\":\"x\",\"lists\":["
            + "{\"id\":\"b\",\"name\":\"B\",\"pos\":16384.0000000000000001},"
            + "{\"id\":\"a\",\"name\":\"A\",\"pos\":16384}],\"cards\":[]}";
    mvc.perform(
            multipart("/api/import/trello")
                .file(
                    new MockMultipartFile("file", "export.json", "application/json", bytes(json))))
        .andExpect(status().isCreated());
    ArgumentCaptor<TrelloImportCommand> command =
        ArgumentCaptor.forClass(TrelloImportCommand.class);
    verify(board).apply(command.capture());
    assertThat(command.getValue().lists().stream().map(TrelloImportCommand.ListItem::title))
        .containsExactly("A", "B");
  }

  @Test
  @DisplayName("SC-IMPORT-004 board-service en échec : 5xx, jamais un 2xx ni un rapport")
  void boardFailureIsNotSwallowed() throws Exception {
    when(board.apply(any())).thenThrow(new IllegalStateException("board-service indisponible"));
    int status;
    try {
      status =
          mvc.perform(
                  multipart("/api/import/trello")
                      .file(
                          new MockMultipartFile(
                              "file",
                              "export.json",
                              "application/json",
                              bytes("{\"name\":\"x\",\"lists\":[],\"cards\":[]}"))))
              .andReturn()
              .getResponse()
              .getStatus();
    } catch (jakarta.servlet.ServletException e) {
      return; // exception propagée : le gestionnaire global de l'application répondra 500
    }
    assertThat(status).isGreaterThanOrEqualTo(500);
  }
}

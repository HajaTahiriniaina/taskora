package com.taskora.imports.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.ImportWebTestBase;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-IMPORT-038 — jeton porteur, sans session, sans cookie, sans jeton CSRF. */
class ImportCsrfPostureIT extends ImportWebTestBase {
  private static final String COOKIES = "XSRF-TOKEN=abc; JSESSIONID=def";

  private static void noCookie(HttpResponse<String> r, int status) {
    assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
    assertThat(r.headers().allValues("Set-Cookie")).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-038 — jeton valide sans jeton CSRF : traité, aucune réponse ne pose de cookie")
  void bearerIsEnough() {
    noCookie(importFile(Exports.bytes(Exports.oneCard())), 201);
    noCookie(check(token(), "{}"), 400);
    noCookie(check(null, "{}"), 401);
    noCookie(send(request("/api/nimporte").GET().build()), 404);
  }

  @Test
  @DisplayName("SC-IMPORT-038 — un cookie seul, sans Authorization : 401, jamais une identité")
  void cookieIsNotAnIdentity() {
    for (String path : List.of(IMPORT, CHECK)) {
      HttpResponse<String> r =
          send(
              request(path)
                  .header("Cookie", COOKIES)
                  .header("X-XSRF-TOKEN", "abc")
                  .POST(HttpRequest.BodyPublishers.noBody())
                  .build());
      noCookie(r, 401);
    }
    assertThat(BOARD.connections()).isZero();
  }
}

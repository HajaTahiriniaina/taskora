package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.InspectStorageUseCase;
import com.taskora.attachment.application.port.in.ReleaseStorageKeysUseCase;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /internal/storage/inspect} et {@code /release} (T4). Squelette non câblé. */
@RestController
public class InternalStorageController {
  /**
   * Crée le contrôleur.
   *
   * @param inspect inspection
   * @param release libération
   */
  public InternalStorageController(
      InspectStorageUseCase inspect, ReleaseStorageKeysUseCase release) {}

  /**
   * Inspection.
   *
   * @param request requête
   * @param response réponse
   */
  @PostMapping("/internal/storage/inspect")
  public void inspect(HttpServletRequest request, HttpServletResponse response) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Libération.
   *
   * @param request requête
   * @param response réponse
   */
  @PostMapping("/internal/storage/release")
  public void release(HttpServletRequest request, HttpServletResponse response) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

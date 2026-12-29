package com.taskora.attachment.contract;

import org.junit.jupiter.api.DisplayName;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@DisplayName(
    "SC-RETRAIT-015 SC-ATTACH-025 SC-ATTACH-038 SC-ATTACH-049 SC-ATTACH-069 — contrats figés de"
        + " Symfony, pilote local")
class SymfonyDataLocalContractIT extends SymfonyDataContractTestBase {
  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    contractProperties(r, localDriver());
  }

  @Override
  String driver() {
    return "local";
  }
}

package com.taskora.attachment.contract;

import org.junit.jupiter.api.DisplayName;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@DisplayName(
    "SC-RETRAIT-015 SC-ATTACH-025 SC-ATTACH-038 SC-ATTACH-049 SC-ATTACH-069 — contrats figés de"
        + " Symfony, pilote s3")
class SymfonyDataS3ContractIT extends SymfonyDataContractTestBase {
  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    contractProperties(r, s3Overrides());
  }

  @Override
  String driver() {
    return "s3";
  }
}

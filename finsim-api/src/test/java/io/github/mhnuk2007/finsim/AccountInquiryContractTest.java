package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mhnuk2007.finsim.core.ApiErrorCode;
import io.github.mhnuk2007.finsim.core.ReasonCode;
import io.github.mhnuk2007.finsim.registry.Capability;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * OpenAPI and domain regression tests for optional ACCOUNT_INQUIRY contract alignment (Issue #171
 * Phase 1 / ADR 0009).
 */
class AccountInquiryContractTest {

  @SuppressWarnings("unchecked")
  private static Map<String, Object> loadContract() throws IOException {
    Path contract =
        Path.of("..", "contract", "finsim-v1.openapi.yaml").toAbsolutePath().normalize();
    try (Reader reader = Files.newBufferedReader(contract)) {
      return new Yaml().load(reader);
    }
  }

  @Test
  @DisplayName("Issue #171: Capability enum and shared OpenAPI schema include ACCOUNT_INQUIRY")
  @SuppressWarnings("unchecked")
  void capabilityEnumAndAllFourSchemaRefsStayAligned() throws IOException {
    assertThat(Capability.values())
        .containsExactlyInAnyOrder(
            Capability.ACCOUNT_DEBIT,
            Capability.ACCOUNT_CREDIT,
            Capability.STATUS_QUERY,
            Capability.CASH_DISPENSE,
            Capability.ACCOUNT_INQUIRY);

    Map<String, Object> doc = loadContract();
    Map<String, Object> schemas =
        (Map<String, Object>) ((Map<String, Object>) doc.get("components")).get("schemas");
    Map<String, Object> capabilitySchema = (Map<String, Object>) schemas.get("Capability");
    assertThat((List<String>) capabilitySchema.get("enum"))
        .containsExactly(
            "ACCOUNT_DEBIT", "ACCOUNT_CREDIT", "STATUS_QUERY", "CASH_DISPENSE", "ACCOUNT_INQUIRY");

    for (String schemaName :
        List.of(
            "Capabilities",
            "Institution",
            "RegisterInstitutionRequest",
            "ParticipantDirectoryEntry")) {
      Map<String, Object> props =
          (Map<String, Object>) ((Map<String, Object>) schemas.get(schemaName)).get("properties");
      Map<String, Object> capsProp = (Map<String, Object>) props.get("capabilities");
      Map<String, Object> items = (Map<String, Object>) capsProp.get("items");
      assertThat(items.get("$ref"))
          .as("%s.capabilities.items must reference #/components/schemas/Capability", schemaName)
          .isEqualTo("#/components/schemas/Capability");
    }
  }

  @Test
  @DisplayName("Issue #171: defines optional balance endpoint while keeping four mandatory routes")
  @SuppressWarnings("unchecked")
  void definesOptionalBalanceEndpointAndPreservesMandatoryRoutes() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");

    // Four mandatory participant operations remain present.
    assertThat(paths)
        .containsKeys(
            "/finsim/v1/institution/health",
            "/finsim/v1/institution/capabilities",
            "/finsim/v1/payments",
            "/finsim/v1/payments/{transactionId}",
            "/finsim/v1/accounts/{accountReference}/balance");

    Map<String, Object> getOp =
        (Map<String, Object>)
            ((Map<String, Object>) paths.get("/finsim/v1/accounts/{accountReference}/balance"))
                .get("get");
    assertThat(getOp.get("operationId")).isEqualTo("getParticipantAccountBalance");

    List<Map<String, Object>> params = (List<Map<String, Object>>) getOp.get("parameters");
    assertThat(params)
        .noneMatch(p -> "#/components/parameters/IdempotencyKey".equals(p.get("$ref")));
    assertThat(params)
        .anySatisfy(
            p -> {
              assertThat(p.get("name")).isEqualTo("accountReference");
              assertThat(p.get("in")).isEqualTo("path");
              assertThat(p.get("required")).isEqualTo(true);
            });
    assertThat(params)
        .anySatisfy(
            p -> {
              assertThat(p.get("name")).isEqualTo("currency");
              assertThat(p.get("in")).isEqualTo("query");
              assertThat(p.get("required")).isEqualTo(false);
              Map<String, Object> schema = (Map<String, Object>) p.get("schema");
              assertThat(schema.get("pattern")).isEqualTo("^[A-Z]{3}$");
            });

    Map<String, Object> responses = (Map<String, Object>) getOp.get("responses");
    assertThat(responses).containsKeys("200", "400", "404", "500");
  }

  @Test
  @DisplayName(
      "Issue #171: AccountBalance enforces 8 decimals without changing Money input precision")
  @SuppressWarnings("unchecked")
  void accountBalanceEnforcesEightDecimalsAndKeepsErrorCodesDistinct() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> schemas =
        (Map<String, Object>) ((Map<String, Object>) doc.get("components")).get("schemas");

    Map<String, Object> balance = (Map<String, Object>) schemas.get("AccountBalance");
    assertThat((List<String>) balance.get("required"))
        .containsExactly("accountReference", "money", "provenance");

    Map<String, Object> props = (Map<String, Object>) balance.get("properties");
    Map<String, Object> moneyAllOfParent = (Map<String, Object>) props.get("money");
    List<Map<String, Object>> allOf = (List<Map<String, Object>>) moneyAllOfParent.get("allOf");
    assertThat(allOf.get(0).get("$ref")).isEqualTo("#/components/schemas/Money");
    Map<String, Object> amountOverride =
        (Map<String, Object>) ((Map<String, Object>) allOf.get(1).get("properties")).get("amount");
    assertThat(amountOverride.get("pattern")).isEqualTo("^\\d+\\.\\d{8}$");
    assertThat((List<String>) amountOverride.get("examples")).contains("0.00000000");

    // Payment input precision on Money remains unchanged (exact existing pattern allowing 1..8
    // decimals).
    Map<String, Object> moneySchema = (Map<String, Object>) schemas.get("Money");
    Map<String, Object> moneyAmount =
        (Map<String, Object>) ((Map<String, Object>) moneySchema.get("properties")).get("amount");
    String moneyPattern = String.valueOf(moneyAmount.get("pattern"));
    assertThat(moneyPattern).isEqualTo("^\\d+(\\.\\d{1,8})?$");
    assertThat("100").matches(moneyPattern);
    assertThat("100.00").matches(moneyPattern);
    assertThat("0.00000001").matches(moneyPattern);
    assertThat("100.123456789").doesNotMatch(moneyPattern);
    assertThat("-1.00").doesNotMatch(moneyPattern);

    assertThat(ApiErrorCode.find("ACCOUNT_NOT_FOUND")).isPresent();
    assertThat(ApiErrorCode.find("INTERNAL_ERROR")).isPresent();
    assertThat(ApiErrorCode.find("AC01")).isEmpty();
    assertThat(ReasonCode.isKnown("AC01")).isTrue();
  }
}

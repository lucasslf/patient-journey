package br.com.oncotimeline.documents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CriticalLabAlertEvaluatorTest {

  @Test
  void fixedThresholdsAreStrict() {
    assertTrue(evaluate("neutrophils", "999", "=", "/µL").isPresent());
    assertTrue(evaluate("neutrophils", "1000", "=", "/µL").isEmpty());
    assertTrue(evaluate("hemoglobin", "6.9", "=", "g/dL").isPresent());
    assertTrue(evaluate("hemoglobin", "7.0", "=", "g/dL").isEmpty());
    assertTrue(evaluate("platelets", "19999", "=", "/µL").isPresent());
    assertTrue(evaluate("platelets", "20000", "=", "/µL").isEmpty());
  }

  @Test
  void comparatorsMustDefinitelyEstablishCriticalValue() {
    assertTrue(evaluate("hemoglobin", "7", "<", "g/dL").isPresent());
    assertTrue(evaluate("hemoglobin", "6.9", "<=", "g/dL").isPresent());
    assertTrue(evaluate("hemoglobin", "7.5", "<", "g/dL").isEmpty());
    assertTrue(evaluate("hemoglobin", "7", "<=", "g/dL").isEmpty());
    assertTrue(evaluate("hemoglobin", "6", ">", "g/dL").isEmpty());
    assertTrue(evaluate("hemoglobin", "6", ">=", "g/dL").isEmpty());
    assertTrue(evaluate("neutrophils", "1000", "<", "/µL").isPresent());
    assertTrue(evaluate("neutrophils", "1001", "<", "/µL").isEmpty());
    assertTrue(evaluate("platelets", "20000", "<=", "/µL").isEmpty());
  }

  @Test
  void percentWrongUnitMissingAndUnknownNeverAlert() {
    assertTrue(evaluate("neutrophils_percent", "1", "=", "%").isEmpty());
    assertTrue(evaluate("platelets_percent", "1", "=", "%").isEmpty());
    assertTrue(evaluate("neutrophils", "1", "=", "%").isEmpty());
    assertTrue(evaluate("hemoglobin", "6", "=", "g/L").isEmpty());
    assertTrue(evaluate("hemoglobin", "6", "=", null).isEmpty());
    assertTrue(CriticalLabAlertEvaluator.evaluate(
        "hemoglobin", "Hemoglobina", null, "=", "g/dL").isEmpty());
    assertTrue(evaluate("leukocytes", "1", "=", "/µL").isEmpty());
    assertTrue(evaluate("hemoglobin", "6", "!=", "g/dL").isEmpty());
  }

  @Test
  void candidateCarriesRuleSnapshot() {
    var candidate = evaluate("neutrophils", "850", "=", "/µL").orElseThrow();
    assertEquals("neutrophils_low", candidate.ruleCode());
    assertEquals(new BigDecimal("1000"), candidate.threshold());
    assertEquals("/µL", candidate.unit());
  }

  private java.util.Optional<CriticalLabAlertEvaluator.Candidate> evaluate(
      String parameterCode, String value, String comparator, String unit) {
    return CriticalLabAlertEvaluator.evaluate(
        parameterCode, parameterCode, new BigDecimal(value), comparator, unit);
  }
}

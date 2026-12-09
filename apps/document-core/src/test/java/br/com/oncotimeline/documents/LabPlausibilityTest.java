package br.com.oncotimeline.documents;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class LabPlausibilityTest {

  @Test
  void absurdValuesNeverAlert() {
    assertTrue(CriticalLabAlertEvaluator.evaluate(
        "platelets", "Plaquetas", new BigDecimal("0"), "=", "/µL").isEmpty());
    assertTrue(CriticalLabAlertEvaluator.evaluate(
        "hemoglobin", "Hemoglobina", new BigDecimal("-2"), "=", "g/dL").isEmpty());
    // Real criticals still alert.
    assertTrue(CriticalLabAlertEvaluator.evaluate(
        "platelets", "Plaquetas", new BigDecimal("2000"), "=", "/µL").isPresent());
  }

  @Test
  void decimalSlipAndReferenceSuspicion() {
    assertTrue(LabPlausibility.isHardImplausible(
        "hemoglobin", new BigDecimal("65"), "g/dL"));
    assertTrue(LabPlausibility.isSuspiciousVsReference(
        new BigDecimal("850"), new BigDecimal("150000"), new BigDecimal("400000")));
    assertFalse(LabPlausibility.isSuspiciousVsReference(
        new BigDecimal("19000"), new BigDecimal("150000"), new BigDecimal("400000")));
  }

  @Test
  void negativeCountRejectedStrictSalvagedLenient() {
    var normalizer = new LabResultNormalizer();
    var input = new LabResultInput(null, "Plaquetas", "-500", null, "/µL",
        null, null, null, LocalDate.of(2026, 4, 18));
    assertThrows(InvalidLabResultException.class,
        () -> normalizer.normalizeAll(List.of(input), LocalDate.of(2026, 4, 18)));
    var lenient = normalizer.normalizeAllLenient(
        List.of(input), LocalDate.of(2026, 4, 18));
    assertTrue(lenient.partial());
    assertTrue(lenient.results().get(0).valueNumeric() == null);
  }
}

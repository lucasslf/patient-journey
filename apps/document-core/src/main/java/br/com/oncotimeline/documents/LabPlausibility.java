package br.com.oncotimeline.documents;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;

/**
 * Absurd-value guardrails (adversarial M8). These are NOT clinical cutoffs:
 * only values that cannot be a real printed result for the parameter
 * (negative counts, zero hemoglobin/platelets, percent above 100, or orders
 * of magnitude beyond any survivable/recorded range, e.g. a decimal slip
 * turning Hb 6.5 into 65) are "hard implausible" and must not fire or
 * suppress a critical alert on their own. Values merely far outside the
 * printed reference range (possible decimal slip) are "suspicious": flagged
 * for human review, but a critical alert still fires (fail toward alerting).
 */
public final class LabPlausibility {

  private static final Set<String> NON_NEGATIVE = Set.of(
      "neutrophils", "platelets", "leukocytes", "lymphocytes", "monocytes",
      "eosinophils", "basophils", "hemoglobin", "hematocrit",
      "red_blood_cells", "creatinine", "urea", "glucose", "sodium",
      "potassium", "calcium", "albumin", "ast", "alt",
      "alkaline_phosphatase", "c_reactive_protein",
      "bilirubin_total", "bilirubin_direct", "bilirubin_indirect");

  private static final Set<String> ZERO_IMPLAUSIBLE = Set.of(
      "neutrophils", "platelets", "leukocytes", "hemoglobin",
      "hematocrit", "red_blood_cells");

  /** Canonical-unit absurd upper bounds (decimal-slip territory). */
  private static final Map<String, BigDecimal> ABSURD_ABOVE = Map.of(
      "hemoglobin", new BigDecimal("30"),        // g/dL
      "platelets", new BigDecimal("3000000"),    // /µL
      "neutrophils", new BigDecimal("500000"),   // /µL
      "leukocytes", new BigDecimal("1000000"),   // /µL
      "hematocrit", new BigDecimal("100"));      // %

  private LabPlausibility() {
  }

  public static boolean isNegativeImplausible(String parameterCode, BigDecimal value) {
    return value != null && value.signum() < 0
        && parameterCode != null
        && (NON_NEGATIVE.contains(parameterCode) || parameterCode.endsWith("_percent"));
  }

  /** Hard implausible: never trusted for alerting. */
  public static boolean isHardImplausible(
      String parameterCode, BigDecimal value, String unit) {
    if (parameterCode == null || value == null) {
      return false;
    }
    if (isNegativeImplausible(parameterCode, value)) {
      return true;
    }
    if (value.signum() == 0 && ZERO_IMPLAUSIBLE.contains(parameterCode)) {
      return true;
    }
    if ("%".equals(unit) && value.compareTo(new BigDecimal("100")) > 0) {
      return true;
    }
    BigDecimal absurd = ABSURD_ABOVE.get(parameterCode);
    return absurd != null && value.compareTo(absurd) > 0;
  }

  /** Suspicious vs printed reference range: flag, but still alert. */
  public static boolean isSuspiciousVsReference(
      BigDecimal value, BigDecimal referenceLow, BigDecimal referenceHigh) {
    if (value == null || value.signum() <= 0) {
      return false;
    }
    if (referenceHigh != null && referenceHigh.signum() > 0
        && value.compareTo(referenceHigh.multiply(new BigDecimal("100"))) > 0) {
      return true;
    }
    return referenceLow != null && referenceLow.signum() > 0
        && value.multiply(new BigDecimal("100")).compareTo(referenceLow) < 0;
  }

  public static boolean needsReview(LabResultNormalizer.NormalizedLabResult result) {
    return result != null && result.valueNumeric() != null
        && (isHardImplausible(result.parameterCode(), result.valueNumeric(), result.unit())
            || isSuspiciousVsReference(
                result.valueNumeric(), result.referenceLow(), result.referenceHigh()));
  }
}

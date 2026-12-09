package br.com.oncotimeline.documents;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * The three fixed critical-lab rules from PRD RF-28.
 *
 * <p>Shared by the extraction worker and the API so an alert is evaluated the
 * same way at extraction completion, patient confirmation/correction, and
 * doctor validation/correction. Only canonical absolute-count units can
 * trigger: percent variants have distinct parameter codes (for example
 * {@code neutrophils_percent}) and never match.
 *
 * <p>Comparator semantics are deliberately conservative: a result alerts
 * only when every value consistent with its comparator is strictly below
 * the threshold. Thus {@code Hb < 7} and {@code Hb <= 6.9} alert, while
 * {@code Hb < 7.5}, {@code Hb <= 7}, {@code Hb > 6}, and {@code Hb >= 6} do
 * not, because they do not definitely establish a value below 7.
 */
public final class CriticalLabAlertEvaluator {

  public static final List<Rule> RULES = List.of(
      new Rule("neutrophils_low", "neutrophils", new BigDecimal("1000"), "/µL"),
      new Rule("hemoglobin_low", "hemoglobin", new BigDecimal("7.0"), "g/dL"),
      new Rule("platelets_low", "platelets", new BigDecimal("20000"), "/µL"));

  private CriticalLabAlertEvaluator() {
  }

  public static Optional<Candidate> evaluate(
      String parameterCode,
      String parameterName,
      BigDecimal valueNumeric,
      String comparator,
      String unit) {
    if (parameterCode == null || valueNumeric == null || unit == null) {
      return Optional.empty();
    }
    // M8: absurd values (negative/zero/decimal-slip) never fire an alert.
    if (LabPlausibility.isHardImplausible(parameterCode, valueNumeric, unit)) {
      return Optional.empty();
    }
    return RULES.stream()
        .filter(rule -> rule.parameterCode().equals(parameterCode))
        .filter(rule -> rule.unit().equals(unit))
        .filter(rule -> definitelyBelow(valueNumeric, comparator, rule.threshold()))
        .map(rule -> new Candidate(
            rule.code(),
            rule.parameterCode(),
            parameterName,
            valueNumeric,
            comparator == null || comparator.isBlank() ? "=" : comparator,
            unit,
            rule.threshold()))
        .findFirst();
  }

  public static Optional<Candidate> evaluate(LabResultNormalizer.NormalizedLabResult result) {
    if (result == null) {
      return Optional.empty();
    }
    return evaluate(
        result.parameterCode(),
        result.parameterName(),
        result.valueNumeric(),
        result.comparator(),
        result.unit());
  }

  static boolean definitelyBelow(BigDecimal value, String comparator, BigDecimal threshold) {
    String effectiveComparator = comparator == null || comparator.isBlank() ? "=" : comparator;
    return switch (effectiveComparator) {
      case "=" -> value.compareTo(threshold) < 0;
      // "< 1000" means the true value is below 1000. "< 1001" does not
      // definitely establish that, so the bound itself must be <= threshold.
      case "<" -> value.compareTo(threshold) <= 0;
      // "<= 999" is definitely below 1000; "<= 1000" is not.
      case "<=" -> value.compareTo(threshold) < 0;
      // Lower-bound comparators never prove the value is below a threshold.
      case ">", ">=" -> false;
      default -> false;
    };
  }

  public record Rule(
      String code,
      String parameterCode,
      BigDecimal threshold,
      String unit) {
  }

  public record Candidate(
      String ruleCode,
      String parameterCode,
      String parameterName,
      BigDecimal valueNumeric,
      String comparator,
      String unit,
      BigDecimal threshold) {
  }
}

package br.com.oncotimeline.documents;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Normalizes objective lab data before it is stored. Brazilian decimal commas
 * and thousands separators are accepted; Segmentados maps to neutrophils.
 *
 * <p>Shared by the API (patient/doctor confirmation) and the extraction
 * worker, so both apply exactly the same rules. Plain Java: no Spring, no
 * HTTP types; invalid input raises {@link InvalidLabResultException}.
 */
public class LabResultNormalizer {

  private static final Map<String, String> PARAMETER_ALIASES = Map.ofEntries(
      Map.entry("segmentados", "neutrophils"),
      Map.entry("neutrofilos", "neutrophils"),
      Map.entry("neutrophils", "neutrophils"),
      Map.entry("hemoglobina", "hemoglobin"),
      Map.entry("hemoglobin", "hemoglobin"),
      Map.entry("hb", "hemoglobin"),
      Map.entry("plaquetas", "platelets"),
      Map.entry("platelets", "platelets"),
      Map.entry("leucocitos", "leukocytes"),
      Map.entry("leukocytes", "leukocytes"),
      Map.entry("hematocrito", "hematocrit"),
      Map.entry("hematocrit", "hematocrit"),
      Map.entry("hemacias", "red_blood_cells"),
      Map.entry("eritrocitos", "red_blood_cells"),
      Map.entry("linfocitos", "lymphocytes"),
      Map.entry("monocitos", "monocytes"),
      Map.entry("eosinofilos", "eosinophils"),
      Map.entry("basofilos", "basophils"),
      Map.entry("creatinina", "creatinine"),
      Map.entry("ureia", "urea"),
      Map.entry("glicose", "glucose"),
      Map.entry("bilirrubina total", "bilirubin_total"),
      Map.entry("bilirrubina direta", "bilirubin_direct"),
      Map.entry("bilirrubina indireta", "bilirubin_indirect"),
      Map.entry("tgo", "ast"),
      Map.entry("ast", "ast"),
      Map.entry("tgp", "alt"),
      Map.entry("alt", "alt"),
      Map.entry("fosfatase alcalina", "alkaline_phosphatase"),
      Map.entry("albumina", "albumin"),
      Map.entry("sodio", "sodium"),
      Map.entry("potassio", "potassium"),
      Map.entry("calcio", "calcium"),
      Map.entry("proteina c reativa", "c_reactive_protein"),
      Map.entry("neutrofilos segmentados", "neutrophils"),
      Map.entry("segmentados neutrofilos", "neutrophils"),
      Map.entry("contagem de plaquetas", "platelets"),
      Map.entry("hemoglobina hb", "hemoglobin"),
      Map.entry("pcr", "c_reactive_protein"));

  private static final Set<String> CELL_COUNT_PARAMETERS = Set.of(
      "neutrophils", "platelets", "leukocytes", "lymphocytes", "monocytes",
      "eosinophils", "basophils");

  public List<NormalizedLabResult> normalizeAll(
      List<LabResultInput> inputs, LocalDate documentDate) {
    if (inputs == null) {
      return List.of();
    }
    List<NormalizedLabResult> normalized = inputs.stream()
        .map(input -> normalize(input, documentDate))
        .toList();
    return dedupe(normalized, false).results();
  }

  /**
   * Extraction-mode normalization: one duplicate, synonym, or unparseable row
   * must never discard the rest of the document (and its critical alerts).
   * Bad rows are salvaged as text when possible or skipped, conflicting
   * duplicates keep the first row, and {@code partial} flags that something
   * was dropped so callers can surface a partial extraction.
   */
  public LenientResult normalizeAllLenient(
      List<LabResultInput> inputs, LocalDate documentDate) {
    if (inputs == null || inputs.isEmpty()) {
      return new LenientResult(List.of(), 0, false);
    }
    List<NormalizedLabResult> normalized = new ArrayList<>();
    int skipped = 0;
    for (LabResultInput input : inputs) {
      try {
        normalized.add(normalize(input, documentDate));
      } catch (InvalidLabResultException e) {
        NormalizedLabResult salvaged = salvageAsText(input, documentDate);
        if (salvaged != null) {
          normalized.add(salvaged);
        }
        skipped++;
      }
    }
    LenientResult deduped = dedupe(normalized, true);
    return new LenientResult(
        deduped.results(), skipped, skipped > 0 || deduped.partial());
  }

  private LenientResult dedupe(List<NormalizedLabResult> normalized, boolean lenient) {
    Map<String, NormalizedLabResult> byKey = new LinkedHashMap<>();
    boolean partial = false;
    for (NormalizedLabResult result : normalized) {
      String key = result.parameterCode() + "|" + result.unit() + "|" + result.resultDate();
      NormalizedLabResult existing = byKey.get(key);
      if (existing == null) {
        byKey.put(key, result);
      } else if (sameValue(existing, result)) {
        // Synonym pair (Neutrófilos + Segmentados, Hemoglobina + Hb) or an
        // exact repeat: one row is enough.
        continue;
      } else if (lenient) {
        partial = true;
      } else {
        throw invalid("Há resultados laboratoriais duplicados para o mesmo parâmetro.");
      }
    }
    return new LenientResult(List.copyOf(byKey.values()), 0, partial);
  }

  private static boolean sameValue(NormalizedLabResult a, NormalizedLabResult b) {
    boolean numericEqual = a.valueNumeric() == null
        ? b.valueNumeric() == null
        : b.valueNumeric() != null && a.valueNumeric().compareTo(b.valueNumeric()) == 0;
    return numericEqual
        && java.util.Objects.equals(a.comparator(), b.comparator())
        && java.util.Objects.equals(a.valueText(), b.valueText());
  }

  private NormalizedLabResult salvageAsText(LabResultInput input, LocalDate documentDate) {
    if (input == null || input.parameterName() == null || input.parameterName().isBlank()) {
      return null;
    }
    String text = blankToNull(input.valueText()) != null
        ? blankToNull(input.valueText()) : blankToNull(input.value());
    if (text == null) {
      return null;
    }
    String parameterName = input.parameterName().trim();
    return new NormalizedLabResult(
        parameterCode(parameterName), parameterName, null, text, "=",
        blankToNull(input.unit()), blankToNull(input.value()),
        blankToNull(input.unit()), null, null,
        blankToNull(input.referenceText()),
        input.resultDate() != null ? input.resultDate() : documentDate);
  }

  public record LenientResult(
      List<NormalizedLabResult> results, int skippedRows, boolean partial) {
  }

  public NormalizedLabResult normalize(LabResultInput input, LocalDate documentDate) {
    if (input == null || input.parameterName() == null || input.parameterName().isBlank()) {
      throw invalid("Informe o nome do parâmetro laboratorial.");
    }
    String parameterName = input.parameterName().trim();
    // Supplied/model parameterCode is never trusted: derive from printed name.
    String parameterCode = parameterCode(parameterName);
    String originalUnit = blankToNull(input.unit());
    boolean percent = "%".equals(originalUnit) || parameterName.contains("%")
        || stripAccents(parameterName).toLowerCase(Locale.ROOT).contains("percentual");
    if (percent && CELL_COUNT_PARAMETERS.contains(parameterCode)
        && !parameterCode.endsWith("_percent")) {
      parameterCode = parameterCode + "_percent";
    }

    ParsedValue parsed = null;
    BigDecimal value = null;
    String comparator = "=";
    if (input.value() != null && !input.value().isBlank()) {
      parsed = parseBrazilianNumber(input.value());
      comparator = parsed.comparator();
      value = parsed.value();
    } else if (input.valueText() == null || input.valueText().isBlank()) {
      throw invalid("Informe o valor do resultado laboratorial.");
    }

    // M8: a negative count/concentration is a misread, never a result.
    // Lenient extraction salvages it as text; strict correction rejects it.
    if (LabPlausibility.isNegativeImplausible(parameterCode, value)) {
      throw invalid("Valor laboratorial negativo implausível; confira o documento original.");
    }
    UnitConversion conversion = unitConversion(parameterCode, originalUnit);
    if (value != null) {
      value = convert(value, conversion);
    }
    BigDecimal referenceLow = parseOptional(input.referenceLow(), conversion);
    BigDecimal referenceHigh = parseOptional(input.referenceHigh(), conversion);
    if (referenceLow != null && referenceHigh != null
        && referenceLow.compareTo(referenceHigh) > 0) {
      // A broken reference range must not discard the result itself.
      referenceLow = null;
      referenceHigh = null;
    }

    return new NormalizedLabResult(
        parameterCode,
        parameterName,
        value,
        blankToNull(input.valueText()),
        comparator,
        conversion.unit(),
        blankToNull(input.value()),
        originalUnit,
        referenceLow,
        referenceHigh,
        blankToNull(input.referenceText()),
        input.resultDate() != null ? input.resultDate() : documentDate);
  }

  static ParsedValue parseBrazilianNumber(String raw) {
    String text = raw == null ? "" : raw.trim().replace('\u00a0', ' ');
    if (text.startsWith("≤")) {
      text = "<=" + text.substring(1).trim();
    } else if (text.startsWith("≥")) {
      text = ">=" + text.substring(1).trim();
    }
    String comparator = "=";
    for (String candidate : List.of("<=", ">=", "<", ">", "=")) {
      if (text.startsWith(candidate)) {
        comparator = candidate;
        text = text.substring(candidate.length()).trim();
        break;
      }
    }
    // Footnote markers printed after the value (850 *, 850†, 850 (1)).
    text = text.replaceAll("[*†‡#]+\\s*$", "").replaceAll("\\(\\d+\\)\\s*$", "").trim();
    String compact = text.replace(" ", "");
    try {
      String normalized;
      if (compact.contains(",")) {
        normalized = compact.replace(".", "").replace(',', '.');
      } else if (compact.matches("-?\\d{1,3}(\\.\\d{3})+")) {
        normalized = compact.replace(".", "");
      } else {
        normalized = compact;
      }
      return new ParsedValue(comparator, new BigDecimal(normalized));
    } catch (NumberFormatException e) {
      throw invalid("Valor laboratorial inválido.");
    }
  }

  private BigDecimal parseOptional(String raw, UnitConversion conversion) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return convert(parseBrazilianNumber(raw).value(), conversion);
    } catch (InvalidLabResultException e) {
      return null;
    }
  }

  private BigDecimal convert(BigDecimal value, UnitConversion conversion) {
    BigDecimal converted = conversion.divisor() != null
        ? value.divide(conversion.divisor(), 6, RoundingMode.HALF_UP)
        : value.multiply(conversion.multiplier());
    BigDecimal stripped = converted.stripTrailingZeros();
    return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
  }

  private String parameterCode(String parameterName) {
    String key = stripAccents(parameterName).toLowerCase(Locale.ROOT)
        .replaceAll("\\([^)]*\\)", " ")
        .replaceAll("[^a-z0-9]+", " ")
        .trim().replaceAll("\\s+", " ");
    String alias = PARAMETER_ALIASES.get(key);
    if (alias != null) {
      return alias;
    }
    // Token rules for printed variants the exact-alias table cannot enumerate.
    if (!key.contains("glicada")
        && (key.contains("hemoglobina") || List.of(key.split(" ")).contains("hb"))) {
      return "hemoglobin";
    }
    if (key.contains("plaquetas")) {
      return "platelets";
    }
    if (key.contains("segmentados") || key.contains("neutrofilos")) {
      return "neutrophils";
    }
    return slug(parameterName);
  }

  private UnitConversion unitConversion(String parameterCode, String originalUnit) {
    if (originalUnit == null) {
      return UnitConversion.of(null, BigDecimal.ONE);
    }
    String unit = originalUnit.trim().replace('μ', 'µ');
    String key = stripAccents(unit).toLowerCase(Locale.ROOT)
        .replace(" ", "").replace("³", "3").replace("µ", "u");

    if ("%".equals(unit)) {
      return UnitConversion.of("%", BigDecimal.ONE);
    }
    if (CELL_COUNT_PARAMETERS.contains(parameterCode)) {
      if (Set.of("/ul", "/mm3", "mm3", "cel/ul", "celulas/ul", "cells/ul",
          "cel/mm3", "celulas/mm3", "cells/mm3").contains(key)) {
        return UnitConversion.of("/µL", BigDecimal.ONE);
      }
      if (Set.of("x10^3/ul", "10^3/ul", "10^3/mm3", "mil/mm3", "x10^9/l", "10^9/l",
          "x103/ul", "103/ul", "x103/mm3", "103/mm3", "k/ul", "mil/ul")
          .contains(key)) {
        return UnitConversion.of("/µL", new BigDecimal("1000"));
      }
    }
    if ("red_blood_cells".equals(parameterCode)
        && Set.of("x10^6/ul", "10^6/ul", "milhoes/mm3", "x10^12/l", "10^12/l").contains(key)) {
      return UnitConversion.of("10^6/µL", BigDecimal.ONE);
    }
    if ("hemoglobin".equals(parameterCode) || "albumin".equals(parameterCode)) {
      if (Set.of("g/dl", "g%", "g/100ml").contains(key)) {
        return UnitConversion.of("g/dL", BigDecimal.ONE);
      }
      if ("g/l".equals(key)) {
        return UnitConversion.divideBy("g/dL", BigDecimal.TEN);
      }
    }
    if ("hematocrit".equals(parameterCode) && "l/l".equals(key)) {
      return UnitConversion.of("%", new BigDecimal("100"));
    }
    if ("creatinine".equals(parameterCode)) {
      if ("mg/dl".equals(key)) {
        return UnitConversion.of("mg/dL", BigDecimal.ONE);
      }
      if ("umol/l".equals(key)) {
        return UnitConversion.divideBy("mg/dL", new BigDecimal("88.4"));
      }
    }
    if ("glucose".equals(parameterCode)) {
      if ("mg/dl".equals(key)) {
        return UnitConversion.of("mg/dL", BigDecimal.ONE);
      }
      if ("mmol/l".equals(key)) {
        return UnitConversion.of("mg/dL", new BigDecimal("18.01559"));
      }
    }
    if (parameterCode.startsWith("bilirubin")) {
      if ("mg/dl".equals(key)) {
        return UnitConversion.of("mg/dL", BigDecimal.ONE);
      }
      if ("umol/l".equals(key)) {
        return UnitConversion.divideBy("mg/dL", new BigDecimal("17.1"));
      }
    }
    if (Set.of("sodium", "potassium").contains(parameterCode)
        && Set.of("mmol/l", "meq/l").contains(key)) {
      return UnitConversion.of("mmol/L", BigDecimal.ONE);
    }
    if ("calcium".equals(parameterCode)) {
      if ("mg/dl".equals(key)) {
        return UnitConversion.of("mg/dL", BigDecimal.ONE);
      }
      if ("mmol/l".equals(key)) {
        return UnitConversion.of("mg/dL", new BigDecimal("4.008"));
      }
    }
    if (Set.of("ast", "alt", "alkaline_phosphatase").contains(parameterCode)
        && Set.of("u/l", "ui/l").contains(key)) {
      return UnitConversion.of("U/L", BigDecimal.ONE);
    }
    if ("c_reactive_protein".equals(parameterCode)) {
      if ("mg/l".equals(key)) {
        return UnitConversion.of("mg/L", BigDecimal.ONE);
      }
      if ("mg/dl".equals(key)) {
        return UnitConversion.of("mg/L", BigDecimal.TEN);
      }
    }
    return UnitConversion.of(unit, BigDecimal.ONE);
  }

  private static String slug(String text) {
    String slug = stripAccents(text).toLowerCase(Locale.ROOT)
        .replaceAll("[^a-z0-9]+", "_")
        .replaceAll("^_+|_+$", "");
    return slug.isBlank() ? "parameter" : slug;
  }

  private static String stripAccents(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "");
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }

  private static InvalidLabResultException invalid(String message) {
    return new InvalidLabResultException(message);
  }

  public record ParsedValue(String comparator, BigDecimal value) {
  }

  public record NormalizedLabResult(
      String parameterCode,
      String parameterName,
      BigDecimal valueNumeric,
      String valueText,
      String comparator,
      String unit,
      String originalValue,
      String originalUnit,
      BigDecimal referenceLow,
      BigDecimal referenceHigh,
      String referenceText,
      LocalDate resultDate) {
  }

  private record UnitConversion(String unit, BigDecimal multiplier, BigDecimal divisor) {
    static UnitConversion of(String unit, BigDecimal multiplier) {
      return new UnitConversion(unit, multiplier, null);
    }

    static UnitConversion divideBy(String unit, BigDecimal divisor) {
      return new UnitConversion(unit, BigDecimal.ONE, divisor);
    }
  }
}

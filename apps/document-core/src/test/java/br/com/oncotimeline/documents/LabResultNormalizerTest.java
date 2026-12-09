package br.com.oncotimeline.documents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class LabResultNormalizerTest {

  private final LabResultNormalizer normalizer = new LabResultNormalizer();

  @Test
  void mapsSegmentadosToNeutrophilsAndNormalizesUnits() {
    var result = normalizer.normalize(input("Segmentados", "850", "/mm3"), LocalDate.now());

    assertEquals("neutrophils", result.parameterCode());
    assertEquals(new BigDecimal("850"), result.valueNumeric());
    assertEquals("/µL", result.unit());
  }

  @Test
  void parsesBrazilianDecimalCommaAndThousandsSeparator() {
    var hemoglobin = normalizer.normalize(input("Hemoglobina", "6,8", "g/dL"), LocalDate.now());
    var platelets = normalizer.normalize(input("Plaquetas", "19.500", "/mm3"), LocalDate.now());

    assertEquals("hemoglobin", hemoglobin.parameterCode());
    assertEquals(new BigDecimal("6.8"), hemoglobin.valueNumeric());
    assertEquals("platelets", platelets.parameterCode());
    assertEquals(new BigDecimal("19500"), platelets.valueNumeric());
  }

  @Test
  void convertsThousandsOfCellsPerMicroliter() {
    var result = normalizer.normalize(input("Segmentados", "0,85", "x10^3/µL"), LocalDate.now());

    assertEquals(new BigDecimal("850"), result.valueNumeric());
    assertEquals("/µL", result.unit());
  }

  @Test
  void preservesComparatorAndConvertsReferenceRange() {
    var result = normalizer.normalize(new LabResultInput(
        null, "Hemoglobina", "<68", null, "g/L", "120", "155", "120 a 155 g/L", null),
        LocalDate.now());

    assertEquals("<", result.comparator());
    assertEquals(new BigDecimal("6.8"), result.valueNumeric());
    assertEquals(new BigDecimal("12"), result.referenceLow());
    assertEquals(new BigDecimal("15.5"), result.referenceHigh());
    assertEquals("g/dL", result.unit());
  }

  @Test
  void rejectsInvalidNumericValue() {
    assertThrows(InvalidLabResultException.class,
        () -> normalizer.normalize(input("Hemoglobina", "abc", "g/dL"), LocalDate.now()));
  }

  @Test
  void suppliedParameterCodeNeverOverridesPrintedName() {
    var spoofed = normalizer.normalize(new LabResultInput(
        "neutrophils", "Hemoglobina", "6,8", null, "g/dL", null, null, null, null),
        LocalDate.now());
    assertEquals("hemoglobin", spoofed.parameterCode());
    assertTrue(CriticalLabAlertEvaluator.evaluate(spoofed).isPresent());

    var suppressed = normalizer.normalize(new LabResultInput(
        "neutrophils_percent", "Segmentados", "850", null, "/mm3", null, null, null, null),
        LocalDate.now());
    assertEquals("neutrophils", suppressed.parameterCode());
    assertTrue(CriticalLabAlertEvaluator.evaluate(suppressed).isPresent());
  }

  @Test
  void aliasAndUnitVariantsNormalizeAndAlert() {
    record Case(String name, String value, String unit, String code) {
    }
    List<Case> cases = List.of(
        new Case("Neutrófilos segmentados", "850", "células/mm³", "neutrophils"),
        new Case("Segmentados", "0,85", "x10³/µL", "neutrophils"),
        new Case("Segmentados", "0,85", "K/µL", "neutrophils"),
        new Case("Contagem de plaquetas", "19.500", "/mm3", "platelets"),
        new Case("Plaquetas", "19,5", "x10³/µL", "platelets"),
        new Case("Hemoglobina (Hb)", "6,8", "g%", "hemoglobin"),
        new Case("Hb", "6,8", "g/dL", "hemoglobin"));
    for (Case c : cases) {
      var result = normalizer.normalize(input(c.name(), c.value(), c.unit()), LocalDate.now());
      assertEquals(c.code(), result.parameterCode(), c.toString());
      assertTrue(CriticalLabAlertEvaluator.evaluate(result).isPresent(), c.toString());
    }
  }

  @Test
  void percentOnlySegmentadosDoesNotInventAbsolute() {
    var result = normalizer.normalize(input("Segmentados", "55,0", "%"), LocalDate.now());
    assertEquals("neutrophils_percent", result.parameterCode());
    assertFalse(CriticalLabAlertEvaluator.evaluate(result).isPresent());
  }

  @Test
  void synonymDuplicatesDedupeAndBadRowDoesNotKillExtraction() {
    var lenient = normalizer.normalizeAllLenient(List.of(
        input("Neutrófilos", "850", "/mm3"),
        input("Segmentados", "850", "/mm3"),
        input("Hemoglobina", "6,8", "g/dL"),
        input("Hb", "6,8", "g/dL"),
        input("Plaquetas", "≤19.500", "/mm3"),
        input("Leucócitos", "800-900", "/mm3")), LocalDate.now());

    assertEquals(4, lenient.results().size());
    assertTrue(lenient.partial());
    var platelets = lenient.results().stream()
        .filter(r -> r.parameterCode().equals("platelets")).findFirst().orElseThrow();
    assertEquals("<=", platelets.comparator());
    assertTrue(CriticalLabAlertEvaluator.evaluate(platelets).isPresent());
    assertEquals(3, lenient.results().stream()
        .filter(r -> CriticalLabAlertEvaluator.evaluate(r).isPresent()).count());
  }

  @Test
  void footnoteMarkersAndUnicodeComparatorsParse() {
    var footnoted = normalizer.normalize(input("Segmentados", "850 *", "/mm3"), LocalDate.now());
    assertEquals(new BigDecimal("850"), footnoted.valueNumeric());
    var bounded = normalizer.normalize(input("Plaquetas", "≤19.500", "/mm3"), LocalDate.now());
    assertEquals("<=", bounded.comparator());
    assertEquals(new BigDecimal("19500"), bounded.valueNumeric());
  }

  private LabResultInput input(String name, String value, String unit) {
    return new LabResultInput(
        null, name, value, null, unit, null, null, null, null);
  }
}

package br.com.oncotimeline.documents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import br.com.oncotimeline.common.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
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

    assertEquals(new BigDecimal("850.00").stripTrailingZeros(), result.valueNumeric());
    assertEquals("/µL", result.unit());
  }

  @Test
  void preservesComparatorAndConvertsReferenceRange() {
    var result = normalizer.normalize(new DocumentDtos.LabResultInput(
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
    ApiException error = assertThrows(ApiException.class,
        () -> normalizer.normalize(input("Hemoglobina", "abc", "g/dL"), LocalDate.now()));

    assertEquals("invalid_lab_result", error.getCodigo());
  }

  private DocumentDtos.LabResultInput input(String name, String value, String unit) {
    return new DocumentDtos.LabResultInput(
        null, name, value, null, unit, null, null, null, null);
  }
}

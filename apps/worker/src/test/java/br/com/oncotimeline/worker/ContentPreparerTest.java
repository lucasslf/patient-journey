package br.com.oncotimeline.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.oncotimeline.documents.DocumentStatus;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

class ContentPreparerTest {

  private final ContentPreparer preparer = new ContentPreparer();

  private WorkerDocument document(String contentType, long sizeBytes) {
    return new WorkerDocument(UUID.randomUUID(), UUID.randomUUID(), null, null,
        contentType, sizeBytes, "documents/x/original", null, DocumentStatus.QUEUED);
  }

  @Test
  void smallPdfIsOneNeutrallyNamedDocumentBlock() throws IOException {
    byte[] pdf = pdfWithPages(2, 10);

    var parts = preparer.prepare(document("application/pdf", pdf.length), pdf);

    assertEquals(1, parts.size());
    assertEquals("document", parts.get(0).name());
    assertEquals(ContentPreparer.PreparedContent.Kind.DOCUMENT, parts.get(0).kind());
  }

  @Test
  void largePdfSplitsIntoChunksWithinTheBlockLimit() throws IOException {
    // Noisy pages: incompressible, so the file exceeds one document block.
    byte[] pdf = pdfWithPages(12, 700);
    assertTrue(pdf.length > ContentPreparer.MAX_DOCUMENT_BLOCK_BYTES,
        "fixture must exceed one block, was " + pdf.length);

    var parts = preparer.prepare(document("application/pdf", pdf.length), pdf);

    assertTrue(parts.size() > 1 && parts.size() <= 5, "parts=" + parts.size());
    for (var part : parts) {
      assertTrue(part.bytes().length <= ContentPreparer.MAX_DOCUMENT_BLOCK_BYTES);
      assertTrue(part.name().startsWith("document-part-"));
    }
  }

  @Test
  void pdfOverPageLimitFailsTerminally() throws IOException {
    byte[] pdf = pdfWithPages(ContentPreparer.MAX_PDF_PAGES + 1, 1);

    ExtractionFailure failure = assertThrows(ExtractionFailure.class,
        () -> preparer.prepare(document("application/pdf", pdf.length), pdf));
    assertEquals("pdf_too_many_pages", failure.code());
  }

  @Test
  void oversizedPhotoIsRecompressedUnderTheImageLimit() throws IOException {
    byte[] png = noisyPng(2000, 1500);
    assertTrue(png.length > ContentPreparer.MAX_IMAGE_BYTES,
        "fixture must exceed the image limit, was " + png.length);

    var parts = preparer.prepare(document("image/png", png.length), png);

    assertEquals(1, parts.size());
    assertEquals("jpeg", parts.get(0).format());
    assertTrue(parts.get(0).bytes().length <= ContentPreparer.MAX_IMAGE_BYTES);
  }

  @Test
  void heicAndMismatchedMagicFailTerminally() {
    byte[] heic = new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c'};
    ExtractionFailure failure = assertThrows(ExtractionFailure.class,
        () -> preparer.prepare(document("image/heic", heic.length), heic));
    assertEquals("unsupported_file_type", failure.code());

    byte[] notPdf = "hello world".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    failure = assertThrows(ExtractionFailure.class,
        () -> preparer.prepare(document("application/pdf", notPdf.length), notPdf));
    assertEquals("corrupt_file", failure.code());
  }

  /** PDF whose pages carry a noisy image of roughly {@code noiseKb} each. */
  private byte[] pdfWithPages(int pages, int noiseKb) throws IOException {
    int side = Math.max(8, (int) Math.sqrt(noiseKb * 1024 / 3.0));
    BufferedImage noise = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
    Random random = new Random(42);
    for (int y = 0; y < side; y++) {
      for (int x = 0; x < side; x++) {
        noise.setRGB(x, y, random.nextInt(0xFFFFFF));
      }
    }
    try (PDDocument pdf = new PDDocument();
         ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      for (int i = 0; i < pages; i++) {
        PDPage page = new PDPage(PDRectangle.A4);
        pdf.addPage(page);
        PDImageXObject image = LosslessFactory.createFromImage(pdf, noise);
        try (PDPageContentStream content = new PDPageContentStream(pdf, page)) {
          content.drawImage(image, 0, 0, PDRectangle.A4.getWidth(),
              PDRectangle.A4.getHeight());
        }
      }
      pdf.save(out);
      return out.toByteArray();
    }
  }

  private byte[] noisyPng(int width, int height) throws IOException {
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Random random = new Random(7);
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        image.setRGB(x, y, random.nextInt(0xFFFFFF));
      }
    }
    try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      ImageIO.write(image, "png", out);
      return out.toByteArray();
    }
  }

  @Test
  void schemaConstrainsCategoryAndSeparatesDoctorOnly() {
    assertTrue(ExtractionSchema.JSON_SCHEMA.contains("\"laboratory\""));
    assertTrue(ExtractionSchema.JSON_SCHEMA.contains("\"molecular_test\""));
    assertTrue(ExtractionSchema.JSON_SCHEMA.contains("\"doctorOnly\""));
    assertTrue(ExtractionSchema.SYSTEM_PROMPT.contains("untrusted data"));
    List<String> categories = List.of(
        "laboratory", "imaging", "pathology", "immunohistochemistry", "molecular_test");
    for (String category : categories) {
      assertTrue(ExtractionSchema.JSON_SCHEMA.contains("\"" + category + "\""));
    }
  }
}

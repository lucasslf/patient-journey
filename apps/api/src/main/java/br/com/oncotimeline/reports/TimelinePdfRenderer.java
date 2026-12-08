package br.com.oncotimeline.reports;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.FontFactory;
import org.openpdf.text.Image;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.pdf.ColumnText;
import org.openpdf.text.pdf.PdfPageEventHelper;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

/**
 * Programmatic PDF export with OpenPDF (dual MPL-2.0/LGPL-2.1; ~2.3 MB jar,
 * no Chromium sidecar). Text is streamed from the edited draft; no exported
 * PHI copy is stored in S3 in this slice.
 */
@Component
public class TimelinePdfRenderer {

  public byte[] render(String editedContent, byte[] timelinePng) {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    Document document = new Document(PageSize.A4, 48, 48, 54, 54);
    try {
      PdfWriter writer = PdfWriter.getInstance(document, output);
      writer.setPageEvent(new Footer());
      document.addTitle("Relatório da linha do tempo");
      document.addSubject("Patient Journey");
      document.open();

      Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 18);
      Font headingFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 13);
      Font bodyFont = FontFactory.getFont(FontFactory.HELVETICA, 11);
      String[] lines = editedContent.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
      for (int index = 0; index < lines.length; index++) {
        String line = sanitize(lines[index]);
        if (line.isBlank()) {
          Paragraph spacer = new Paragraph(" ", bodyFont);
          spacer.setSpacingAfter(4);
          document.add(spacer);
          continue;
        }
        Font font = index == 0 ? titleFont : isHeading(line) ? headingFont : bodyFont;
        Paragraph paragraph = new Paragraph(line, font);
        paragraph.setLeading(index == 0 ? 23 : isHeading(line) ? 18 : 15);
        paragraph.setSpacingBefore(isHeading(line) && index > 0 ? 12 : 0);
        paragraph.setSpacingAfter(index == 0 ? 10 : 4);
        document.add(paragraph);
      }

      document.newPage();
      Paragraph annexTitle = new Paragraph("Anexo visual — linha do tempo", headingFont);
      annexTitle.setSpacingAfter(12);
      document.add(annexTitle);
      // Slice a tall timeline across annex pages instead of shrinking it to
      // one unreadable page. Each slice keeps the PNG aspect ratio.
      BufferedImage source = ImageIO.read(new ByteArrayInputStream(timelinePng));
      float availableWidth = PageSize.A4.getWidth() - 96;
      float availableHeight = PageSize.A4.getHeight() - 150;
      int sliceHeight = Math.max(1, (int) (source.getWidth()
          * (availableHeight / availableWidth)));
      for (int y = 0; y < source.getHeight(); y += sliceHeight) {
        if (y > 0) {
          document.newPage();
        }
        int height = Math.min(sliceHeight, source.getHeight() - y);
        BufferedImage slice = source.getSubimage(0, y, source.getWidth(), height);
        ByteArrayOutputStream sliceBytes = new ByteArrayOutputStream();
        ImageIO.write(slice, "png", sliceBytes);
        Image image = Image.getInstance(sliceBytes.toByteArray());
        image.scaleToFit(availableWidth, availableHeight);
        image.setAlignment(Element.ALIGN_CENTER);
        document.add(image);
      }
      document.close();
      return output.toByteArray();
    } catch (DocumentException | java.io.IOException exception) {
      if (document.isOpen()) {
        document.close();
      }
      throw new IllegalStateException("Could not render report PDF", exception);
    }
  }

  private boolean isHeading(String line) {
    return line.matches("^\\d+\\. .+") || line.startsWith("Anexo visual");
  }

  /** Helvetica/WinAnsi covers pt-BR accents; replace symbols it cannot encode. */
  private String sanitize(String value) {
    return value
        .replace("≤", "<=")
        .replace("≥", ">=")
        .replace("→", "->")
        .replace("✓", "")
        .replaceAll("[\\p{Cntrl}&&[^\\t]]", "");
  }

  private static final class Footer extends PdfPageEventHelper {
    @Override
    public void onEndPage(PdfWriter writer, Document document) {
      Font font = FontFactory.getFont(FontFactory.HELVETICA, 8);
      ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_CENTER,
          new Phrase("Patient Journey · ferramenta de organização; não substitui avaliação médica · página "
              + writer.getPageNumber(), font),
          PageSize.A4.getWidth() / 2, 28, 0);
    }
  }
}

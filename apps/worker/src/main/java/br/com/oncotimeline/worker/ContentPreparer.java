package br.com.oncotimeline.worker;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

/**
 * Turns the stored original into content blocks the Converse API accepts.
 *
 * <p>The upload cap is 25 MiB, but Converse limits each document block to
 * 4.5 MB (up to five per message), each image to 3.75 MB and 8000 px per
 * side, and Claude reads at most 100 PDF pages. So: PDFs are split by page
 * range into at most five chunks sent in the same single model call; JPEG/PNG
 * photos are downscaled/recompressed to fit; WebP is dimension-checked and
 * metadata-stripped (the JDK cannot re-encode it); HEIC/HEIF and anything
 * else fail terminally
 * with a clear message instead of dying in the DLQ. File type is verified
 * against magic bytes, not just the declared content type.
 */
public class ContentPreparer {

  static final int MAX_DOCUMENT_BLOCK_BYTES = 4_400_000;
  static final int MAX_IMAGE_BYTES = 3_600_000;
  static final int MAX_IMAGE_DIMENSION = 8_000;
  static final int MAX_PDF_PAGES = 100;
  static final int MAX_DOCUMENT_BLOCKS = 5;
  // M16: pixel caps checked from headers BEFORE decode, so a small file
  // cannot decompress into gigabytes in the 1 GiB Lambda. Decode subsamples
  // to at most MAX_DECODE_PIXELS; absurd headers fail terminally.
  static final long MAX_IMAGE_PIXELS = 120_000_000L;
  static final long MAX_DECODE_PIXELS = 36_000_000L;

  /** One block for the model call. {@code name} is always neutral. */
  public record PreparedContent(Kind kind, String format, byte[] bytes, String name) {
    public enum Kind { DOCUMENT, IMAGE }
  }

  public List<PreparedContent> prepare(WorkerDocument document, byte[] bytes) {
    if (bytes.length != document.sizeBytes()) {
      throw new ExtractionFailure("stored_object_mismatch",
          "O arquivo armazenado não corresponde ao upload informado.");
    }
    return switch (document.contentType()) {
      case "application/pdf" -> preparePdf(bytes);
      case "image/jpeg" -> prepareImage(bytes, "jpeg");
      case "image/png" -> prepareImage(bytes, "png");
      case "image/webp" -> prepareWebp(bytes);
      default -> throw new ExtractionFailure("unsupported_file_type",
          "Este tipo de arquivo não pode ser processado. "
              + "Envie um arquivo PDF ou uma imagem JPG, PNG ou WebP.");
    };
  }

  // -- PDF -------------------------------------------------------------------

  private List<PreparedContent> preparePdf(byte[] bytes) {
    if (!startsWith(bytes, "%PDF-")) {
      throw corrupt();
    }
    try (PDDocument pdf = Loader.loadPDF(bytes)) {
      if (pdf.isEncrypted()) {
        // Lab PDFs are often encrypted with an owner password / permission
        // restrictions but an empty user password: they open without a
        // password, so isEncrypted() alone does not mean the patient must
        // supply one. Loader.loadPDF above already throws
        // InvalidPasswordException when a real open password is required.
        // For the copy sent to the model, drop the restrictions.
        pdf.setAllSecurityToBeRemoved(true);
      }
      int pages = pdf.getNumberOfPages();
      if (pages == 0) {
        throw corrupt();
      }
      if (pages > MAX_PDF_PAGES) {
        throw new ExtractionFailure("pdf_too_many_pages",
            "Este PDF tem páginas demais para processar de uma vez (máximo "
                + MAX_PDF_PAGES + "). Envie somente as páginas do exame.");
      }
      stripPdfMetadata(pdf);
      if (bytes.length <= MAX_DOCUMENT_BLOCK_BYTES) {
        // M16: never send the original bytes — re-save stripped of document
        // info/XMP metadata, annotations and optional-content (hidden)
        // layers, which carry extra PHI and an injection channel.
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
          pdf.save(out);
          byte[] stripped = out.toByteArray();
          if (stripped.length <= MAX_DOCUMENT_BLOCK_BYTES) {
            return List.of(new PreparedContent(
                PreparedContent.Kind.DOCUMENT, "pdf", stripped, "document"));
          }
        }
      }
      List<byte[]> chunks = splitPdf(pdf, pages);
      List<PreparedContent> parts = new ArrayList<>();
      for (int i = 0; i < chunks.size(); i++) {
        parts.add(new PreparedContent(PreparedContent.Kind.DOCUMENT, "pdf",
            chunks.get(i), "document-part-" + (i + 1)));
      }
      return parts;
    } catch (InvalidPasswordException e) {
      throw new ExtractionFailure("pdf_password_protected",
          "Este PDF está protegido por senha. Envie uma cópia sem senha.");
    } catch (IOException e) {
      throw corrupt();
    }
  }

  private void stripPdfMetadata(PDDocument pdf) {
    var info = pdf.getDocumentInformation();
    info.setTitle(null);
    info.setAuthor(null);
    info.setSubject(null);
    info.setKeywords(null);
    info.setCreator(null);
    info.setProducer(null);
    pdf.getDocumentCatalog().setMetadata(null);
    pdf.getDocumentCatalog().getCOSObject()
        .removeItem(org.apache.pdfbox.cos.COSName.OCPROPERTIES);
    pdf.getDocumentCatalog().getCOSObject()
        .removeItem(org.apache.pdfbox.cos.COSName.getPDFName("Names"));
    for (var page : pdf.getPages()) {
      page.setAnnotations(java.util.List.of());
    }
  }

  /** Greedy page-range chunks, each within the document-block byte limit. */
  private List<byte[]> splitPdf(PDDocument pdf, int pages) throws IOException {
    List<byte[]> chunks = new ArrayList<>();
    int start = 0;
    while (start < pages) {
      int end = largestChunkEnd(pdf, start, pages);
      if (end == start) {
        throw new ExtractionFailure("pdf_page_too_large",
            "Uma página deste PDF é grande demais para processar. "
                + "Envie o exame em um arquivo menor ou como imagem.");
      }
      chunks.add(renderChunk(pdf, start, end));
      if (chunks.size() > MAX_DOCUMENT_BLOCKS) {
        throw new ExtractionFailure("pdf_too_large",
            "Este PDF é grande demais para processar de uma vez. "
                + "Envie somente as páginas do exame.");
      }
      start = end;
    }
    return chunks;
  }

  /** Largest end (exclusive) such that pages [start, end) fit; start if none. */
  private int largestChunkEnd(PDDocument pdf, int start, int pages) throws IOException {
    int low = start + 1;
    int high = pages;
    int best = start;
    while (low <= high) {
      int mid = (low + high) / 2;
      if (renderChunk(pdf, start, mid).length <= MAX_DOCUMENT_BLOCK_BYTES) {
        best = mid;
        low = mid + 1;
      } else {
        high = mid - 1;
      }
    }
    return best;
  }

  private byte[] renderChunk(PDDocument pdf, int start, int end) throws IOException {
    try (PDDocument chunk = new PDDocument();
         ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      for (int i = start; i < end; i++) {
        chunk.importPage(pdf.getPage(i));
      }
      chunk.save(out);
      return out.toByteArray();
    }
  }

  // -- Images ------------------------------------------------------------------

  private List<PreparedContent> prepareWebp(byte[] bytes) {
    if (bytes.length < 12 || !startsWith(bytes, "RIFF")
        || !"WEBP".equals(new String(bytes, 8, 4, java.nio.charset.StandardCharsets.US_ASCII))) {
      throw corrupt();
    }
    if (bytes.length > MAX_IMAGE_BYTES) {
      throw new ExtractionFailure("image_too_large",
          "Esta imagem é grande demais para processar. Envie uma foto menor, em JPG ou PNG.");
    }
    int[] dimensions = webpDimensions(bytes);
    checkPixels(dimensions[0], dimensions[1]);
    return List.of(new PreparedContent(
        PreparedContent.Kind.IMAGE, "webp", stripWebpMetadata(bytes), "document"));
  }

  private List<PreparedContent> prepareImage(byte[] bytes, String format) {
    boolean magicOk = "jpeg".equals(format)
        ? bytes.length > 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8
        : startsWith(bytes, "\u0089PNG");
    if (!magicOk) {
      throw corrupt();
    }
    int[] dimensions = imageDimensions(bytes);
    checkPixels(dimensions[0], dimensions[1]);
    if (bytes.length <= MAX_IMAGE_BYTES
        && dimensions[0] <= MAX_IMAGE_DIMENSION
        && dimensions[1] <= MAX_IMAGE_DIMENSION) {
      // M16: strip EXIF/text metadata byte-level; pixels untouched.
      byte[] stripped = "jpeg".equals(format)
          ? stripJpegMetadata(bytes) : stripPngMetadata(bytes);
      return List.of(new PreparedContent(
          PreparedContent.Kind.IMAGE, format, stripped, "document"));
    }
    byte[] jpeg = recompressToJpeg(bytes, dimensions);
    return List.of(new PreparedContent(
        PreparedContent.Kind.IMAGE, "jpeg", jpeg, "document"));
  }

  private int[] imageDimensions(byte[] bytes) {
    try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
      Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) {
        throw corrupt();
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput(in);
        return new int[] {reader.getWidth(0), reader.getHeight(0)};
      } finally {
        reader.dispose();
      }
    } catch (IOException e) {
      throw corrupt();
    }
  }

  /**
   * Decodes (subsampling very large photos so a 25 MiB upload cannot exhaust
   * Lambda memory) and re-encodes as JPEG, stepping quality then size down
   * until the image fits the Converse limit.
   */
  private byte[] recompressToJpeg(byte[] bytes, int[] dimensions) {
    BufferedImage image = decode(bytes, dimensions);
    int maxDimension = Math.min(MAX_IMAGE_DIMENSION, 6_000);
    image = scaleToFit(image, maxDimension);
    float[] qualities = {0.85f, 0.72f, 0.58f, 0.45f};
    for (int attempt = 0; attempt < 8; attempt++) {
      float quality = qualities[Math.min(attempt, qualities.length - 1)];
      byte[] jpeg = encodeJpeg(image, quality);
      if (jpeg.length <= MAX_IMAGE_BYTES) {
        return jpeg;
      }
      if (attempt >= qualities.length - 1) {
        int next = (int) (Math.max(image.getWidth(), image.getHeight()) * 0.75);
        if (next < 800) {
          break;
        }
        image = scaleToFit(image, next);
      }
    }
    throw new ExtractionFailure("image_too_large",
        "Esta imagem é grande demais para processar. Envie uma foto menor, em JPG ou PNG.");
  }

  private BufferedImage decode(byte[] bytes, int[] dimensions) {
    try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
      Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) {
        throw corrupt();
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput(in);
        var param = reader.getDefaultReadParam();
        int longest = Math.max(dimensions[0], dimensions[1]);
        long pixels = (long) dimensions[0] * dimensions[1];
        int subsampling = 1;
        while (longest / subsampling > MAX_IMAGE_DIMENSION
            || pixels / ((long) subsampling * subsampling) > MAX_DECODE_PIXELS) {
          subsampling++;
        }
        if (subsampling > 1) {
          param.setSourceSubsampling(subsampling, subsampling, 0, 0);
        }
        BufferedImage image = reader.read(0, param);
        if (image == null) {
          throw corrupt();
        }
        return image;
      } finally {
        reader.dispose();
      }
    } catch (IOException e) {
      throw corrupt();
    }
  }

  private BufferedImage scaleToFit(BufferedImage image, int maxDimension) {
    int width = image.getWidth();
    int height = image.getHeight();
    int longest = Math.max(width, height);
    if (longest <= maxDimension) {
      return toRgb(image);
    }
    double scale = (double) maxDimension / longest;
    int newWidth = Math.max(1, (int) Math.round(width * scale));
    int newHeight = Math.max(1, (int) Math.round(height * scale));
    BufferedImage scaled = new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = scaled.createGraphics();
    try {
      graphics.setColor(Color.WHITE);
      graphics.fillRect(0, 0, newWidth, newHeight);
      graphics.setRenderingHint(
          RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
      graphics.drawImage(image, 0, 0, newWidth, newHeight, null);
    } finally {
      graphics.dispose();
    }
    return scaled;
  }

  private BufferedImage toRgb(BufferedImage image) {
    if (image.getType() == BufferedImage.TYPE_INT_RGB) {
      return image;
    }
    BufferedImage rgb = new BufferedImage(
        image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = rgb.createGraphics();
    try {
      graphics.setColor(Color.WHITE);
      graphics.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
      graphics.drawImage(image, 0, 0, null);
    } finally {
      graphics.dispose();
    }
    return rgb;
  }

  private byte[] encodeJpeg(BufferedImage image, float quality) {
    Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
    if (!writers.hasNext()) {
      throw corrupt();
    }
    ImageWriter writer = writers.next();
    try (ByteArrayOutputStream out = new ByteArrayOutputStream();
         MemoryCacheImageOutputStream imageOut = new MemoryCacheImageOutputStream(out)) {
      writer.setOutput(imageOut);
      ImageWriteParam param = writer.getDefaultWriteParam();
      param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
      param.setCompressionQuality(quality);
      writer.write(null, new IIOImage(image, null, null), param);
      imageOut.flush();
      return out.toByteArray();
    } catch (IOException e) {
      throw corrupt();
    } finally {
      writer.dispose();
    }
  }

  private static boolean startsWith(byte[] bytes, String prefix) {
    if (bytes.length < prefix.length()) {
      return false;
    }
    for (int i = 0; i < prefix.length(); i++) {
      if (bytes[i] != (byte) prefix.charAt(i)) {
        return false;
      }
    }
    return true;
  }

  private void checkPixels(int width, int height) {
    if (width <= 0 || height <= 0 || (long) width * height > MAX_IMAGE_PIXELS) {
      throw new ExtractionFailure("image_too_large",
          "Esta imagem é grande demais para processar. Envie uma foto menor, em JPG ou PNG.");
    }
  }

  /** WebP dimensions from VP8X/VP8/VP8L headers, without decoding. */
  static int[] webpDimensions(byte[] bytes) {
    // Chunks start at offset 12: FourCC + little-endian size.
    for (int off = 12; off + 8 <= bytes.length; ) {
      String type = new String(bytes, off, 4, java.nio.charset.StandardCharsets.US_ASCII);
      int size = le32(bytes, off + 4);
      int data = off + 8;
      if (size < 0 || data + size > bytes.length) {
        break;
      }
      switch (type) {
        case "VP8X" -> {
          if (size >= 10) {
            return new int[] {le24(bytes, data + 4) + 1, le24(bytes, data + 7) + 1};
          }
        }
        case "VP8 " -> {
          // Lossy keyframe: 3-byte frame tag, 3-byte magic, 2+2 scale/dims.
          if (size >= 10 && (bytes[data] & 1) == 0) {
            int width = le16(bytes, data + 6) & 0x3FFF;
            int height = le16(bytes, data + 8) & 0x3FFF;
            return new int[] {width, height};
          }
        }
        case "VP8L" -> {
          if (size >= 5 && bytes[data] == 0x2F) {
            int bits = le32(bytes, data + 1);
            return new int[] {(bits & 0x3FFF) + 1, ((bits >> 14) & 0x3FFF) + 1};
          }
        }
        default -> {
          // keep scanning
        }
      }
      off = data + size + (size & 1);
    }
    throw corrupt();
  }

  /** Rebuilds the RIFF container without EXIF/XMP chunks. */
  static byte[] stripWebpMetadata(byte[] bytes) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(bytes, 0, 12);
    for (int off = 12; off + 8 <= bytes.length; ) {
      String type = new String(bytes, off, 4, java.nio.charset.StandardCharsets.US_ASCII);
      int size = le32(bytes, off + 4);
      int total = 8 + size + (size & 1);
      if (size < 0 || off + total > bytes.length) {
        return bytes;
      }
      if (!type.equals("EXIF") && !type.equals("XMP ")) {
        out.write(bytes, off, total);
      }
      off += total;
    }
    byte[] result = out.toByteArray();
    int riffSize = result.length - 8;
    result[4] = (byte) riffSize;
    result[5] = (byte) (riffSize >> 8);
    result[6] = (byte) (riffSize >> 16);
    result[7] = (byte) (riffSize >> 24);
    return result;
  }

  /** Drops JPEG APP1/APP13/COM segments (EXIF/XMP/IPTC/comments). */
  static byte[] stripJpegMetadata(byte[] bytes) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(bytes, 0, 2);
    int off = 2;
    while (off + 4 <= bytes.length && (bytes[off] & 0xFF) == 0xFF) {
      int marker = bytes[off + 1] & 0xFF;
      if (marker == 0xDA) { // SOS: scan data follows verbatim
        out.write(bytes, off, bytes.length - off);
        return out.toByteArray();
      }
      int length = ((bytes[off + 2] & 0xFF) << 8) | (bytes[off + 3] & 0xFF);
      if (length < 2 || off + 2 + length > bytes.length) {
        return bytes;
      }
      if (marker != 0xE1 && marker != 0xED && marker != 0xFE) {
        out.write(bytes, off, 2 + length);
      }
      off += 2 + length;
    }
    return bytes;
  }

  /** Drops PNG text/eXIf/time chunks. */
  static byte[] stripPngMetadata(byte[] bytes) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(bytes, 0, 8);
    int off = 8;
    while (off + 12 <= bytes.length) {
      int length = ((bytes[off] & 0xFF) << 24) | ((bytes[off + 1] & 0xFF) << 16)
          | ((bytes[off + 2] & 0xFF) << 8) | (bytes[off + 3] & 0xFF);
      String type = new String(bytes, off + 4, 4, java.nio.charset.StandardCharsets.US_ASCII);
      int total = 12 + length;
      if (length < 0 || off + total > bytes.length) {
        return bytes;
      }
      if (!type.equals("tEXt") && !type.equals("iTXt") && !type.equals("zTXt")
          && !type.equals("eXIf") && !type.equals("tIME")) {
        out.write(bytes, off, total);
      }
      off += total;
      if (type.equals("IEND")) {
        break;
      }
    }
    return out.toByteArray();
  }

  private static int le16(byte[] b, int off) {
    return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
  }

  private static int le24(byte[] b, int off) {
    return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8) | ((b[off + 2] & 0xFF) << 16);
  }

  private static int le32(byte[] b, int off) {
    return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8)
        | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
  }

  private static ExtractionFailure corrupt() {
    return new ExtractionFailure("corrupt_file",
        "Não foi possível abrir este arquivo. Envie o documento novamente.");
  }
}

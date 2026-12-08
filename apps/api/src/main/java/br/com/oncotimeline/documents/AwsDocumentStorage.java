package br.com.oncotimeline.documents;

import br.com.oncotimeline.common.ApiException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

/**
 * S3 implementation. Clients are created lazily so local/CI startup does not
 * need AWS credentials when document storage is not configured.
 */
@Component
public class AwsDocumentStorage implements DocumentStorage {

  private final DocumentProperties properties;
  private volatile S3Client s3Client;
  private volatile S3Presigner presigner;

  public AwsDocumentStorage(DocumentProperties properties) {
    this.properties = properties;
  }

  @Override
  public PresignedUpload createUploadUrl(String storageKey, String contentType, long sizeBytes) {
    requireBucket();
    Duration ttl = Duration.ofMinutes(properties.uploadTtlMinutes());
    PutObjectRequest put = PutObjectRequest.builder()
        .bucket(properties.bucket())
        .key(storageKey)
        .contentType(contentType)
        .contentLength(sizeBytes)
        .build();
    PresignedPutObjectRequest presigned = presigner().presignPutObject(
        PutObjectPresignRequest.builder()
            .signatureDuration(ttl)
            .putObjectRequest(put)
            .build());
    return new PresignedUpload(
        presigned.url().toString(),
        Instant.now().plus(ttl),
        Map.of(
            "Content-Type", contentType,
            "Content-Length", Long.toString(sizeBytes)));
  }

  @Override
  public Optional<StoredObject> head(String storageKey) {
    requireBucket();
    try {
      HeadObjectResponse response = s3Client().headObject(HeadObjectRequest.builder()
          .bucket(properties.bucket())
          .key(storageKey)
          .build());
      return Optional.of(new StoredObject(
          response.contentLength() == null ? -1 : response.contentLength(),
          response.contentType(),
          response.eTag(),
          response.versionId()));
    } catch (NoSuchKeyException e) {
      return Optional.empty();
    }
  }

  @Override
  public PresignedDownload createDownloadUrl(
      String storageKey, String versionId, String filename, String contentType) {
    requireBucket();
    Duration ttl = Duration.ofMinutes(properties.downloadTtlMinutes());
    GetObjectRequest get = GetObjectRequest.builder()
        .bucket(properties.bucket())
        .key(storageKey)
        .versionId(versionId)
        .responseContentType(contentType)
        .responseContentDisposition("attachment; filename=\"" + safeHeaderFilename(filename) + "\"")
        .build();
    PresignedGetObjectRequest presigned = presigner().presignGetObject(
        GetObjectPresignRequest.builder()
            .signatureDuration(ttl)
            .getObjectRequest(get)
            .build());
    return new PresignedDownload(presigned.url().toString(), Instant.now().plus(ttl));
  }

  @Override
  public void deleteAllVersions(String storageKey) {
    requireBucket();
    String keyMarker = null;
    String versionIdMarker = null;
    boolean truncated;
    do {
      var page = s3Client().listObjectVersions(ListObjectVersionsRequest.builder()
          .bucket(properties.bucket())
          .prefix(storageKey)
          .keyMarker(keyMarker)
          .versionIdMarker(versionIdMarker)
          .build());
      var identifiers = new java.util.ArrayList<ObjectIdentifier>();
      page.versions().stream()
          .filter(version -> storageKey.equals(version.key()))
          .forEach(version -> identifiers.add(ObjectIdentifier.builder()
              .key(version.key()).versionId(version.versionId()).build()));
      page.deleteMarkers().stream()
          .filter(marker -> storageKey.equals(marker.key()))
          .forEach(marker -> identifiers.add(ObjectIdentifier.builder()
              .key(marker.key()).versionId(marker.versionId()).build()));
      if (!identifiers.isEmpty()) {
        var result = s3Client().deleteObjects(DeleteObjectsRequest.builder()
            .bucket(properties.bucket())
            .delete(Delete.builder().objects(identifiers).quiet(true).build())
            .build());
        if (result.hasErrors() && !result.errors().isEmpty()) {
          throw new IllegalStateException("Could not delete every document object version");
        }
      }
      truncated = Boolean.TRUE.equals(page.isTruncated());
      keyMarker = page.nextKeyMarker();
      versionIdMarker = page.nextVersionIdMarker();
    } while (truncated);
  }

  private void requireBucket() {
    if (properties.bucket().isBlank() || properties.bucket().startsWith("arn:")) {
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "storage_unavailable",
          "O armazenamento de documentos não está disponível no momento.");
    }
  }

  private S3Client s3Client() {
    S3Client local = s3Client;
    if (local == null) {
      synchronized (this) {
        local = s3Client;
        if (local == null) {
          S3ClientBuilder builder = S3Client.builder()
              .region(Region.of(properties.region()))
              .credentialsProvider(DefaultCredentialsProvider.create());
          if (!properties.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(properties.endpoint()));
          }
          local = builder.build();
          s3Client = local;
        }
      }
    }
    return local;
  }

  private S3Presigner presigner() {
    S3Presigner local = presigner;
    if (local == null) {
      synchronized (this) {
        local = presigner;
        if (local == null) {
          S3Presigner.Builder builder = S3Presigner.builder()
              .region(Region.of(properties.region()))
              .credentialsProvider(DefaultCredentialsProvider.create());
          if (!properties.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(properties.endpoint()));
          }
          local = builder.build();
          presigner = local;
        }
      }
    }
    return local;
  }

  private static String safeHeaderFilename(String filename) {
    return filename.replaceAll("[^A-Za-z0-9._-]", "_");
  }
}

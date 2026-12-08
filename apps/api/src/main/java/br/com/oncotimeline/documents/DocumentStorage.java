package br.com.oncotimeline.documents;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** Testable boundary for private document object storage. */
public interface DocumentStorage {

  PresignedUpload createUploadUrl(String storageKey, String contentType, long sizeBytes);

  Optional<StoredObject> head(String storageKey);

  PresignedDownload createDownloadUrl(
      String storageKey, String versionId, String filename, String contentType);

  /** Deletes every stored version/delete marker for one original. Idempotent. */
  void deleteAllVersions(String storageKey);

  record PresignedUpload(String url, Instant expiresAt, Map<String, String> requiredHeaders) {
  }

  record PresignedDownload(String url, Instant expiresAt) {
  }

  record StoredObject(long sizeBytes, String contentType, String etag, String versionId) {
  }
}

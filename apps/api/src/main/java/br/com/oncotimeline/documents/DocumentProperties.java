package br.com.oncotimeline.documents;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Environment-backed document storage, queue, and upload limits. */
@Component
public class DocumentProperties {

  private final String bucket;
  private final String queueUrl;
  private final String region;
  private final String endpoint;
  private final long uploadTtlMinutes;
  private final long downloadTtlMinutes;
  private final long maxSizeBytes;
  private final long pendingUploadCleanupGraceHours;

  public DocumentProperties(
      @Value("${app.documents.bucket:}") String bucket,
      @Value("${app.documents.queue-url:}") String queueUrl,
      @Value("${app.documents.region:sa-east-1}") String region,
      @Value("${app.documents.endpoint:}") String endpoint,
      @Value("${app.documents.upload-ttl-minutes:10}") long uploadTtlMinutes,
      @Value("${app.documents.download-ttl-minutes:2}") long downloadTtlMinutes,
      @Value("${app.documents.max-size-bytes:26214400}") long maxSizeBytes,
      @Value("${app.documents.pending-upload-cleanup-grace-hours:24}")
          long pendingUploadCleanupGraceHours) {
    this.bucket = bucket == null ? "" : bucket.trim();
    this.queueUrl = queueUrl == null ? "" : queueUrl.trim();
    this.region = region == null || region.isBlank() ? "sa-east-1" : region.trim();
    this.endpoint = endpoint == null ? "" : endpoint.trim();
    this.uploadTtlMinutes = uploadTtlMinutes;
    // M13: presigned URLs cannot be revoked; keep TTL short and capped.
    this.downloadTtlMinutes = Math.max(1, Math.min(5, downloadTtlMinutes));
    this.maxSizeBytes = maxSizeBytes;
    this.pendingUploadCleanupGraceHours =
        pendingUploadCleanupGraceHours < 0 ? 24 : pendingUploadCleanupGraceHours;
  }

  public String bucket() {
    return bucket;
  }

  public String queueUrl() {
    return queueUrl;
  }

  public String region() {
    return region;
  }

  public String endpoint() {
    return endpoint;
  }

  public long uploadTtlMinutes() {
    return uploadTtlMinutes;
  }

  public long downloadTtlMinutes() {
    return downloadTtlMinutes;
  }

  public long maxSizeBytes() {
    return maxSizeBytes;
  }

  public long pendingUploadCleanupGraceHours() {
    return pendingUploadCleanupGraceHours;
  }
}

package br.com.oncotimeline.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Resolves the client address used only as a hashed limiter bucket key.
 *
 * <p>Behind CloudFront + ALB the servlet remote address is an internal hop,
 * so deployed environments forward {@code CloudFront-Viewer-Address}
 * (set by CloudFront, format {@code ip:port}) and set
 * {@code AUTH_TRUST_VIEWER_ADDRESS_HEADER=true} in Terraform. The header is
 * ignored unless explicitly trusted, so a direct/local deployment cannot be
 * spoofed through it. X-Forwarded-For is never trusted (client-appendable).
 */
@Component
public class AuthClientAddressResolver {

  private final boolean trustViewerAddressHeader;

  public AuthClientAddressResolver(
      @Value("${app.auth.trust-viewer-address-header:false}")
      boolean trustViewerAddressHeader) {
    this.trustViewerAddressHeader = trustViewerAddressHeader;
  }

  public String resolve(HttpServletRequest request) {
    if (trustViewerAddressHeader) {
      String viewer = request.getHeader("CloudFront-Viewer-Address");
      if (viewer != null && !viewer.isBlank()) {
        return stripPort(viewer.trim());
      }
    }
    String remote = request.getRemoteAddr();
    return remote == null || remote.isBlank() ? "unknown" : remote.trim();
  }

  private String stripPort(String value) {
    String host = value;
    if (host.startsWith("[")) {
      int end = host.indexOf(']');
      host = end > 0 ? host.substring(1, end) : host;
    } else {
      int colon = host.lastIndexOf(':');
      if (colon > 0 && host.indexOf(':') == colon) {
        host = host.substring(0, colon); // IPv4 host:port
      } else if (host.chars().filter(c -> c == ':').count() > 7
          && !host.contains("::")) {
        // Unbracketed IPv6 with appended :port has 8 colons; drop the port
        // so the limiter bucket is per-address, not per-source-port.
        host = host.substring(0, colon);
      }
    }
    // Bucket IPv6 by /64: privacy rotation within a household prefix must
    // not mint fresh limiter buckets.
    if (host.contains(":")) {
      String[] groups = host.split(":", -1);
      if (groups.length >= 4 && !host.contains("::")) {
        return String.join(":", groups[0], groups[1], groups[2], groups[3]) + "::/64";
      }
    }
    return host;
  }
}

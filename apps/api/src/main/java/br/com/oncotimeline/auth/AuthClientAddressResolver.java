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
    if (value.startsWith("[")) {
      int end = value.indexOf(']');
      return end > 0 ? value.substring(1, end) : value;
    }
    int colon = value.lastIndexOf(':');
    // IPv4 host:port has exactly one colon; bare IPv6 has several.
    if (colon > 0 && value.indexOf(':') == colon) {
      return value.substring(0, colon);
    }
    return value;
  }
}

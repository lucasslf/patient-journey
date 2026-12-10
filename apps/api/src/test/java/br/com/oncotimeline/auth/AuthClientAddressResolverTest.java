package br.com.oncotimeline.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

class AuthClientAddressResolverTest {

  private final AuthClientAddressResolver resolver = new AuthClientAddressResolver(true);

  private String resolve(String viewer) {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getHeader("CloudFront-Viewer-Address")).thenReturn(viewer);
    return resolver.resolve(request);
  }

  @Test
  void ipv4PortStripped() {
    assertEquals("203.0.113.7", resolve("203.0.113.7:54321"));
  }

  @Test
  void ipv6BucketedByPrefixNotSourcePort() {
    // Unbracketed IPv6 + port, and bracketed form, bucket identically.
    assertEquals("2001:db8:abcd:12::/64",
        resolve("2001:db8:abcd:12:3456:789a:bcde:f012:54321"));
    assertEquals("2001:db8:abcd:12::/64",
        resolve("[2001:db8:abcd:12:9999:8888:7777:6666]:1111"));
  }
}

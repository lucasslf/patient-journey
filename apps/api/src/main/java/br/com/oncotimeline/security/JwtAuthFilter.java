package br.com.oncotimeline.security;

import br.com.oncotimeline.domain.UserRepository;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lê o JWT do header Authorization e autentica a requisição. Sem token, a
 * requisição segue anônima (os endpoints públicos aceitam; os demais dão 401
 * no entry point). Token inválido também segue anônimo — a proteção é o 401
 * no endpoint, não o filtro.
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

  private final JwtService jwtService;
  private final UserRepository userRepository;

  public JwtAuthFilter(JwtService jwtService, UserRepository userRepository) {
    this.jwtService = jwtService;
    this.userRepository = userRepository;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain filterChain) throws ServletException, IOException {
    String header = request.getHeader("Authorization");
    if (header != null && header.startsWith("Bearer ")) {
      String token = header.substring("Bearer ".length());
      UserPrincipal principal = null;
      try {
        Claims claims = jwtService.parseClaims(token);
        principal = new UserPrincipal(
            jwtService.extractUserId(claims),
            jwtService.extractPapel(claims),
            jwtService.extractPatientId(claims));
      } catch (Exception e) {
        // Token inválido ou expirado: segue anônimo; o endpoint decide (401).
        SecurityContextHolder.clearContext();
      }
      if (principal != null) {
        // Deletion request deactivates the user. Checking the account here
        // revokes already-issued access tokens immediately instead of
        // letting them live until JWT expiry.
        var account = userRepository.findById(principal.getUserId()).orElse(null);
        boolean active = account != null && account.isAtivo()
            && account.getPapel() == principal.getPapel();
        if (active && account.isMustChangePassword()
            && !isAllowedWhilePasswordChangeRequired(request)) {
          SecurityContextHolder.clearContext();
          response.setStatus(HttpServletResponse.SC_FORBIDDEN);
          response.setContentType("application/json;charset=UTF-8");
          response.getWriter().write(
              "{\"erro\":{\"codigo\":\"password_change_required\","
                  + "\"mensagem\":\"Troque a senha inicial antes de continuar.\"}}");
          return;
        }
        if (active) {
          var authentication = new UsernamePasswordAuthenticationToken(
              principal, null, principal.getAuthorities());
          SecurityContextHolder.getContext().setAuthentication(authentication);
        } else {
          SecurityContextHolder.clearContext();
        }
      }
    }
    filterChain.doFilter(request, response);
  }

  static boolean isAllowedWhilePasswordChangeRequired(HttpServletRequest request) {
    String path = request.getRequestURI();
    return path.endsWith("/auth/password")
        || path.endsWith("/auth/logout")
        || path.endsWith("/auth/refresh")
        || path.endsWith("/health");
  }
}

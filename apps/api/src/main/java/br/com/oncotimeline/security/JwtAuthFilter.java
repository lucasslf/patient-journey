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
      try {
        Claims claims = jwtService.parseClaims(token);
        UserPrincipal principal = new UserPrincipal(
            jwtService.extractUserId(claims),
            jwtService.extractPapel(claims),
            jwtService.extractPatientId(claims));
        // Deletion request deactivates the user. Checking the account here
        // revokes already-issued access tokens immediately instead of
        // letting them live until JWT expiry.
        boolean active = userRepository.findById(principal.getUserId())
            .map(user -> user.isAtivo() && user.getPapel() == principal.getPapel())
            .orElse(false);
        if (active) {
          var authentication = new UsernamePasswordAuthenticationToken(
              principal, null, principal.getAuthorities());
          SecurityContextHolder.getContext().setAuthentication(authentication);
        } else {
          SecurityContextHolder.clearContext();
        }
      } catch (Exception e) {
        // Token inválido ou expirado: segue anônimo; o endpoint decide (401).
        SecurityContextHolder.clearContext();
      }
    }
    filterChain.doFilter(request, response);
  }
}

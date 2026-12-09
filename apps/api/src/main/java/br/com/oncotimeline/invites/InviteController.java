package br.com.oncotimeline.invites;

import br.com.oncotimeline.domain.InviteStatus;
import br.com.oncotimeline.security.SecurityUtils;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Convites individualizados do médico (US-01, docs/openapi.yaml). */
@RestController
@RequestMapping("/invites")
@PreAuthorize("hasRole('MEDICO')")
public class InviteController {

  private final InviteService inviteService;

  public InviteController(InviteService inviteService) {
    this.inviteService = inviteService;
  }

  @PostMapping
  public ResponseEntity<InviteDtos.ConviteCriado> criar() {
    return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
        .body(inviteService.criarConvite(SecurityUtils.currentUserId()));
  }

  @GetMapping
  public ResponseEntity<List<InviteDtos.Convite>> listar(
      @RequestParam(required = false) InviteStatus status) {
    return ResponseEntity.ok(
        inviteService.listarConvites(SecurityUtils.currentUserId(), status));
  }

  @GetMapping("/{inviteId}")
  public ResponseEntity<InviteDtos.Convite> detalhar(@PathVariable UUID inviteId) {
    return ResponseEntity.ok(
        inviteService.detalharConvite(SecurityUtils.currentUserId(), inviteId));
  }

  @PostMapping("/{inviteId}/revogar")
  public ResponseEntity<InviteDtos.Convite> revogar(@PathVariable UUID inviteId) {
    return ResponseEntity.ok(
        inviteService.revogarConvite(SecurityUtils.currentUserId(), inviteId));
  }

  @PostMapping("/{inviteId}/reemitir")
  public ResponseEntity<InviteDtos.ConviteCriado> reemitir(@PathVariable UUID inviteId) {
    return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
        .body(inviteService.reemitirConvite(SecurityUtils.currentUserId(), inviteId));
  }
}

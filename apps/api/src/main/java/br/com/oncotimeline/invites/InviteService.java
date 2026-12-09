package br.com.oncotimeline.invites;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.common.CryptoUtils;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.InviteStatus;
import br.com.oncotimeline.domain.InviteToken;
import br.com.oncotimeline.domain.InviteTokenRepository;
import br.com.oncotimeline.domain.PatientRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Convites individualizados (US-01, RF-01/RF-02). Um convite por vaga; o
 * limite é de 5 vagas por médico (pacientes não arquivados + convites
 * pendentes e não expirados). Slot decisions lock the doctor row so
 * invite/registration/discharge/relink races serialize. O link com o token
 * em claro é devolvido uma única vez, na criação — o banco guarda só o hash.
 */
@Service
public class InviteService {

  private final DoctorRepository doctorRepository;
  private final PatientRepository patientRepository;
  private final InviteTokenRepository inviteTokenRepository;
  private final AuditService auditService;
  private final int expiryDays;
  private final int maxSlotsPerDoctor;
  private final String publicUrl;

  public InviteService(DoctorRepository doctorRepository, PatientRepository patientRepository,
      InviteTokenRepository inviteTokenRepository, AuditService auditService,
      @Value("${app.invites.expiry-days:30}") int expiryDays,
      @Value("${app.invites.max-slots-per-doctor:5}") int maxSlotsPerDoctor,
      @Value("${app.public-url}") String publicUrl) {
    this.doctorRepository = doctorRepository;
    this.patientRepository = patientRepository;
    this.inviteTokenRepository = inviteTokenRepository;
    this.auditService = auditService;
    this.expiryDays = expiryDays;
    this.maxSlotsPerDoctor = maxSlotsPerDoctor;
    this.publicUrl = publicUrl;
  }

  @Transactional
  public InviteDtos.ConviteCriado criarConvite(UUID doctorUserId) {
    Doctor doctor = lockDoctor(doctorUserId);
    if (vagasOcupadas(doctor.getId()) >= maxSlotsPerDoctor) {
      throw new ApiException(HttpStatus.CONFLICT, "limite_vagas",
          "Você já ocupa as 5 vagas do piloto.");
    }
    InviteToken invite = newInvite(doctor);
    inviteTokenRepository.save(invite);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "convite.criado", "convite",
        invite.getId().toString(), null);
    return InviteDtos.ConviteCriado.of(invite, linkPara(invite));
  }

  @Transactional(readOnly = true)
  public List<InviteDtos.Convite> listarConvites(UUID doctorUserId, InviteStatus status) {
    Doctor doctor = findDoctor(doctorUserId);
    List<InviteToken> invites = status == null
        ? inviteTokenRepository.findByDoctorIdOrderByCriadoEmDesc(doctor.getId())
        : inviteTokenRepository.findByDoctorIdAndStatusOrderByCriadoEmDesc(doctor.getId(),
            status);
    return invites.stream().map(InviteDtos.Convite::of).toList();
  }

  @Transactional(readOnly = true)
  public InviteDtos.Convite detalharConvite(UUID doctorUserId, UUID inviteId) {
    return InviteDtos.Convite.of(findOwnInvite(doctorUserId, inviteId));
  }

  @Transactional
  public InviteDtos.Convite revogarConvite(UUID doctorUserId, UUID inviteId) {
    // M12: same lock order as registration (doctor, then invite), so a
    // revoke can never overwrite an invite a racing cadastro just
    // accepted, and vice versa.
    Doctor doctor = lockDoctor(doctorUserId);
    InviteToken invite = findOwnInviteForUpdate(doctor, inviteId);
    revogar(invite);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "convite.revogado", "convite",
        invite.getId().toString(), null);
    return InviteDtos.Convite.of(invite);
  }

  /**
   * Padrão para troca de paciente (alta, óbito, troca de médico): revoga o
   * convite antigo e gera um link novo na mesma vaga (docs/openapi.yaml).
   */
  @Transactional
  public InviteDtos.ConviteCriado reemitirConvite(UUID doctorUserId, UUID inviteId) {
    Doctor doctor = lockDoctor(doctorUserId);
    InviteToken antigo = findOwnInviteForUpdate(doctor, inviteId);
    if (antigo.getStatus() != InviteStatus.PENDENTE) {
      throw new ApiException(HttpStatus.CONFLICT, "convite_nao_pendente",
          "Só é possível revogar um convite pendente.");
    }
    // Reissue replaces the old invite in the same slot: it only needs a
    // free slot beyond the one the old pending invite already occupies.
    // At full capacity beyond that, refuse with 409 (rolling back, so the
    // old invite stays pending) instead of letting the slot trigger 500.
    long occupiedBeyondOld = vagasOcupadas(doctor.getId())
        - (antigo.getExpiraEm().isAfter(Instant.now()) ? 1 : 0);
    if (occupiedBeyondOld >= maxSlotsPerDoctor) {
      throw new ApiException(HttpStatus.CONFLICT, "limite_vagas",
          "Você já ocupa as 5 vagas do piloto.");
    }
    revogar(antigo);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "convite.revogado", "convite",
        antigo.getId().toString(), null);
    InviteToken novo = newInvite(doctor);
    inviteTokenRepository.saveAndFlush(novo);
    auditService.registrar(AtorTipo.MEDICO, doctorUserId, "convite.criado", "convite",
        novo.getId().toString(), null);
    return InviteDtos.ConviteCriado.of(novo, linkPara(novo));
  }

  private InviteToken newInvite(Doctor doctor) {
    String token = CryptoUtils.newSecureToken();
    InviteToken invite = new InviteToken();
    invite.setDoctor(doctor);
    invite.setTokenHash(CryptoUtils.sha256Hex(token));
    invite.setStatus(InviteStatus.PENDENTE);
    invite.setExpiraEm(Instant.now().plusSeconds((long) expiryDays * 24 * 3600));
    // O token em claro só existe na resposta de criação (linkPara, abaixo).
    // Guardamos o hash; o link é montado a partir do token gerado aqui.
    invite.setTokenPlaintextTransient(token);
    return invite;
  }

  private String linkPara(InviteToken invite) {
    String base = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1)
        : publicUrl;
    return base + "/pt-BR/cadastro.html?token=" + invite.getTokenPlaintextTransient();
  }

  private long vagasOcupadas(UUID doctorId) {
    long pacientes = patientRepository.countByDoctorIdAndDischargedAtIsNull(doctorId);
    long pendentes = inviteTokenRepository
        .countByDoctorIdAndStatusAndExpiraEmAfter(doctorId, InviteStatus.PENDENTE,
            Instant.now());
    return pacientes + pendentes;
  }

  private void revogar(InviteToken invite) {
    if (invite.getStatus() != InviteStatus.PENDENTE) {
      throw new ApiException(HttpStatus.CONFLICT, "convite_nao_pendente",
          "Só é possível revogar um convite pendente.");
    }
    invite.setStatus(InviteStatus.REVOGADO);
    invite.setRevogadoEm(Instant.now());
    // Flush now: on reissue the replacement insert's slot trigger must no
    // longer count this invite as pending.
    inviteTokenRepository.saveAndFlush(invite);
  }

  private Doctor lockDoctor(UUID doctorUserId) {
    Doctor doctor = findDoctor(doctorUserId);
    return doctorRepository.findByIdForUpdate(doctor.getId())
        .orElseThrow(() -> new IllegalStateException(
            "Usuário médico sem perfil: " + doctorUserId));
  }

  private Doctor findDoctor(UUID doctorUserId) {
    return doctorRepository.findByUserId(doctorUserId)
        .orElseThrow(() -> new IllegalStateException(
            "Usuário médico sem perfil: " + doctorUserId));
  }

  /**
   * Busca o convite e prova que pertence ao médico autenticado. Acesso a
   * convite de outro médico é 403 (nunca 404 — não revela existência).
   */
  private InviteToken findOwnInvite(UUID doctorUserId, UUID inviteId) {
    Doctor doctor = findDoctor(doctorUserId);
    InviteToken invite = inviteTokenRepository.findById(inviteId)
        .orElseThrow(() -> ApiException.naoEncontrado("Convite não encontrado."));
    if (!invite.getDoctor().getId().equals(doctor.getId())) {
      throw ApiException.acessoNegado();
    }
    return invite;
  }

  /** Locked variant for mutations; caller must hold the doctor lock. */
  private InviteToken findOwnInviteForUpdate(Doctor doctor, UUID inviteId) {
    InviteToken invite = inviteTokenRepository.findByIdForUpdate(inviteId)
        .orElseThrow(() -> ApiException.naoEncontrado("Convite não encontrado."));
    if (!invite.getDoctor().getId().equals(doctor.getId())) {
      throw ApiException.acessoNegado();
    }
    return invite;
  }
}

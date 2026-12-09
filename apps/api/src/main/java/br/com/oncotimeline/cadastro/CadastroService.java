package br.com.oncotimeline.cadastro;

import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.common.CryptoUtils;
import br.com.oncotimeline.domain.AtorTipo;
import br.com.oncotimeline.domain.AuditResultado;
import br.com.oncotimeline.domain.ConsentRecord;
import br.com.oncotimeline.domain.ConsentRecordRepository;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.InviteStatus;
import br.com.oncotimeline.domain.InviteToken;
import br.com.oncotimeline.domain.InviteTokenRepository;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.domain.UserRepository;
import br.com.oncotimeline.termos.TermoConsentimentoService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cadastro do paciente via convite + consentimento LGPD (US-02, US-03,
 * RF-03, RF-04). Tudo em uma única transação: usuário, perfil, vínculo com
 * o médico, registro de consentimento e aceite do convite.
 */
@Service
public class CadastroService {

  private final InviteTokenRepository inviteTokenRepository;
  private final DoctorRepository doctorRepository;
  private final UserRepository userRepository;
  private final PatientRepository patientRepository;
  private final ConsentRecordRepository consentRecordRepository;
  private final PasswordEncoder passwordEncoder;
  private final TermoConsentimentoService termoService;
  private final AuditService auditService;

  @PersistenceContext
  private EntityManager entityManager;

  public CadastroService(InviteTokenRepository inviteTokenRepository,
      DoctorRepository doctorRepository,
      UserRepository userRepository, PatientRepository patientRepository,
      ConsentRecordRepository consentRecordRepository, PasswordEncoder passwordEncoder,
      TermoConsentimentoService termoService, AuditService auditService) {
    this.inviteTokenRepository = inviteTokenRepository;
    this.doctorRepository = doctorRepository;
    this.userRepository = userRepository;
    this.patientRepository = patientRepository;
    this.consentRecordRepository = consentRecordRepository;
    this.passwordEncoder = passwordEncoder;
    this.termoService = termoService;
    this.auditService = auditService;
  }

  @Transactional(readOnly = true)
  public CadastroDtos.ValidarConvite validarToken(String token) {
    InviteToken invite = findInvite(token);
    if (invite.getStatus() != InviteStatus.PENDENTE
        || invite.getExpiraEm().isBefore(Instant.now())) {
      throw conviteInvalido();
    }
    return new CadastroDtos.ValidarConvite(true, invite.getDoctor().getNome(),
        invite.getExpiraEm());
  }

  @Transactional
  public CadastroDtos.CadastroResponse cadastrar(String token, CadastroDtos.PacienteCadastro request) {
    // Lock doctor first (same order as invite/discharge/relink), then the
    // invite row, so slot accounting and single-use acceptance serialize.
    InviteToken located = findInvite(token);
    Doctor lockedDoctor = doctorRepository.findByIdForUpdate(located.getDoctor().getId())
        .orElseThrow(() -> conviteInvalido());
    InviteToken invite = inviteTokenRepository.findByIdForUpdate(located.getId())
        .orElseThrow(() -> conviteInvalido());
    if (invite.getStatus() != InviteStatus.PENDENTE
        || invite.getExpiraEm().isBefore(Instant.now())) {
      if (invite.getStatus() == InviteStatus.PENDENTE) {
        invite.setStatus(InviteStatus.EXPIRADO);
        inviteTokenRepository.save(invite);
      }
      throw conviteInvalido();
    }
    validarConsentimento(request);

    if (userRepository.existsByEmailIgnoreCase(request.email())) {
      throw new ApiException(HttpStatus.CONFLICT, "email_ja_cadastrado",
          "Já existe uma conta com este e-mail.");
    }

    User user = new User();
    user.setEmail(request.email());
    user.setSenhaHash(passwordEncoder.encode(request.senha()));
    user.setPapel(PapelUsuario.PACIENTE);
    user.setAtivo(true);
    userRepository.save(user);

    Doctor doctor = lockedDoctor;
    Patient patient = new Patient();
    patient.setUser(user);
    patient.setDoctor(doctor);
    patient.setNome(request.nome());
    patient.setDataNascimento(request.dataNascimento());
    patient.setSexo(request.sexo());
    patient.setTelefone(request.telefone());
    patient.setEmail(request.email());
    patient.setCidade(request.cidade());
    patient.setDiagnosticoInformado(request.diagnosticoInformado());
    patient.setMedicoAssistente(request.medicoAssistente());
    patient.setServicoReferencia(request.servicoReferencia());
    // The slot trigger counts pending invites. Mark the invite this
    // registration consumes (transaction-local) so filling the fifth slot
    // is not rejected for counting the invite being converted into the
    // patient; the invite only becomes ACEITO below because an accepted
    // invite requires patient_id. Clear the marker immediately after the
    // insert so it cannot exempt any other insert in this transaction.
    entityManager.createNativeQuery(
            "select set_config('app.consuming_invite_id', :inviteId, true)")
        .setParameter("inviteId", invite.getId().toString())
        .getSingleResult();
    patientRepository.saveAndFlush(patient);
    // Clear only on success: if the insert fails the transaction rolls
    // back (discarding the local setting) and clearing would mask the
    // original slot error with a transaction-aborted error.
    entityManager.createNativeQuery(
            "select set_config('app.consuming_invite_id', '', true)")
        .getSingleResult();

    ConsentRecord consent = new ConsentRecord();
    consent.setPatient(patient);
    consent.setVersaoTermo(request.consentimento().versaoTermo());
    consent.setTextoHash(request.consentimento().textoHash());
    consent.setConcedidoEm(Instant.now());
    consentRecordRepository.save(consent);

    invite.setStatus(InviteStatus.ACEITO);
    invite.setPatient(patient);
    invite.setUsadoEm(Instant.now());
    inviteTokenRepository.save(invite);

    // Metadados são um mapa simples (nunca a entidade JPA — o Jackson
    // serializaria os proxies lazy do Hibernate).
    java.util.Map<String, Object> metadados =
        java.util.Map.of("patient_id", patient.getId().toString());
    auditService.registrar(AtorTipo.PACIENTE, user.getId(), "convite.aceito", "convite",
        invite.getId().toString(), patient, metadados, AuditResultado.OK);
    auditService.registrar(AtorTipo.PACIENTE, user.getId(), "consentimento.concedido",
        "consentimento", consent.getId().toString(), patient, metadados,
        AuditResultado.OK);

    return new CadastroDtos.CadastroResponse(patient.getId(), patient.getNome(),
        new CadastroDtos.MedicoResumo(doctor.getId(), doctor.getNome()),
        new CadastroDtos.ConsentimentoResumo(consent.getVersaoTermo(),
            consent.getConcedidoEm()));
  }

  /**
   * O consentimento é um termo separado e específico (LGPD art. 11, I): o
   * paciente precisa aceitar o termo vigente, e o hash enviado precisa ser
   * o hash do texto exibido.
   */
  private void validarConsentimento(CadastroDtos.PacienteCadastro request) {
    var consentimento = request.consentimento();
    if (consentimento == null || !Boolean.TRUE.equals(consentimento.aceito())
        || !termoService.getVersao().equals(consentimento.versaoTermo())
        || !termoService.getHash().equals(consentimento.textoHash())) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "consentimento_invalido",
          "É necessário aceitar o termo de consentimento vigente para continuar.");
    }
  }

  private InviteToken findValidInvite(String token) {
    InviteToken invite = findInvite(token);
    if (invite.getStatus() != InviteStatus.PENDENTE
        || invite.getExpiraEm().isBefore(Instant.now())) {
      if (invite.getStatus() == InviteStatus.PENDENTE) {
        invite.setStatus(InviteStatus.EXPIRADO);
        inviteTokenRepository.save(invite);
      }
      throw conviteInvalido();
    }
    return invite;
  }

  private InviteToken findInvite(String token) {
    return inviteTokenRepository
        .findByTokenHash(CryptoUtils.sha256Hex(token))
        .orElseThrow(() -> conviteInvalido());
  }

  private static ApiException conviteInvalido() {
    return new ApiException(HttpStatus.GONE, "convite_invalido",
        "Este convite não é mais válido. Peça um novo link ao seu médico.");
  }
}

import { getTranslations, setRequestLocale } from "next-intl/server";

// Cadastro do paciente via convite (Fase 0, US-02/US-03, RF-03/RF-04).
// Shell: o formulário é visual e o envio está desabilitado até a API
// existir (POST /cadastro?token=..., docs/openapi.yaml). O termo de
// consentimento (LGPD art. 11) vem de GET /termos/consentimento/atual.
export default async function CadastroPage({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  const t = await getTranslations("cadastro");
  const tComum = await getTranslations("comum");

  return (
    <main>
      <h1>{t("titulo")}</h1>
      <form>
        <p>
          <label htmlFor="nome">{t("nome")}</label>
          <br />
          <input id="nome" name="nome" type="text" autoComplete="name" disabled />
        </p>
        <p>
          <label htmlFor="data_nascimento">{t("dataNascimento")}</label>
          <br />
          <input id="data_nascimento" name="data_nascimento" type="date" disabled />
        </p>
        <p>
          <label htmlFor="sexo">{t("sexo")}</label>
          <br />
          <select id="sexo" name="sexo" disabled>
            <option value="feminino">Feminino</option>
            <option value="masculino">Masculino</option>
            <option value="outro">Outro</option>
            <option value="prefiro_nao_informar">Prefiro não informar</option>
          </select>
        </p>
        <p>
          <label htmlFor="telefone">{t("telefone")}</label>
          <br />
          <input id="telefone" name="telefone" type="tel" autoComplete="tel" disabled />
        </p>
        <p>
          <label htmlFor="email">{t("email")}</label>
          <br />
          <input id="email" name="email" type="email" autoComplete="email" disabled />
        </p>
        <p>
          <label htmlFor="cidade">{t("cidade")}</label>
          <br />
          <input id="cidade" name="cidade" type="text" autoComplete="address-level2" disabled />
        </p>
        <p>
          <label htmlFor="diagnostico_informado">{t("diagnosticoInformado")}</label>
          <br />
          <input id="diagnostico_informado" name="diagnostico_informado" type="text" disabled />
        </p>
        <p>
          <label htmlFor="medico_assistente">{t("medicoAssistente")}</label>
          <br />
          <input id="medico_assistente" name="medico_assistente" type="text" disabled />
        </p>
        <p>
          <label htmlFor="servico_referencia">{t("servicoReferencia")}</label>
          <br />
          <input id="servico_referencia" name="servico_referencia" type="text" disabled />
        </p>
        <p>
          <label htmlFor="senha">{t("senha")}</label>
          <br />
          <input id="senha" name="senha" type="password" autoComplete="new-password" disabled />
        </p>
        <fieldset>
          <legend>Consentimento (LGPD)</legend>
          <p>{t("avisoConsentimento")}</p>
          <p>
            <label>
              <input type="checkbox" name="consentimento" disabled /> {t("aceitoConsentimento")}
            </label>
          </p>
        </fieldset>
        <p>
          <button type="submit" disabled>
            {t("botao")}
          </button>
        </p>
      </form>
      <p className="aviso">{tComum("avisoSemApi")}</p>
    </main>
  );
}

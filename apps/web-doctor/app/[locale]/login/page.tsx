import { getTranslations } from "next-intl/server";

// Shell da tela de login (Fase 0). O formulário é visual: o envio está
// desabilitado até a API existir (POST /auth/login, docs/openapi.yaml).
export default async function LoginPage() {
  const t = await getTranslations("login");
  const tComum = await getTranslations("comum");

  return (
    <main>
      <h1>{t("titulo")}</h1>
      <form>
        <p>
          <label htmlFor="email">{t("email")}</label>
          <br />
          <input id="email" name="email" type="email" autoComplete="email" disabled />
        </p>
        <p>
          <label htmlFor="senha">{t("senha")}</label>
          <br />
          <input id="senha" name="senha" type="password" autoComplete="current-password" disabled />
        </p>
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

# Métricas do piloto — PRD §10

Consultas operacionais para o responsável técnico. Não há papel admin nem UI
de métricas no MVP. Executar somente em ambiente autorizado, com acesso
mínimo, e compartilhar apenas agregados. As consultas abaixo evitam nomes,
títulos, diagnósticos, valores laboratoriais e texto clínico na saída.

Defina a janela antes de rodar, por exemplo:

```sql
-- psql: \set since '2027-01-01'
-- psql: \set until '2027-02-01'
```

## 1. Adoção de upload

Pergunta do PRD: percentual de pacientes que sobem pelo menos N documentos.
Reportar N=1, 3, 5 e 10 para não esconder a distribuição atrás de um corte.

```sql
WITH per_patient AS (
  SELECT p.id, count(d.id) FILTER (
           WHERE d.status NOT IN ('PENDING_UPLOAD', 'UPLOAD_EXPIRED')
         ) AS uploaded_documents
  FROM patients p
  LEFT JOIN documents d ON d.patient_id = p.id
  WHERE p.criado_em >= :'since'::timestamptz
    AND p.criado_em < :'until'::timestamptz
  GROUP BY p.id
)
SELECT count(*) AS patients,
       count(*) FILTER (WHERE uploaded_documents >= 1) AS at_least_1,
       count(*) FILTER (WHERE uploaded_documents >= 3) AS at_least_3,
       count(*) FILTER (WHERE uploaded_documents >= 5) AS at_least_5,
       count(*) FILTER (WHERE uploaded_documents >= 10) AS at_least_10,
       round(avg(uploaded_documents), 2) AS mean_uploaded_documents
FROM per_patient;
```

## 2. Tempo até a timeline “fazer sentido”

Não existe evento de produto que prove que a timeline fez sentido para o
paciente/médico. Proxy honesto: tempo do cadastro até o paciente ter pelo
menos 3 itens datados na timeline (documentos enviados com data ou eventos
manuais). Reportar como proxy de massa crítica, não como utilidade percebida.
Complementar com entrevista curta do piloto.

```sql
WITH items AS (
  SELECT patient_id, created_at AS item_created_at
  FROM documents
  WHERE document_date IS NOT NULL
    AND status NOT IN ('PENDING_UPLOAD', 'UPLOAD_EXPIRED')
  UNION ALL
  SELECT patient_id, created_at
  FROM manual_events
),
ranked AS (
  SELECT patient_id, item_created_at,
         row_number() OVER (PARTITION BY patient_id ORDER BY item_created_at) AS rn
  FROM items
),
third_item AS (
  SELECT patient_id, item_created_at FROM ranked WHERE rn = 3
)
SELECT count(p.id) AS patients,
       count(t.patient_id) AS reached_3_timeline_items,
       percentile_cont(0.5) WITHIN GROUP (
         ORDER BY extract(epoch FROM (t.item_created_at - p.criado_em)) / 86400
       ) AS median_days_to_3_items
FROM patients p
LEFT JOIN third_item t ON t.patient_id = p.id
WHERE p.criado_em >= :'since'::timestamptz
  AND p.criado_em < :'until'::timestamptz;
```

## 3. Uso de timeline e relatório pelo médico

Fonte: `audit_log`, apenas contagens por ação. Uso em consulta não é provado
pela auditoria; ela mostra aberturas/gerações/exportações. Indicação para
outro paciente é dado qualitativo fora do sistema.

```sql
SELECT acao,
       count(*) AS events,
       count(DISTINCT ator_id) AS doctors,
       count(DISTINCT patient_id) AS patients
FROM audit_log
WHERE ator_tipo = 'MEDICO'
  AND criado_em >= :'since'::timestamptz
  AND criado_em < :'until'::timestamptz
  AND acao IN (
    'timeline.read',
    'doctor_patient.profile_read',
    'timeline_report.created',
    'timeline_report.updated',
    'timeline_report.exported'
  )
GROUP BY acao
ORDER BY acao;
```

## 4. Alertas: verdadeiros positivos exigem adjudicação médica

O sistema sabe que uma regra disparou; não sabe sozinho se foi verdadeiro
positivo clínico. Não chamar reconhecimento/resolução de verdadeiro positivo.
Para cada alerta, o médico precisa adjudicar fora desta consulta ou em registro
de piloto aprovado: resultado correto no documento? limiar aplicável? já
conhecido/esperado? ação tomada? Sem essa adjudicação, reportar só volume,
estado e tempo até reconhecimento.

```sql
SELECT rule_code,
       status,
       source_state,
       count(*) AS alerts,
       percentile_cont(0.5) WITHIN GROUP (
         ORDER BY extract(epoch FROM (acknowledged_at - created_at)) / 3600
       ) FILTER (WHERE acknowledged_at IS NOT NULL) AS median_hours_to_acknowledge
FROM lab_alerts
WHERE created_at >= :'since'::timestamptz
  AND created_at < :'until'::timestamptz
GROUP BY rule_code, status, source_state
ORDER BY rule_code, status, source_state;
```

Falsos negativos não aparecem em `lab_alerts`. Amostrar documentos
laboratoriais sem alerta e conferir manualmente contra os três limiares,
registrando só contagens agregadas no relatório do piloto.

## 5. Correção da extração

Fonte: auditoria de confirmação do paciente e validação do médico.
`clinicalDataChanged` é booleano sem PHI e indica mudança em dados objetivos
ou resultados laboratoriais em relação ao estado anterior àquela ação. Ele não
mede acurácia campo a campo nem distingue erro da IA de preferência de formato.

```sql
SELECT acao,
       count(*) AS reviews,
       count(*) FILTER (
         WHERE (metadados ->> 'clinicalDataChanged')::boolean
       ) AS reviews_with_clinical_correction,
       round(
         100.0 * count(*) FILTER (
           WHERE (metadados ->> 'clinicalDataChanged')::boolean
         ) / nullif(count(*), 0),
         1
       ) AS correction_percent
FROM audit_log
WHERE criado_em >= :'since'::timestamptz
  AND criado_em < :'until'::timestamptz
  AND acao IN ('document.extraction_confirmed', 'document.doctor_validated')
GROUP BY acao
ORDER BY acao;
```

Complemento operacional: taxa de falha de extração por categoria, sem títulos.

```sql
SELECT category, status, count(*) AS documents
FROM documents
WHERE created_at >= :'since'::timestamptz
  AND created_at < :'until'::timestamptz
GROUP BY category, status
ORDER BY category, status;
```

## Privacidade das métricas

- Não exportar linhas por paciente para planilha comum.
- Suprimir células pequenas quando o agregado puder identificar alguém no
  contexto do piloto.
- Não incluir `metadados` bruto, títulos, nomes, diagnósticos ou valores.
- Registrar período, ambiente, consulta usada e limitações junto do resultado.

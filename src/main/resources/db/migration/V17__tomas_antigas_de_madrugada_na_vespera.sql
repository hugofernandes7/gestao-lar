-- O dia de medicação passou a começar a lar.medicacao.inicio-dia (05:00) e não à meia-noite. As tomas da noite registadas
-- antes dessa regra, já depois da meia-noite, ficaram no dia civil: apareciam «sem registo» na véspera e ocupavam o lugar
-- da noite seguinte. Passam para a véspera, como as novas.
--
-- Não se mexe: nas do jantar e do deitar cuja véspera já tem registo (não se sabe a que noite pertencem), nas da manhã e
-- do almoço (de madrugada, tanto podem ser atrasadas como adiantadas), nas anuladas e nas registadas pela gestão. As
-- posteriores à regra já têm o dia da véspera e ficam de fora pela condição do dia.
DO $$
DECLARE
    t RECORD;
BEGIN
    -- por ordem do dia: ao recuar uma noite, liberta-se o lugar para a seguinte
    FOR t IN
        SELECT r.id, r.medicacao_plano_id, r.dia
        FROM registo r
        JOIN medicacao_plano p ON p.id = r.medicacao_plano_id
        WHERE r.tipo = 'TOMA' AND NOT r.anulado AND r.registado_em IS NULL
          AND p.horario IN ('JANTAR', 'DEITAR')
          AND (r.data_hora AT TIME ZONE '${fuso}')::time < TIME '${inicioDia}'
          AND (r.data_hora AT TIME ZONE '${fuso}')::date = r.dia
        ORDER BY r.dia, r.id
    LOOP
        UPDATE registo SET dia = t.dia - 1
        WHERE id = t.id
          AND NOT EXISTS (SELECT 1 FROM registo o
                          WHERE o.medicacao_plano_id = t.medicacao_plano_id AND o.tipo = 'TOMA' AND NOT o.anulado
                            AND o.dia = t.dia - 1);
    END LOOP;
END $$;

-- A mesma verificação pode ter mais de uma linha: refeita depois de anulada, ou respondida por duas pessoas ao mesmo tempo.
-- As respostas (e o alerta) de cada uma ficam no histórico. Por fazer, continua a haver no máximo uma de cada.
ALTER TABLE vigilancia_verificacao DROP CONSTRAINT vigilancia_verificacao_plano_id_ordem_key;
CREATE INDEX ix_verificacao_plano ON vigilancia_verificacao (plano_id, ordem);
CREATE UNIQUE INDEX ux_verificacao_por_fazer ON vigilancia_verificacao (plano_id, ordem) WHERE registo_id IS NULL;

-- Notas escritas na gestão (ao tratar uma toma sem registo): quem as escreveu.
ALTER TABLE registo_nota_historico ADD COLUMN alterado_por_gestao BIGINT REFERENCES utilizador_gestao (id);
ALTER TABLE registo_nota_historico ADD CONSTRAINT ck_nota_um_autor CHECK (alterado_por IS NULL OR alterado_por_gestao IS NULL);
-- No tablet, a nota de uma toma exige sempre PIN: numa toma registada pela gestão, a versão sem autor é a da gestão.
UPDATE registo_nota_historico h SET alterado_por_gestao = r.registado_por
FROM registo r WHERE r.id = h.registo_id AND r.registado_por IS NOT NULL AND h.alterado_por IS NULL;

-- Igual em todas as instalações (ver beforeMigrate.sql).
ALTER TABLE condicao_protocolo ALTER COLUMN aviso TYPE VARCHAR(207);

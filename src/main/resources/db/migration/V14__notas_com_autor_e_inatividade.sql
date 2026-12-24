-- Quem escreveu cada versão da nota (NULL = sem sessão de PIN, ou versão anterior a esta migração).
ALTER TABLE registo_nota_historico ADD COLUMN alterado_por BIGINT REFERENCES funcionario (id);

-- Períodos em que o utente esteve desativado: nesses períodos não há tomas em falta, e as falhas de antes da
-- desativação continuam a ver-se no histórico.
CREATE TABLE utente_inatividade (
    id        BIGSERIAL   PRIMARY KEY,
    utente_id BIGINT      NOT NULL REFERENCES utente (id) ON DELETE CASCADE,
    inicio    TIMESTAMPTZ NOT NULL,
    fim       TIMESTAMPTZ,                       -- NULL = continua desativado
    CONSTRAINT ck_inatividade_fim CHECK (fim IS NULL OR fim >= inicio)
);
CREATE UNIQUE INDEX ux_inatividade_aberta ON utente_inatividade (utente_id) WHERE fim IS NULL;

-- De quem já estava desativado não se sabe desde quando: considera-se desde sempre.
INSERT INTO utente_inatividade (utente_id, inicio)
SELECT id, TIMESTAMPTZ '1970-01-01 00:00:00+00' FROM utente WHERE NOT ativo;

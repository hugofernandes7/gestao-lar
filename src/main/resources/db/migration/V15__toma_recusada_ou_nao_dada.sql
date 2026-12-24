-- Uma toma pode ficar registada como dada (detalhe NULL, como até aqui), RECUSOU ou NAO_DADA; estas duas têm motivo.
ALTER TABLE registo ADD COLUMN motivo VARCHAR(30);
ALTER TABLE registo ADD CONSTRAINT ck_toma_motivo CHECK (
    (detalhe IS NOT NULL AND detalhe IN ('RECUSOU', 'NAO_DADA') AND tipo = 'TOMA') = (motivo IS NOT NULL));
ALTER TABLE registo ADD CONSTRAINT ck_toma_detalhe CHECK (
    tipo <> 'TOMA' OR detalhe IS NULL OR detalhe IN ('RECUSOU', 'NAO_DADA'));

-- Toma registada mais tarde no /admin: data_hora é a hora PREVISTA; aqui fica quem a registou e quando.
ALTER TABLE registo ADD COLUMN registado_por BIGINT REFERENCES utilizador_gestao (id);
ALTER TABLE registo ADD COLUMN registado_em TIMESTAMPTZ;
ALTER TABLE registo ADD CONSTRAINT ck_registado_depois CHECK ((registado_por IS NULL) = (registado_em IS NULL));

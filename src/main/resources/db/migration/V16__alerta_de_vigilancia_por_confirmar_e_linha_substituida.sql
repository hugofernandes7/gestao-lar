-- «Avisar a enfermagem agora» fica à vista até alguém confirmar que avisou (quem e quando).
ALTER TABLE vigilancia_verificacao ADD COLUMN alerta_visto_em  TIMESTAMPTZ;
ALTER TABLE vigilancia_verificacao ADD COLUMN alerta_visto_por BIGINT REFERENCES funcionario (id);
-- Os alertas antigos não voltam todos a aparecer; os das últimas 48 h ficam por confirmar.
UPDATE vigilancia_verificacao SET alerta_visto_em = feita_em WHERE alerta AND feita_em < now() - INTERVAL '48 hours';

-- Trocar o medicamento de uma linha que já tem registo no dia cria uma linha nova, que aponta para a anterior.
ALTER TABLE medicacao_plano ADD COLUMN substitui_id BIGINT REFERENCES medicacao_plano (id);

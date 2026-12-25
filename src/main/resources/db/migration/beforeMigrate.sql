-- Corre antes de cada migração. A V8 põe «[DEMO] » (7 caracteres) no início dos avisos, que na V7 tinham no máximo 200: um
-- aviso editado com mais de 193 não cabia e a aplicação não arrancava. A V8 já não se pode alterar; alarga-se a coluna antes.
DO $$
BEGIN
    IF to_regclass('condicao_protocolo') IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM pg_attribute WHERE attrelid = to_regclass('condicao_protocolo') AND attname = 'ativa') THEN
        ALTER TABLE condicao_protocolo ALTER COLUMN aviso TYPE VARCHAR(207);
    END IF;
END $$;

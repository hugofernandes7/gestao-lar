package pt.lar.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import pt.lar.BaseIntegracaoTest;

/** Uma instalação antiga com dados (num esquema à parte) atualizada até à versão atual. */
class AtualizarVersaoAntigaTest extends BaseIntegracaoTest {

    @Autowired Flyway flyway;

    private SingleConnectionDataSource ligacao;
    private JdbcTemplate antiga;

    @BeforeEach
    void abrir() {
        jdbc.execute("drop schema if exists antiga cascade");
        ligacao = new SingleConnectionDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword(), true);
        antiga = new JdbcTemplate(ligacao);
    }

    @AfterEach
    void apagarEsquema() {
        ligacao.destroy();
        jdbc.execute("drop schema if exists antiga cascade");
    }

    private void migrar(String ate) {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()).schemas("antiga")
                .placeholders(flyway.getConfiguration().getPlaceholders()).target(ate).load().migrate();
        antiga.execute("set search_path to antiga");
    }

    private Long id(String sql, Object... args) {
        return antiga.queryForObject(sql + " returning id", Long.class, args);
    }

    @Test
    void umAvisoDe200CaracteresNaV7NaoImpedeAAtualizacao() {
        migrar("7");
        String aviso = "x".repeat(200);
        antiga.update("update condicao_protocolo set aviso = ? where codigo = 'ANTICOAGULADO'", aviso);
        migrar("latest");
        assertThat(antiga.queryForObject("select aviso from condicao_protocolo where codigo = 'ANTICOAGULADO'", String.class))
                .as("sem cortar nada").isEqualTo("[DEMO] " + aviso);
    }

    @Test
    void aV18DaAutorAsNotasDaGestaoENaoMexeNasOutras() {
        migrar("17");
        Long rita = id("insert into utilizador_gestao (nome, username, password_hash, perfil) values ('Rita', 'rita', 'x', 'ENFERMEIRO')");
        Long ana = id("insert into funcionario (numero, nome, pin_hash, criado_em) values (1, 'Ana', 'x', now())");
        Long maria = id("insert into utente (nome, quarto) values ('Maria', '1')");
        Long plano = id("insert into medicacao_plano (utente_id, medicamento, dose, horario, criado_em, atualizado_em) "
                + "values (?, 'Ramipril', '5 mg', 'MANHA', now(), now())", maria);
        Long tratada = id("insert into registo (utente_id, tipo, detalhe, motivo, medicacao_plano_id, data_hora, dia, registado_por, registado_em) "
                + "values (?, 'TOMA', 'NAO_DADA', 'AUSENTE', ?, now(), current_date, ?, now())", maria, plano, rita);
        Long queda = id("insert into registo (utente_id, tipo, detalhe, data_hora, dia) values (?, 'QUEDA', 'SEM_LESAO', now(), current_date)", maria);
        String nota = "insert into registo_nota_historico (registo_id, nota, alterado_em, alterado_por) values (?, 'x', now(), ?)";
        Long daRita = id(nota, tratada, null), daAna = id(nota, tratada, ana), antigaSemPin = id(nota, queda, null);
        migrar("latest");

        String autor = "select alterado_por_gestao from registo_nota_historico where id = ?";
        assertThat(antiga.queryForObject(autor, Long.class, daRita)).isEqualTo(rita);
        assertThat(antiga.queryForObject(autor, Long.class, daAna)).isNull();
        assertThat(antiga.queryForObject(autor, Long.class, antigaSemPin)).isNull();
        assertThatThrownBy(() -> antiga.update("update registo_nota_historico set alterado_por_gestao = ? where id = ?", rita, daAna))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}

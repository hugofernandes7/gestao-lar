package pt.lar.services;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import pt.lar.BaseIntegracaoTest;

/** V17 aplicada a uma base com dados: as tomas da noite registadas de madrugada, antes da regra das 05:00, vão para a véspera. */
class TomasAntigasDeMadrugadaTest extends BaseIntegracaoTest {

    private static final LocalDate DIA_2 = LocalDate.of(2026, 11, 2);
    private static final LocalDate DIA_3 = DIA_2.plusDays(1);
    private static final LocalDate DIA_4 = DIA_2.plusDays(2);

    @Autowired Flyway flyway;

    private SingleConnectionDataSource ligacao;
    private JdbcTemplate antiga;
    private long deitar;

    /** Uma base tal como estava na V16, num esquema à parte. */
    @BeforeEach
    void baseNaV16() {
        jdbc.execute("drop schema if exists antiga cascade");
        flyway("16", Map.of()).migrate();
        ligacao = new SingleConnectionDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword(), true);
        antiga = new JdbcTemplate(ligacao);
        antiga.execute("set search_path to antiga");
        antiga.update("insert into utente (nome, quarto) values ('Maria', '1')");
        deitar = plano("DEITAR");
    }

    @AfterEach
    void apagarEsquema() {
        ligacao.destroy();
        jdbc.execute("drop schema if exists antiga cascade");
    }

    /** Com os valores da própria aplicação ({@code application.yml}), salvo os indicados. */
    private Flyway flyway(String alvo, Map<String, String> valores) {
        Map<String, String> v = new HashMap<>(flyway.getConfiguration().getPlaceholders());
        v.putAll(valores);
        return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("antiga").placeholders(v).target(alvo).load();
    }

    private void aplicarV17() { flyway("17", Map.of()).migrate(); }

    private long plano(String horario) {
        return antiga.queryForObject("insert into medicacao_plano (utente_id, medicamento, dose, horario, criado_em, atualizado_em) "
                + "select id, 'Lorazepam', '1 mg', ?, '2026-10-01', '2026-10-01' from utente returning id", Long.class, horario);
    }

    private long toma(long plano, String horaDeLisboa, LocalDate dia) {
        return antiga.queryForObject("insert into registo (utente_id, tipo, medicacao_plano_id, data_hora, dia) "
                + "select utente_id, 'TOMA', id, ?, ? from medicacao_plano where id = ? returning id", Long.class,
                Timestamp.from(LocalDateTime.parse(horaDeLisboa).atZone(LISBOA).toInstant()), dia, plano);
    }

    private LocalDate dia(long registo) {
        return antiga.queryForObject("select dia from registo where id = ?", LocalDate.class, registo);
    }

    @Test
    void aTomaDaNoiteDadaDepoisDaMeiaNoitePassaParaAVespera() {
        long t = toma(deitar, "2026-11-03T00:10:00", DIA_3);
        long jantar = toma(plano("JANTAR"), "2026-11-03T00:30:00", DIA_3);
        aplicarV17();
        assertThat(dia(t)).isEqualTo(DIA_2);
        assertThat(dia(jantar)).isEqualTo(DIA_2);
    }

    @Test
    void variasNoitesSeguidasRecuamTodasSemChocarem() {
        long terceira = toma(deitar, "2026-11-04T00:05:00", DIA_4);          // inserida primeiro: a ordem não pode depender do id
        long segunda = toma(deitar, "2026-11-03T00:10:00", DIA_3);
        aplicarV17();
        assertThat(dia(segunda)).isEqualTo(DIA_2);
        assertThat(dia(terceira)).isEqualTo(DIA_3);
    }

    @Test
    void seAVesperaJaTemRegistoFicaOndeEstava() {
        toma(deitar, "2026-11-02T22:05:00", DIA_2);
        long t = toma(deitar, "2026-11-03T00:10:00", DIA_3);
        aplicarV17();
        assertThat(dia(t)).isEqualTo(DIA_3);
    }

    @Test
    void umaAnuladaNaVesperaNaoImpede() {
        long anulada = toma(deitar, "2026-11-02T22:05:00", DIA_2);
        antiga.update("update registo set anulado = true, anulado_em = now() where id = ?", anulada);
        long t = toma(deitar, "2026-11-03T00:10:00", DIA_3);
        aplicarV17();
        assertThat(dia(t)).isEqualTo(DIA_2);
        assertThat(dia(anulada)).isEqualTo(DIA_2);
    }

    @Test
    void naoMexeNoQueJaEstavaCertoNemNoQueEAmbiguo() {
        long jaNaVespera = toma(deitar, "2026-11-04T00:10:00", DIA_3);        // registada já com a regra das 05:00
        long aHoras = toma(plano("DEITAR"), "2026-11-03T22:10:00", DIA_3);
        long asCinco = toma(plano("DEITAR"), "2026-11-03T05:00:00", DIA_3);
        long manha = toma(plano("MANHA"), "2026-11-03T04:40:00", DIA_3);      // tanto pode ser atrasada como adiantada
        long banho = antiga.queryForObject("insert into registo (utente_id, tipo, data_hora, dia) "
                + "select id, 'BANHO', '2026-11-03T00:20:00Z', '2026-11-03' from utente returning id", Long.class);
        aplicarV17();
        for (long r : new long[] {jaNaVespera, aHoras, asCinco, manha, banho}) assertThat(dia(r)).isEqualTo(DIA_3);
    }

    @Test
    void contaAHoraDeLisboaTambemNoVerao() {
        long t = antiga.queryForObject("insert into registo (utente_id, tipo, medicacao_plano_id, data_hora, dia) "
                + "select utente_id, 'TOMA', id, '2026-07-10T23:30:00Z', '2026-07-11' from medicacao_plano where id = ? returning id",
                Long.class, deitar);                                            // 00:30 de dia 11 em Lisboa
        aplicarV17();
        assertThat(dia(t)).isEqualTo(LocalDate.of(2026, 7, 10));
    }

    @Test
    void usaAHoraConfiguradaPeloLar() {
        long antes = toma(deitar, "2026-11-03T02:59:00", DIA_3);
        long depois = toma(plano("DEITAR"), "2026-11-03T03:30:00", DIA_3);
        flyway("17", Map.of("inicioDia", "03:00")).migrate();
        assertThat(dia(antes)).isEqualTo(DIA_2);
        assertThat(dia(depois)).isEqualTo(DIA_3);
    }

    @Test
    void aAplicacaoPassaOFusoEAHoraDaConfiguracao() {
        assertThat(flyway.getConfiguration().getPlaceholders()).containsEntry("fuso", "Europe/Lisbon").containsEntry("inicioDia", "05:00");
    }
}

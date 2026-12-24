package pt.lar.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import pt.lar.BaseIntegracaoTest;
import pt.lar.models.Funcionario;
import pt.lar.models.Horario;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.Registo;
import pt.lar.models.TipoRegisto;
import pt.lar.models.Utente;
import pt.lar.services.PlanoService.Dados;

/** Tomas depois da meia-noite (contam para a véspera) e tomas que ficaram sem registo (não desaparecem no dia seguinte). */
@AutoConfigureMockMvc
class TomasEmFaltaTest extends BaseIntegracaoTest {

    private static final LocalDate DIA3 = LocalDate.of(2026, 11, 3);

    @Autowired RegistoService servico;
    @Autowired PlanoService planoService;
    @Autowired TomasEmFaltaService faltas;
    @Autowired FichaService fichas;
    @Autowired GrelhaService grelha;
    @Autowired UtenteAdminService utenteAdmin;
    @Autowired HistoricoService historico;
    @Autowired MockMvc mvc;

    private Utente maria;
    private Funcionario ana;

    @BeforeEach
    void cenario() {
        relogio.definir("2026-11-02T23:30:00");              // planos criados depois das tomas de dia 2
        ana = funcionaria(1, "Ana Ferreira", "1111");
        maria = utente("Maria");
    }

    private MedicacaoPlano prescrever(String medicamento, Horario h) {
        return planoService.criar(maria.getId(), new Dados(medicamento, "1 mg", h, null), null);
    }

    private java.util.List<String> emFalta(LocalDate dia) {
        return faltas.doDia(dia, null).stream().map(TomasEmFaltaService.Falta::descricao).toList();
    }

    // ---- depois da meia-noite ------------------------------------------------------------------

    @Test
    void aTomaDeDeitarDadaDepoisDaMeiaNoiteNaoOcupaADaNoiteSeguinte() {
        MedicacaoPlano p = prescrever("Lorazepam", Horario.DEITAR);
        relogio.definir("2026-11-04T00:10:00");
        Registo primeira = servico.toma(maria.getId(), p.getId(), ana).registo();
        assertThat(primeira.getDia()).isEqualTo(DIA3);

        assertThat(servico.toma(maria.getId(), p.getId(), ana).novo()).isFalse();   // a mesma noite: não se dá duas vezes

        relogio.definir("2026-11-04T22:05:00");
        var segunda = servico.toma(maria.getId(), p.getId(), ana);
        assertThat(segunda.novo()).isTrue();
        assertThat(segunda.registo().getDia()).isEqualTo(DIA3.plusDays(1));
    }

    @Test
    void depoisDaMeiaNoiteOAtrasoMantemSeAteSeDar() {
        MedicacaoPlano p = prescrever("Lorazepam", Horario.DEITAR);
        relogio.definir("2026-11-04T00:10:00");
        assertThat(grelha.cartoes().get(0).atraso()).isTrue();
        servico.toma(maria.getId(), p.getId(), ana);
        assertThat(grelha.cartoes().get(0).atraso()).isFalse();
    }

    @Test
    void deMadrugadaAFichaDizQueEAMedicacaoDeOntemEHojeMostraATomaAcabadaDeDar() {
        MedicacaoPlano manha = prescrever("Ramipril", Horario.MANHA);
        MedicacaoPlano noite = prescrever("Lorazepam", Horario.DEITAR);
        relogio.definir("2026-11-03T09:05:00");
        servico.toma(maria.getId(), manha.getId(), ana);
        relogio.definir("2026-11-04T00:10:00");
        servico.toma(maria.getId(), noite.getId(), ana);

        var f = fichas.montar(maria.getId(), FichaService.Painel.MEDICACAO, null, null, FichaService.Aba.REGISTOS, true);
        assertThat(f.avisoMadrugada()).contains("03/11").contains("05:00");
        assertThat(f.grupos()).allSatisfy(g -> assertThat(g.linhas()).allMatch(FichaService.LinhaToma::dada));
        assertThat(f.hoje()).extracting(FichaService.LinhaHoje::texto).containsExactly("Medicação: Lorazepam 1 mg");

        relogio.definir("2026-11-04T10:00:00");
        f = fichas.montar(maria.getId(), FichaService.Painel.MEDICACAO, null, null, FichaService.Aba.REGISTOS, true);
        assertThat(f.avisoMadrugada()).isNull();
        assertThat(f.grupos()).allSatisfy(g -> assertThat(g.linhas()).noneMatch(FichaService.LinhaToma::dada));
        assertThat(f.hoje()).hasSize(1);
        assertThat(historico.listar(DIA3, null)).extracting(HistoricoService.Linha::hora).contains("00:10 (dia seguinte)");
    }

    @Test
    void osOutrosRegistosContinuamNoDiaCivil() {
        relogio.definir("2026-11-04T00:10:00");
        assertThat(servico.banho(maria.getId()).registo().getDia()).isEqualTo(DIA3.plusDays(1));
    }

    // ---- tomas sem registo ---------------------------------------------------------------------

    @Test
    void aTomaSemRegistoContinuaVisivelNosDiasSeguintes() {
        prescrever("Ramipril", Horario.MANHA);
        MedicacaoPlano dada = prescrever("Metformina", Horario.ALMOCO);
        relogio.definir("2026-11-03T13:05:00");
        servico.toma(maria.getId(), dada.getId(), ana);

        relogio.definir("2026-11-04T08:00:00");
        assertThat(emFalta(DIA3)).containsExactly("Ramipril 1 mg");
        relogio.definir("2026-11-20T08:00:00");
        assertThat(emFalta(DIA3)).containsExactly("Ramipril 1 mg");
    }

    @Test
    void umaTomaAnuladaContaComoSemRegisto() {
        MedicacaoPlano p = prescrever("Ramipril", Horario.MANHA);
        relogio.definir("2026-11-03T09:05:00");
        Registo r = servico.toma(maria.getId(), p.getId(), ana).registo();
        relogio.definir("2026-11-04T08:00:00");
        assertThat(emFalta(DIA3)).isEmpty();
        servico.anularNoAdmin(r.getId(), null);
        assertThat(emFalta(DIA3)).containsExactly("Ramipril 1 mg");
    }

    @Test
    void hojeSoEntramAsQueJaEstaoEmAtrasoEAntesDaPrescricaoNaoHaFaltas() {
        prescrever("Ramipril", Horario.MANHA);
        relogio.definir("2026-11-03T10:00:00");
        assertThat(emFalta(DIA3)).isEmpty();
        relogio.definir("2026-11-03T10:00:01");
        assertThat(emFalta(DIA3)).hasSize(1);
        assertThat(emFalta(DIA3.minusDays(1))).isEmpty();
        assertThat(emFalta(DIA3.plusDays(1))).isEmpty();
    }

    @Test
    void contaOQueEstavaPrescritoAHoraDaTomaMesmoQueOPlanoMudeDepois() {
        MedicacaoPlano mudado = prescrever("Ramipril", Horario.MANHA);
        MedicacaoPlano retirado = prescrever("Metformina", Horario.ALMOCO);
        relogio.definir("2026-11-04T08:00:00");
        planoService.atualizar(maria.getId(), mudado.getId(), new Dados("Ramipril", "9 mg", Horario.JANTAR, null), null);
        planoService.remover(maria.getId(), retirado.getId(), null);

        assertThat(emFalta(DIA3)).containsExactly("Ramipril 1 mg", "Metformina 1 mg");
        relogio.definir("2026-11-05T08:00:00");
        assertThat(emFalta(DIA3.plusDays(1))).containsExactly("Ramipril 9 mg");
    }

    @Test
    void desativarOUtenteNaoApagaAsFaltasAnterioresNemCriaNovas() {
        prescrever("Ramipril", Horario.MANHA);
        relogio.definir("2026-11-03T20:00:00");
        utenteAdmin.definirAtivo(maria.getId(), false);
        relogio.definir("2026-11-05T20:00:00");
        utenteAdmin.definirAtivo(maria.getId(), true);
        relogio.definir("2026-11-07T08:00:00");

        assertThat(emFalta(DIA3)).hasSize(1);
        assertThat(emFalta(DIA3.plusDays(1))).isEmpty();
        assertThat(emFalta(DIA3.plusDays(2))).isEmpty();
        assertThat(emFalta(DIA3.plusDays(3))).hasSize(1);
    }

    @Test
    void oAdminAvisaEListaEOPainelDeMedicacaoDizQuaisSoComPin() throws Exception {
        prescrever("Ramipril", Horario.MANHA);
        relogio.definir("2026-11-04T08:00:00");
        assertThat(pagina("/admin/utentes")).contains("1 toma ficou sem registo", "dia=2026-11-03");
        assertThat(pagina("/admin/historico?dia=2026-11-03")).contains("Medicação sem registo (1)", "Ramipril 1 mg");
        assertThat(pagina("/admin/historico?dia=2026-11-03&tipo=BANHO")).doesNotContain("Ramipril");
        assertThat(pagina("/tablet/utentes/" + maria.getId())).doesNotContain("Sem registo em", "Ramipril");
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/tablet/acesso").session(s).param("numero", "1").param("pin", "1111"));
        assertThat(mvc.perform(get("/tablet/utentes/" + maria.getId() + "?painel=medicacao").session(s)).andReturn()
                .getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .contains("Sem registo em 03/11 — avisar a enfermagem", "Manhã: Ramipril 1 mg");
    }

    private String pagina(String url) throws Exception {
        return mvc.perform(get(url).with(user("enfermeira").roles("ENFERMEIRO"))).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    // ---- horário mudado no próprio dia, e utente fora do lar --------------------------------------------------

    @Test
    void mudarAHoraNoProprioDiaDeixaUmaSoFaltaNaHoraNova() {
        MedicacaoPlano p = prescrever("Ramipril", Horario.MANHA);
        relogio.definir("2026-11-03T10:30:00");
        assertThat(emFalta(DIA3)).hasSize(1);
        planoService.atualizar(maria.getId(), p.getId(), new Dados("Ramipril", "1 mg", Horario.DEITAR, null), null);
        assertThat(emFalta(DIA3)).as("passou para as 22:00, que ainda não chegaram").isEmpty();

        relogio.definir("2026-11-04T10:00:00");
        assertThat(faltas.doDia(DIA3, null)).extracting(TomasEmFaltaService.Falta::hora).containsExactly("22:00");
        assertThat(servico.registarFalta(maria.getId(), p.getId(), DIA3, null, null, gestora())).isTrue();
        assertThat(historico.listar(DIA3, null)).extracting(HistoricoService.Linha::hora).containsExactly("22:00 (prevista)");
        assertThat(emFalta(DIA3)).isEmpty();
    }

    @Test
    void mudarAHoraDepoisDeTudoTerPassadoMantemAFaltaDaHoraAntiga() {
        MedicacaoPlano p = prescrever("Ramipril", Horario.MANHA);
        relogio.definir("2026-11-03T23:30:00");
        planoService.atualizar(maria.getId(), p.getId(), new Dados("Ramipril", "1 mg", Horario.DEITAR, null), null);
        relogio.definir("2026-11-04T10:00:00");
        assertThat(faltas.doDia(DIA3, null)).extracting(TomasEmFaltaService.Falta::hora).containsExactly("09:00");
    }

    @Test
    void outroMedicamentoNaMesmaLinhaNaoEscondeAFaltaDoAnteriorECadaUmaSeTrataNaSuaHora() {
        MedicacaoPlano p = prescrever("Ramipril", Horario.MANHA);
        relogio.definir("2026-11-03T10:30:00");
        planoService.atualizar(maria.getId(), p.getId(), new Dados("Varfarina", "5 mg", Horario.DEITAR, null), null);
        relogio.definir("2026-11-04T10:00:00");
        assertThat(emFalta(DIA3)).containsExactly("Ramipril 1 mg", "Varfarina 5 mg");
        servico.registarFalta(maria.getId(), p.getId(), Horario.DEITAR, DIA3, null, null, gestora());
        assertThat(historico.listar(DIA3, null)).extracting(HistoricoService.Linha::descricao).containsExactly("Varfarina 5 mg");
    }

    @Test
    void quemEsteveForaAHoraDaTomaNaoATemEmAtrasoMasAFichaAvisa() {
        prescrever("Ramipril", Horario.MANHA);
        prescrever("Metformina", Horario.ALMOCO);
        relogio.definir("2026-11-03T07:00:00");
        utenteAdmin.definirAtivo(maria.getId(), false);
        relogio.definir("2026-11-03T12:00:00");
        utenteAdmin.definirAtivo(maria.getId(), true);
        assertThat(grelha.cartoes().get(0).atraso()).isFalse();
        var linhas = fichas.montar(maria.getId(), FichaService.Painel.MEDICACAO, null, null, FichaService.Aba.REGISTOS, true)
                .grupos().stream().flatMap(g -> g.linhas().stream()).toList();
        assertThat(linhas).noneMatch(FichaService.LinhaToma::atraso);
        assertThat(linhas).extracting(FichaService.LinhaToma::mudanca)
                .containsExactly("Estava fora do lar às 09:00: confirmar com a enfermagem antes de dar", null);

        relogio.definir("2026-11-03T14:30:00");                                  // a do almoço já apanhou o utente no lar
        assertThat(grelha.cartoes().get(0).atraso()).isTrue();
    }

    private pt.lar.models.UtilizadorGestao gestora() {
        return utilizadores.findByUsername("rita").orElseGet(() -> utilizadores.save(
                new pt.lar.models.UtilizadorGestao("Enfermeira Rita", "rita", "x", pt.lar.models.Perfil.ENFERMEIRO)));
    }
}

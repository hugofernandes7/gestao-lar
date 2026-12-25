package pt.lar.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pt.lar.BaseIntegracaoTest;
import pt.lar.models.Funcionario;
import pt.lar.models.Horario;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.MotivoToma;
import pt.lar.models.Perfil;
import pt.lar.models.Utente;
import pt.lar.models.UtilizadorGestao;

/** O plano muda com tomas já registadas, ou com o ecrã aberto: nenhuma toma passa para outro medicamento, dose ou dia. */
@AutoConfigureMockMvc
class MudancaDePlanoTest extends BaseIntegracaoTest {

    @Autowired RegistoService servico;
    @Autowired PlanoService planoService;
    @Autowired FichaService fichas;
    @Autowired FichaEmergenciaService emergencia;
    @Autowired TomasEmFaltaService faltas;
    @Autowired GrelhaService grelha;
    @Autowired MockMvc mvc;

    private Utente maria;
    private Funcionario ana;
    private UtilizadorGestao enfermeira;
    private MedicacaoPlano plano;

    @BeforeEach
    void cenario() {
        relogio.definir("2026-11-01T08:00:00");
        ana = funcionaria(1, "Ana Ferreira", "1111");
        enfermeira = utilizadores.save(new UtilizadorGestao("Enfermeira Rita", "enfermeira", "x", Perfil.ENFERMEIRO));
        maria = utente("Maria");
        plano = planoService.criar(maria.getId(), new PlanoService.Dados("Paracetamol", "1 g", Horario.MANHA, null), enfermeira);
        relogio.definir("2026-11-03T09:05:00");
    }

    private boolean mudar(String medicamento, String dose, Horario h) {
        return planoService.atualizar(maria.getId(), plano.getId(), new PlanoService.Dados(medicamento, dose, h, null), enfermeira);
    }

    private FichaService.LinhaToma linha() {
        var grupos = fichas.montar(maria.getId(), FichaService.Painel.MEDICACAO, null, null, FichaService.Aba.REGISTOS, true).grupos();
        assertThat(grupos).hasSize(1);
        assertThat(grupos.get(0).linhas()).hasSize(1);
        return grupos.get(0).linhas().get(0);
    }

    private String ultimaToma() {
        return emergencia.montar(maria.getId(), "T").medicacao().get(0).ultimaToma();
    }

    // ---- mudar o horário e voltar atrás -----------------------------------------------------------------

    @Test
    void mudarOHorarioPorEnganoEVoltarAtrasNaoApagaOAtraso() {
        relogio.definir("2026-11-03T10:30:00");
        assertThat(linha().atraso()).isTrue();
        mudar("Paracetamol", "1 g", Horario.ALMOCO);
        assertThat(linha().atraso()).as("agora é às 13:00").isFalse();
        relogio.definir("2026-11-03T10:32:00");
        mudar("Paracetamol", "1 g", Horario.MANHA);
        assertThat(linha().atraso()).isTrue();
        assertThat(grelha.cartoes().get(0).atraso()).isTrue();
        assertThat(faltas.doDia(java.time.LocalDate.of(2026, 11, 3), null)).hasSize(1);
        relogio.definir("2026-11-04T09:30:00");
        assertThat(linha().atraso()).as("no dia seguinte volta a contar do zero").isFalse();
    }

    @Test
    void passarParaUmHorarioQueJaPassouNaoCriaAtrasoMesmoQueOutroDiaTenhaSidoAssim() {
        mudar("Paracetamol", "1 g", Horario.ALMOCO);                                   // 03/11, às 09:05
        relogio.definir("2026-11-04T10:30:00");
        mudar("Paracetamol", "1 g", Horario.MANHA);                                    // às 09:00 de hoje já era ao almoço
        assertThat(linha().atraso()).isFalse();
        relogio.definir("2026-11-05T10:30:00");
        assertThat(linha().atraso()).isTrue();
    }

    // ---- editar uma linha já registada ------------------------------------------------------------------

    @Test
    void trocarOMedicamentoDepoisDeDadoNaoFazONovoAparecerComoDado() {
        servico.toma(maria.getId(), plano.getId(), ana);
        relogio.definir("2026-11-03T10:00:00");
        assertThat(mudar("Varfarina", "5 mg", Horario.JANTAR)).isTrue();

        assertThat(linha().dada()).isFalse();
        assertThat(linha().mudanca()).isEqualTo("Substitui Paracetamol 1 g, já dado às 09:05");
        assertThat(ultimaToma()).isEqualTo("nenhuma deste medicamento. Antes: Paracetamol 1 g, dado em 03/11/2026 09:05");
        assertThat(planoService.ativos(maria.getId())).hasSize(1);

        relogio.definir("2026-11-03T21:00:00");
        assertThat(grelha.cartoes().get(0).atraso()).as("a toma nova conta para o atraso").isTrue();
        assertThat(faltas.doDia(LocalDate.of(2026, 11, 3), null)).extracting(TomasEmFaltaService.Falta::descricao).containsExactly("Varfarina 5 mg");
        assertThat(servico.toma(maria.getId(), linha().plano().getId(), ana).novo()).isTrue();
        assertThat(linha().mudanca()).isNull();
        assertThat(ultimaToma()).isEqualTo("03/11/2026 21:00");
    }

    @Test
    void trocarDepoisDeUmaRecusaTambemDeixaONovoPorDar() {
        servico.tomaNaoDada(maria.getId(), plano.getId(), MotivoToma.NAO_QUIS, ana);
        assertThat(mudar("Ibuprofeno", "400 mg", Horario.MANHA)).isTrue();
        assertThat(linha().naoTomou()).isNull();
        assertThat(linha().mudanca()).isNull();
    }

    @Test
    void corrigirADoseNaoVoltaAPedirATomaMasDizOQueFoiDado() {
        servico.toma(maria.getId(), plano.getId(), ana);
        assertThat(mudar("paracetamol", "500 mg", Horario.MANHA)).isFalse();

        assertThat(linha().dada()).as("não pode ser dado duas vezes").isTrue();
        assertThat(linha().mudanca()).isEqualTo("Registado como: Paracetamol 1 g");
        assertThat(ultimaToma()).isEqualTo("03/11/2026 09:05 (foi dado: Paracetamol 1 g)");
    }

    @Test
    void semRegistoHojeALinhaMantemSeEATomaDeOntemContinuaASerDoAntigo() {
        relogio.definir("2026-11-02T09:10:00");
        servico.toma(maria.getId(), plano.getId(), ana);
        relogio.definir("2026-11-03T10:30:00");
        assertThat(mudar("Varfarina", "5 mg", Horario.MANHA)).isFalse();

        assertThat(linha().atraso()).as("continua em atraso").isTrue();
        assertThat(ultimaToma()).isEqualTo("nenhuma deste medicamento. Antes: Paracetamol 1 g, dado em 02/11/2026 09:10");
    }

    // ---- ecrã aberto antes de mudar o dia ou o plano ------------------------------------------------------

    private MockHttpSession entrar() throws Exception {
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/tablet/acesso").session(s).param("numero", "1").param("pin", "1111"));
        return s;
    }

    private String html(MockHttpServletRequestBuilder b, MockHttpSession s) throws Exception {
        return mvc.perform(b.session(s).header("HX-Request", "true")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String tomas() { return "/tablet/utentes/" + maria.getId() + "/tomas/" + plano.getId(); }

    @Test
    void umEcraAbertoAntesDas5NaoRegistaNoDiaNovo() throws Exception {
        mudar("Paracetamol", "1 g", Horario.DEITAR);
        relogio.definir("2026-11-04T04:59:30");
        MockHttpSession s = entrar();
        String visto = linha().visto();
        assertThat(html(get("/tablet/utentes/" + maria.getId()).param("painel", "medicacao"), s)).contains(tomas() + "?visto=" + visto);

        relogio.definir("2026-11-04T05:00:10");
        assertThat(html(post(tomas()).param("visto", visto), s)).contains("Começou um novo dia de medicação", "Nada ficou registado");
        assertThat(html(get(tomas() + "/nao-tomou").param("visto", visto), s)).contains("Começou um novo dia de medicação");
        assertThat(html(post(tomas() + "/nao-tomou/NAO_QUIS").param("visto", visto), s)).contains("Começou um novo dia de medicação");
        assertThat(html(post(tomas()), s)).as("sem dizer o que viu").contains("Nada ficou registado");
        assertThat(registos.count()).isZero();

        assertThat(html(post(tomas()).param("visto", linha().visto()), s)).contains("dado às 05:00");      // já com a lista de hoje
    }

    @Test
    void seAEnfermagemMudaADoseComOEcraAbertoNaoSeRegistaADoseQueNaoSeViu() throws Exception {
        MockHttpSession s = entrar();
        String visto = linha().visto();
        relogio.definir("2026-11-03T09:06:00");
        mudar("Paracetamol", "500 mg", Horario.MANHA);
        assertThat(html(post(tomas()).param("visto", visto), s)).contains("O plano de medicação mudou", "500 mg");
        planoService.remover(maria.getId(), plano.getId(), enfermeira);
        assertThat(html(post(tomas()).param("visto", visto), s)).contains("O plano de medicação mudou");
        assertThat(registos.count()).isZero();
    }

    // ---- admin ---------------------------------------------------------------------------------------------

    @Test
    void oAdminAvisaDaAlergiaPorPassarEDaLinhaNova() throws Exception {
        servico.toma(maria.getId(), plano.getId(), ana);
        String base = "/admin/utentes/" + maria.getId() + "/plano";
        var r = mvc.perform(post(base + "/" + plano.getId()).with(user("enfermeira").roles("ENFERMEIRO")).with(csrf())
                .param("medicamento", "Ibuprofeno").param("dose", "400 mg").param("horario", "MANHA")
                .param("observacoes", "Alérgica à penicilina")).andReturn();
        assertThat((String) r.getFlashMap().get("sucesso")).contains("o novo aparece por dar");

        assertThat(mvc.perform(get(base).with(user("enfermeira").roles("ENFERMEIRO"))).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8)).contains("não está no perfil de atenção", "«Alérgica à penicilina»");

        Long nova = planoService.ativos(maria.getId()).get(0).getId();
        r = mvc.perform(post(base + "/" + nova + "/remover").with(user("enfermeira").roles("ENFERMEIRO")).with(csrf())).andReturn();
        assertThat((String) r.getFlashMap().get("sucesso")).contains("não está no perfil de atenção: «Alérgica à penicilina»");
    }
}

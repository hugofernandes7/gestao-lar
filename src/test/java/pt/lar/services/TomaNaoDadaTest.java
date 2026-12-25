package pt.lar.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pt.lar.BaseIntegracaoTest;
import pt.lar.models.Funcionario;
import pt.lar.models.Horario;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.MotivoToma;
import pt.lar.models.Perfil;
import pt.lar.models.Registo;
import pt.lar.models.TipoRegisto;
import pt.lar.models.Utente;
import pt.lar.models.UtilizadorGestao;

/** Tomas recusadas ou não dadas, com motivo, e o tratamento no /admin das que ficaram sem registo. */
@AutoConfigureMockMvc
class TomaNaoDadaTest extends BaseIntegracaoTest {

    private static final LocalDate DIA3 = LocalDate.of(2026, 11, 3);

    @Autowired RegistoService servico;
    @Autowired PlanoService planoService;
    @Autowired TomasEmFaltaService faltas;
    @Autowired GrelhaService grelha;
    @Autowired HistoricoService historico;
    @Autowired FichaEmergenciaService emergencia;
    @Autowired MockMvc mvc;
    @Autowired org.springframework.transaction.PlatformTransactionManager transacoes;

    private Utente maria;
    private Funcionario ana;
    private UtilizadorGestao enfermeira;
    private MedicacaoPlano plano;

    @BeforeEach
    void cenario() {
        relogio.definir("2026-11-02T23:30:00");
        ana = funcionaria(1, "Ana Ferreira", "1111");
        enfermeira = utilizadores.save(new UtilizadorGestao("Enfermeira Rita", "enfermeira", "x", Perfil.ENFERMEIRO));
        maria = utente("Maria");
        plano = planoService.criar(maria.getId(), new PlanoService.Dados("Ramipril", "5 mg", Horario.MANHA, null), null);
        relogio.definir("2026-11-03T10:30:00");
    }

    private RegistoService.Resultado recusar(MotivoToma m) {
        return servico.tomaNaoDada(maria.getId(), plano.getId(), m, ana);
    }

    private RegistoService.Resultado dar() {
        return servico.toma(maria.getId(), plano.getId(), ana);
    }

    private String ultimaToma() {
        return emergencia.montar(maria.getId(), "Teste").medicacao().get(0).ultimaToma();
    }

    private String ficha() { return "/tablet/utentes/" + maria.getId(); }

    private MockHttpSession sessao() throws Exception {
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/tablet/acesso").session(s).param("numero", "1").param("pin", "1111"));
        return s;
    }

    private String html(MockHttpServletRequestBuilder pedido) throws Exception {
        return mvc.perform(pedido).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ---- registar -------------------------------------------------------------------------------

    @Test
    void recusadaDeixaDeEstarEmAtrasoEEmFaltaEGuardaMotivoEAutora() {
        assertThat(grelha.cartoes().get(0).atraso()).isTrue();
        Registo r = recusar(MotivoToma.CUSPIU).registo();
        assertThat(r.getDetalhe()).isEqualTo("RECUSOU");
        assertThat(r.getMotivo()).isEqualTo(MotivoToma.CUSPIU);
        assertThat(r.getRealizadoPor().getId()).isEqualTo(ana.getId());
        assertThat(grelha.cartoes().get(0).atraso()).isFalse();
        assertThat(faltas.doDia(DIA3, null)).isEmpty();
        assertThat(faltas.naoDadas(DIA3)).isEqualTo(1);
    }

    @Test
    void semSessaoNaoSeRegista() {
        assertThatThrownBy(() -> servico.tomaNaoDada(maria.getId(), plano.getId(), MotivoToma.NAO_QUIS, null))
                .isInstanceOf(SessaoNecessariaException.class);
        assertThat(registos.count()).isZero();
    }

    @Test
    void depoisDaMeiaNoiteContaParaAVespera() {
        relogio.definir("2026-11-04T00:10:00");
        assertThat(recusar(MotivoToma.A_DORMIR).registo().getDia()).isEqualTo(DIA3);
    }

    @Test
    void umaTomaDadaNaoPassaARecusada() {
        dar();
        var r = recusar(MotivoToma.NAO_QUIS);
        assertThat(r.novo()).isFalse();
        assertThat(r.registo().isTomaNaoDada()).isFalse();
    }

    @Test
    void seAfinalTomouODadoSubstituiEDesfazerRepoeARecusa() {
        Long recusa = recusar(MotivoToma.NAO_QUIS).registo().getId();
        relogio.avancar(Duration.ofMinutes(40));
        var dada = dar();
        assertThat(dada.novo()).isTrue();
        assertThat(registos.findById(recusa).orElseThrow().isAnulado()).isTrue();
        assertThat(faltas.naoDadas(DIA3)).isZero();
        assertThat(dar().novo()).isFalse();                         // não se dá duas vezes

        servico.desfazerNoTablet(dada.registo().getUtente().getId(), dada.registo().getId(), ana);
        assertThat(registos.findById(recusa).orElseThrow().isAnulado()).isFalse();
        assertThat(faltas.naoDadas(DIA3)).isEqualTo(1);
    }

    @Test
    void aBaseDeDadosNaoAceitaRecusaSemMotivoNemMotivoNumaTomaDada() {
        Long id = recusar(MotivoToma.NAO_QUIS).registo().getId();
        assertThatThrownBy(() -> jdbc.update("update registo set motivo = null where id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update registo set detalhe = null where id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update registo set detalhe = 'DADA', motivo = null where id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- nunca aparece como dada -----------------------------------------------------------------

    @Test
    void naFichaDeEmergenciaARecusaNuncaEAUltimaTomaDada() {
        recusar(MotivoToma.VOMITOS);
        assertThat(ultimaToma()).isEqualTo("nenhuma dada. Não dada (vómitos) em 03/11/2026 10:30");
        relogio.definir("2026-11-04T09:00:00");
        dar();
        assertThat(ultimaToma()).isEqualTo("04/11/2026 09:00");       // a recusa anterior já não interessa
        relogio.definir("2026-11-05T09:10:00");
        recusar(MotivoToma.NAO_QUIS);
        assertThat(ultimaToma()).isEqualTo("04/11/2026 09:00. Recusou (não quis) em 05/11/2026 09:10");
    }

    @Test
    void noTabletSemPinDizNaoTomadaSemMedicamentoNemMotivoNemNota() throws Exception {
        Registo r = recusar(MotivoToma.CUSPIU).registo();
        servico.nota(maria.getId(), r.getId(), "Cuspiu o Ramipril", ana);
        assertThat(html(get(ficha()))).contains("Medicação não tomada")
                .doesNotContain("Medicação dada", "Ramipril", "cuspiu");
        assertThat(html(get(ficha()).session(sessao())))
                .contains("Medicação: Ramipril 5 mg — recusou (cuspiu)", "Cuspiu o Ramipril");
        assertThat(historico.listar(DIA3, null).get(0).descricao()).isEqualTo("Recusou (cuspiu): Ramipril 5 mg");
    }

    @Test
    void aNotaDeUmaTomaPedePinMesmoComAsOcorrenciasSemExigencia() throws Exception {
        definicoesService.guardar(false, true, 2, null);
        Registo r = recusar(MotivoToma.NAO_QUIS).registo();
        String nota = ficha() + "/registos/" + r.getId() + "/nota";
        String acesso = "/tablet/acesso?utente=" + maria.getId() + "&painel=nota-" + r.getId();
        mvc.perform(get(nota)).andExpect(redirectedUrl(acesso));
        mvc.perform(post(nota).param("nota", "x")).andExpect(redirectedUrl(acesso));
        assertThat(registos.findById(r.getId()).orElseThrow().getNota()).isNull();
    }

    // ---- ecrã ------------------------------------------------------------------------------------

    @Test
    void escolherOMotivoNoTablet() throws Exception {
        String base = ficha() + "/tomas/" + plano.getId() + "/nao-tomou";
        String acesso = "/tablet/acesso?utente=" + maria.getId() + "&painel=medicacao";
        mvc.perform(get(base)).andExpect(redirectedUrl(acesso));
        mvc.perform(post(base + "/NAO_QUIS").header("HX-Request", "true")).andExpect(header().string("HX-Redirect", acesso));
        MockHttpSession s = sessao();
        assertThat(html(get(base).param("visto", visto(plano)).session(s).header("HX-Request", "true")))
                .contains("Não tomou: Ramipril 5 mg", "O utente recusou", "Não foi dada", "Falta o medicamento");
        mvc.perform(post(base + "/INVENTADO").session(s)).andExpect(status().isBadRequest());
        assertThat(registos.count()).isZero();
        assertThat(html(post(base + "/SEM_MEDICAMENTO").param("visto", visto(plano)).session(s))).contains("Não dada (falta o medicamento) às 10:30");
    }

    // ---- dois tablets ao mesmo tempo -----------------------------------------------------------------------

    /** Outro tablet acaba de gravar «Não quis» (ainda por confirmar na base de dados) quando se toca em «Dado». */
    @Test
    void dadoEmSimultaneoComNaoTomouFicaDadoESubstituiARecusa() throws Exception {
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        MockHttpSession s = sessao();
        String visto = visto(plano);
        var dado = new org.springframework.transaction.support.TransactionTemplate(transacoes).execute(e -> {
            registos.saveAndFlush(Registo.tomaNaoDada(planos.findById(plano.getId()).orElseThrow(), "Ramipril 5 mg", MotivoToma.NAO_QUIS,
                    relogio.instant(), DIA3));
            var f = pool.submit(() -> html(post("/tablet/utentes/" + maria.getId() + "/tomas/" + plano.getId()).param("visto", visto).session(s)));
            try {
                Thread.sleep(600);
            } catch (InterruptedException x) {
                throw new IllegalStateException(x);
            }
            return f;
        });
        String ecra = dado.get(10, java.util.concurrent.TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(ecra).contains("Ramipril 5 mg — dado às 10:30").doesNotContain("já estava dado");
        assertThat(registos.findAll()).hasSize(2).filteredOn(r -> !r.isAnulado()).singleElement()
                .satisfies(r -> assertThat(r.isTomaNaoDada()).isFalse())
                .satisfies(r -> assertThat(r.getSubstituiId()).isNotNull());
    }

    // ---- registadas depois pela gestão ---------------------------------------------------------------------

    @Test
    void oTabletDizQueATomaFoiRegistadaDepoisENaoQueFoiDadaAEssaHora() throws Exception {
        relogio.definir("2026-11-03T11:30:00");
        mvc.perform(tratar("DADA"));
        MockHttpSession s = sessao();
        String painel = html(get("/tablet/utentes/" + maria.getId()).param("painel", "medicacao").session(s));
        String texto = painel.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ");
        assertThat(texto).contains("Dado · prevista às 09:00", "Registado depois pela gestão", "09:00 (prevista)").doesNotContain("Dado às 09:00");
        assertThat(html(post("/tablet/utentes/" + maria.getId() + "/tomas/" + plano.getId()).param("visto", visto(plano)).session(s)))
                .contains("já estava dado (prevista às 09:00, registado depois pela gestão)");
    }

    @Test
    void aNotaEscritaNaGestaoDizQuemAEscreveu() throws Exception {
        relogio.definir("2026-11-04T08:00:00");
        mvc.perform(tratar("AUSENTE"));
        assertThat(historico.listar(DIA3, null).get(0).versoesNota()).singleElement()
                .satisfies(v -> assertThat(v.quem()).isEqualTo("Enfermeira Rita, na gestão"))
                .satisfies(v -> assertThat(v.texto()).isEqualTo("Confirmado com a Ana"));
        assertThat(html(get("/admin/historico").param("dia", "2026-11-03").with(user("enfermeira").roles("ENFERMEIRO"))))
                .contains("por Enfermeira Rita, na gestão");
    }

    // ---- tratar no /admin as que ficaram sem registo -------------------------------------------------

    private MockHttpServletRequestBuilder tratar(String resultado) {
        return post("/admin/historico/faltas").with(user("enfermeira").roles("ENFERMEIRO")).with(csrf())
                .param("utenteId", maria.getId().toString()).param("planoId", plano.getId().toString())
                .param("dia", "2026-11-03").param("resultado", resultado).param("nota", "Confirmado com a Ana");
    }

    @Test
    void aEnfermagemTrataUmaFaltaAntigaComOQueEstavaPrescritoNesseDia() throws Exception {
        relogio.definir("2026-11-05T11:00:00");
        planoService.atualizar(maria.getId(), plano.getId(), new PlanoService.Dados("Ramipril", "10 mg", Horario.MANHA, null), enfermeira);
        mvc.perform(tratar("AUSENTE")).andExpect(redirectedUrl("/admin/historico?dia=2026-11-03"));

        assertThat(faltas.doDia(DIA3, null)).isEmpty();
        var linha = historico.listar(DIA3, null).get(0);
        assertThat(linha.descricao()).isEqualTo("Não dada (ausente do lar): Ramipril 5 mg");
        assertThat(linha.hora()).isEqualTo("09:00 (prevista)");
        assertThat(linha.quem()).isEqualTo("Enfermeira Rita, na gestão, em 05/11/2026 11:00");
        assertThat(linha.nota()).isEqualTo("Confirmado com a Ana");

        mvc.perform(tratar("DADA"));                                    // já tratada: não duplica
        assertThat(registos.count()).isEqualTo(1);
    }

    @Test
    void aDadaRegistadaDepoisDizQueAHoraEAPrevista() throws Exception {
        relogio.definir("2026-11-04T08:00:00");
        mvc.perform(tratar("DADA"));
        Registo r = registos.findAll().get(0);
        assertThat(r.getTipo()).isEqualTo(TipoRegisto.TOMA);
        assertThat(r.isTomaNaoDada()).isFalse();
        assertThat(ultimaToma()).isEqualTo("03/11/2026 09:00 (hora prevista)");
    }

    @Test
    void semLoginOuComResultadoInvalidoNaoRegista() throws Exception {
        relogio.definir("2026-11-04T08:00:00");
        mvc.perform(post("/admin/historico/faltas").with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(tratar("INVENTADO")).andExpect(status().isBadRequest());
        assertThat(registos.count()).isZero();
    }

    @Test
    void aPaginaUtentesAvisaDasRecusasDeHoje() throws Exception {
        recusar(MotivoToma.NAO_QUIS);
        assertThat(html(get("/admin/utentes").with(user("enfermeira").roles("ENFERMEIRO"))))
                .contains("1 toma recusada ou não dada", "dia=2026-11-03");
    }
}

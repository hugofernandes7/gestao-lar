package pt.lar.services;

import static org.assertj.core.api.Assertions.assertThat;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import pt.lar.BaseIntegracaoTest;
import pt.lar.models.Funcionario;
import pt.lar.models.Horario;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.MomentoHidratacao;
import pt.lar.models.MotivoToma;
import pt.lar.models.NivelHidratacao;
import pt.lar.models.Perfil;
import pt.lar.models.QuantidadeRefeicao;
import pt.lar.models.Refeicao;
import pt.lar.models.Utente;
import pt.lar.models.UtilizadorGestao;

/** O que a ficha de emergência diz sobre os últimos dias: medicação que mudou, tomas que falharam, ocorrências, alimentação. */
class FichaEmergenciaCompletaTest extends BaseIntegracaoTest {

    @Autowired FichaEmergenciaService fichaEmergencia;
    @Autowired RegistoService servico;
    @Autowired PlanoService planoService;
    @Autowired VigilanciaService vigilancia;
    @Autowired PerfilService perfis;

    private Utente maria;
    private Funcionario ana;
    private UtilizadorGestao enfermeira;

    @BeforeEach
    void cenario() {
        relogio.definir("2026-09-01T08:00:00");                      // a medicação de base é antiga
        ana = funcionaria(1, "Ana Ferreira", "1111");
        enfermeira = utilizadores.save(new UtilizadorGestao("Enfermeira Rita", "enfermeira", "x", Perfil.ENFERMEIRO));
        maria = utente("Maria");
    }

    private MedicacaoPlano prescrever(String medicamento, String dose, Horario h, String obs) {
        return planoService.criar(maria.getId(), new PlanoService.Dados(medicamento, dose, h, obs), enfermeira);
    }

    private void mudar(MedicacaoPlano p, String medicamento, String dose) {
        planoService.atualizar(maria.getId(), p.getId(), new PlanoService.Dados(medicamento, dose, p.getHorario(), null), enfermeira);
    }

    private void retirar(MedicacaoPlano p) { planoService.remover(maria.getId(), p.getId(), enfermeira); }

    private void dar(MedicacaoPlano p) { servico.toma(maria.getId(), p.getId(), ana); }

    private String pdf() throws Exception {
        PdfReader r = new PdfReader(fichaEmergencia.emitir(maria.getId(), null, enfermeira, false).bytes());
        StringBuilder s = new StringBuilder();
        for (int p = 1; p <= r.getNumberOfPages(); p++) s.append(new PdfTextExtractor(r).getTextFromPage(p)).append('\n');
        return s.toString().replaceAll("\\s+", " ");
    }

    // ---- medicação que mudou ---------------------------------------------------------------------------

    @Test
    void umMedicamentoRetiradoHaPoucoApareceComAUltimaToma() throws Exception {
        var varfarina = prescrever("Varfarina", "5 mg", Horario.MANHA, "INR semanal");
        relogio.definir("2026-10-31T09:10:00");
        dar(varfarina);
        relogio.definir("2026-11-01T15:00:00");
        retirar(varfarina);
        relogio.definir("2026-11-03T10:30:00");
        assertThat(pdf()).contains("MEDICAÇÃO RETIRADA NOS ÚLTIMOS 30 DIAS",
                "Varfarina 5 mg (Manhã) — retirado em 01/11/2026. Última toma: 31/10/2026 09:10. Obs.: INR semanal");
        relogio.definir("2026-12-05T10:30:00");
        assertThat(pdf()).as("mais de 30 dias").doesNotContain("Varfarina");
    }

    @Test
    void aMedicacaoDeHojeDizOQueMudouEDesdeQuando() throws Exception {
        var ramipril = prescrever("Ramipril", "5 mg", Horario.MANHA, null);
        prescrever("Atorvastatina", "20 mg", Horario.DEITAR, null);
        relogio.definir("2026-10-28T11:00:00");
        mudar(ramipril, "Ramipril", "10 mg");
        prescrever("Apixabano", "2,5 mg", Horario.MANHA, null);
        relogio.definir("2026-11-03T10:30:00");
        assertThat(pdf()).contains("Alterado em 28/10/2026; antes: 5 mg (Manhã).", "No plano do lar desde 28/10/2026.")
                .doesNotContain("01/09/2026");
    }

    @Test
    void tirarUmaDeDuasTomasEUmaAlteracaoENaoUmaRetirada() throws Exception {
        var manha = prescrever("Paracetamol", "1 g", Horario.MANHA, null);
        prescrever("Paracetamol", "1 g", Horario.DEITAR, null);
        relogio.definir("2026-11-01T15:00:00");
        retirar(manha);
        assertThat(pdf()).contains("Alterado em 01/11/2026; antes: 1 g (Manhã, Deitar).")
                .doesNotContain("retirado em");
        assertThat(fichaEmergencia.montar(maria.getId(), "T").medicacaoRetirada()).isEmpty();
    }

    @Test
    void umAntibioticoQueComecouEAcabouNestesDiasTambemConta() throws Exception {
        relogio.definir("2026-10-20T08:00:00");
        var antibiotico = prescrever("Amoxicilina", "500 mg", Horario.MANHA, null);
        relogio.definir("2026-10-27T09:00:00");
        dar(antibiotico);
        relogio.definir("2026-10-27T18:00:00");
        retirar(antibiotico);
        assertThat(pdf()).contains("Amoxicilina 500 mg (Manhã) — retirado em 27/10/2026. Última toma: 27/10/2026 09:00");
        relogio.definir("2026-10-29T18:00:00");
        prescrever("Amoxicilina", "500 mg", Horario.MANHA, null);
        assertThat(pdf()).contains("Retirado em 27/10/2026. Retomado em 29/10/2026.").doesNotContain("retirado em");
    }

    @Test
    void umEnganoCorrigidoNoProprioDiaSoContaSeChegouASerDado() throws Exception {
        relogio.definir("2026-11-03T08:00:00");
        var engano = prescrever("Digoxina", "0,25 mg", Horario.MANHA, null);
        retirar(engano);
        assertThat(pdf()).doesNotContain("Digoxina");
        var dada = prescrever("Bisoprolol", "5 mg", Horario.MANHA, null);
        relogio.definir("2026-11-03T09:05:00");
        dar(dada);
        mudar(dada, "Carvedilol", "6,25 mg");                          // já tinha sido dado: nasce outra linha
        assertThat(pdf()).contains("Bisoprolol 5 mg (Manhã) — retirado em 03/11/2026. Última toma: 03/11/2026 09:05", "Carvedilol");
    }

    @Test
    void umaAlergiaNasObservacoesDeUmMedicamentoRetiradoVaiParaACaixaVermelha() throws Exception {
        perfis.guardar(maria.getId(), PerfilService.Dados.padrao(), enfermeira);
        var amoxicilina = prescrever("Amoxicilina", "500 mg", Horario.MANHA, "ALERGIA: fez urticária");
        relogio.definir("2026-11-01T15:00:00");
        retirar(amoxicilina);
        assertThat(pdf()).contains("ALERGIAS: Por confirmar, nas observações da medicação: «ALERGIA: fez urticária»")
                .doesNotContain("Nenhuma alergia registada");
    }

    // ---- tomas que falharam ----------------------------------------------------------------------------

    @Test
    void asTomasRecusadasNaoDadasESemRegistoDosUltimosDiasAparecemTodas() throws Exception {
        var varfarina = prescrever("Varfarina", "5 mg", Horario.MANHA, null);
        for (int dia = 24; dia <= 30; dia++) {
            relogio.definir("2026-10-" + dia + "T09:00:00");
            dar(varfarina);
        }
        relogio.definir("2026-11-01T09:10:00");
        var recusa = servico.tomaNaoDada(maria.getId(), varfarina.getId(), MotivoToma.VOMITOS, ana).registo();
        servico.nota(maria.getId(), recusa.getId(), "Vomitou com sangue", ana);
        relogio.definir("2026-11-02T09:10:00");
        servico.tomaNaoDada(maria.getId(), varfarina.getId(), MotivoToma.NAO_QUIS, ana);
        relogio.definir("2026-11-03T08:30:00");                       // a de hoje ainda não é
        assertThat(pdf()).contains("TOMAS QUE FALHARAM NOS ÚLTIMOS 7 DIAS Varfarina 5 mg — Não dada (vómitos) em 01/11/2026 09:10: "
                + "«Vomitou com sangue». Recusou (não quis) em 02/11/2026 09:10. Sem registo às 09:00: 31/10", "pode não ter sido dada");
        relogio.definir("2026-11-03T10:30:00");
        assertThat(pdf()).contains("Sem registo às 09:00: 31/10, 03/11");
    }

    @Test
    void osDiasSeguidosEscrevemSeComoUmIntervalo() {
        var d = java.time.LocalDate.of(2026, 10, 30);
        assertThat(MedicacaoRecenteService.dias(java.util.List.of(d, d.plusDays(1), d.plusDays(2), d.plusDays(3), d.plusDays(6))))
                .isEqualTo("30/10 a 02/11, 05/11");
        assertThat(MedicacaoRecenteService.dias(java.util.List.of(d, d.plusDays(1), d.plusDays(3)))).isEqualTo("30/10, 31/10, 02/11");
    }

    @Test
    void semFalhasDizQueNaoHouve() throws Exception {
        relogio.definir("2026-11-03T08:00:00");
        prescrever("Varfarina", "5 mg", Horario.MANHA, null);
        assertThat(pdf()).contains("Nenhuma recusada, não dada ou sem registo.");
    }

    // ---- ocorrências -----------------------------------------------------------------------------------

    @Test
    void asVigilanciasAposUmaQuedaAparecemComAsRespostasEAPorFazerTambem() throws Exception {
        relogio.definir("2026-11-03T08:00:00");
        var queda = servico.queda(maria.getId(), true, ana).registo();
        relogio.definir("2026-11-03T09:00:00");
        vigilancia.registar(maria.getId(), vigilancia.proxima(maria.getId()).orElseThrow().verificacaoId(),
                new VigilanciaService.Respostas(false, "FORTE", "SIM"), ana);
        relogio.definir("2026-11-03T12:31:00");
        String t = pdf();
        assertThat(t).contains("03/11/2026 12:00 Vigilância 2 de 4 após queda — prevista e POR FAZER",
                "03/11/2026 09:00 Vigilância 1 de 4 após queda — consciente e orientado: NÃO · dor forte · move-se como habitual",
                "03/11/2026 08:00 Queda — com lesão");
        assertThat(t.indexOf("Vigilância 1 de 4")).isLessThan(t.indexOf("Queda — com lesão"));
        servico.anularNoAdmin(queda.getId(), enfermeira);
        assertThat(pdf()).as("a queda anulada leva as vigilâncias").contains("Nenhuma registada.").doesNotContain("Vigilância 1 de 4");
    }

    @Test
    void asQuedasDeHaSemanasContamEAsDoresNao() throws Exception {
        relogio.definir("2026-10-15T10:00:00");
        servico.queda(maria.getId(), false, ana);
        servico.dor(maria.getId(), "PEITO", ana);
        for (var h : new String[] {"11:00", "14:00"}) {
            relogio.definir("2026-10-15T" + h + ":00");
            vigilancia.registar(maria.getId(), vigilancia.proxima(maria.getId()).orElseThrow().verificacaoId(),
                    new VigilanciaService.Respostas(true, h.equals("11:00") ? "SEM_DOR" : "MODERADA", "SIM"), ana);
        }
        relogio.definir("2026-11-03T10:30:00");
        assertThat(pdf()).contains("15/10/2026 10:00 Queda — sem lesão", "Vigilância 2 de 4 após queda — consciente e orientado: sim · dor moderada")
                .doesNotContain("Dor / mal-estar", "Vigilância 1 de 4");
        relogio.definir("2026-11-20T10:30:00");
        assertThat(pdf()).doesNotContain("Queda — sem lesão");
    }

    // ---- alimentação e peso ----------------------------------------------------------------------------

    @Test
    void dizAUltimaRefeicaoQueComeuEOsLiquidos() throws Exception {
        relogio.definir("2026-11-02T20:00:00");
        servico.refeicao(maria.getId(), Refeicao.JANTAR, QuantidadeRefeicao.METADE, false, null);
        servico.hidratacao(maria.getId(), MomentoHidratacao.NOITE, NivelHidratacao.POUCO, false, null);
        relogio.definir("2026-11-03T08:40:00");
        servico.refeicao(maria.getId(), Refeicao.PEQUENO_ALMOCO, QuantidadeRefeicao.RECUSOU, false, null);
        assertThat(pdf()).contains("ALIMENTAÇÃO E LÍQUIDOS", "Jantar: Metade (registada em 02/11/2026 20:00)",
                "02/11 — Jantar: Metade 03/11 — Pequeno-almoço: Recusou", "02/11 — Noite: Pouco 03/11 — nada registado");
    }

    @Test
    void semRefeicoesRegistadasDizQueNaoEstaRegistado() throws Exception {
        var f = fichaEmergencia.montar(maria.getId(), "T");
        assertThat(f.alimentacao().get(0).valor()).isNull();
        assertThat(pdf()).containsPattern("Última refeição que comeu ?Não registado");
    }

    @Test
    void oPesoDizAVariacaoEAvisaDaPerda() throws Exception {
        relogio.definir("2026-10-20T10:00:00");
        servico.peso(maria.getId(), new BigDecimal("60.0"), ana);
        relogio.definir("2026-11-03T10:00:00");
        servico.peso(maria.getId(), new BigDecimal("55.0"), ana);
        assertThat(pdf()).contains("55,0 kg (em 03/11/2026 10:00). Variação: −5,0 kg desde 20/10. PERDA DE PESO superior a 5 % em 30 dias");
    }

    // ---- o desenho ---------------------------------------------------------------------------------------

    @Test
    void oTituloDeUmaSeccaoNuncaFicaSozinhoNoFundoDaPagina() throws Exception {
        relogio.definir("2026-11-03T08:00:00");
        servico.peso(maria.getId(), new BigDecimal("55.0"), ana);
        for (int n = 1; n <= 24; n++) {                              // o peso vai descendo até passar para a página 2
            relogio.definir("2026-11-03T08:" + (n + 10) + ":00");
            servico.dor(maria.getId(), "PEITO", ana);
            PdfReader r = new PdfReader(fichaEmergencia.emitir(maria.getId(), null, enfermeira, false).bytes());
            for (int p = 1; p <= r.getNumberOfPages(); p++) {
                String t = new PdfTextExtractor(r).getTextFromPage(p);
                assertThat(t.contains("PESO")).as(n + " dores, página " + p).isEqualTo(t.contains("55,0 kg"));
            }
        }
    }

    @Test
    void comMuitaInformacaoNadaSePerde() throws Exception {
        String obs = "Vigiar tensão arterial antes de dar e não dar se a sistólica for inferior a 100. ".repeat(3).strip();
        for (int i = 1; i <= 14; i++) prescrever("Medicamento" + i, i + " mg", Horario.values()[i % Horario.values().length], obs);
        var retirado = prescrever("Varfarina", "5 mg", Horario.MANHA, null);
        relogio.definir("2026-10-29T09:00:00");
        dar(retirado);
        retirar(retirado);
        servico.queda(maria.getId(), true, ana);
        for (int d = 1; d <= 6; d++) {
            relogio.definir("2026-11-0" + d + "T11:0" + d + ":00");
            var dor = servico.dor(maria.getId(), "PEITO", ana).registo();
            servico.nota(maria.getId(), dor.getId(), "Dor número " + d + " ao levantar da cama, passou com repouso", ana);
        }
        String t = pdf();
        for (int i = 1; i <= 14; i++) assertThat(t).contains("Medicamento" + i + " " + i + " mg");
        for (int d = 1; d <= 6; d++) assertThat(t).contains("Dor número " + d);
        assertThat(t).contains("Varfarina 5 mg (Manhã) — retirado em 29/10/2026", "página 2");
    }
}

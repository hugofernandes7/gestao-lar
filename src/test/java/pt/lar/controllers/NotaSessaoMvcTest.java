package pt.lar.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import pt.lar.BaseIntegracaoTest;
import pt.lar.models.Funcionario;
import pt.lar.models.Registo;
import pt.lar.models.Utente;
import pt.lar.services.HistoricoService;
import pt.lar.services.RegistoService;

/** Notas de quedas e dores: pedem PIN, guardam quem as escreveu e não se perdem se a sessão acabar a meio. */
@AutoConfigureMockMvc
class NotaSessaoMvcTest extends BaseIntegracaoTest {

    @Autowired MockMvc mvc;
    @Autowired RegistoService servico;
    @Autowired HistoricoService historico;

    private Registo queda;
    private String nota;
    private String acesso;

    @BeforeEach
    void cenario() {
        Funcionario ana = funcionaria(1, "Ana Ferreira", "1111");
        funcionaria(2, "Beatriz Costa", "2222");
        Utente maria = utente("Maria");
        queda = servico.queda(maria.getId(), true, ana).registo();
        servico.nota(maria.getId(), queda.getId(), "original", ana);
        nota = "/tablet/utentes/" + maria.getId() + "/registos/" + queda.getId() + "/nota";
        acesso = "/tablet/acesso?utente=" + maria.getId() + "&painel=nota-" + queda.getId();
    }

    private void entrar(MockHttpSession s, int numero, String pin) throws Exception {
        String pagina = mvc.perform(post("/tablet/acesso").session(s).param("numero", "" + numero).param("pin", pin)
                .param("utente", queda.getUtente().getId().toString()).param("painel", "nota-" + queda.getId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(pagina).contains("href=\"" + nota + "\"");        // depois do PIN volta à nota
    }

    private String guardada() {
        return registos.findById(queda.getId()).orElseThrow().getNota();
    }

    private String abrir(MockHttpSession s) throws Exception {
        return mvc.perform(get(nota).session(s)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void semSessaoNaoSeAbreNemSeAlteraNemSeApaga() throws Exception {
        mvc.perform(get(nota).header("HX-Request", "true")).andExpect(header().string("HX-Redirect", acesso));
        mvc.perform(get(nota)).andExpect(redirectedUrl(acesso));
        for (String texto : new String[] {"mexida", ""}) {
            mvc.perform(post(nota).param("nota", texto).header("HX-Request", "true"))
                    .andExpect(header().string("HX-Redirect", acesso));
            assertThat(guardada()).isEqualTo("original");
        }
    }

    @Test
    void cadaVersaoGuardaQuemAEscreveuEApareceNoHistorico() throws Exception {
        MockHttpSession s = new MockHttpSession();
        entrar(s, 2, "2222");
        mvc.perform(post(nota).session(s).param("nota", "corrigida").header("HX-Request", "true")).andExpect(status().isOk());
        assertThat(guardada()).isEqualTo("corrigida");
        assertThat(historico.listar(queda.getDia(), null).get(0).versoesNota())
                .extracting(HistoricoService.VersaoNota::quem)
                .containsExactly("Ana Ferreira (nº 1)", "Beatriz Costa (nº 2)");
    }

    @Test
    void seASessaoAcabaAEscreverOTextoVoltaDepoisDoPin() throws Exception {
        MockHttpSession s = new MockHttpSession();
        entrar(s, 1, "1111");
        relogio.avancar(Duration.ofMinutes(3));
        mvc.perform(post(nota).session(s).param("nota", "texto comprido").header("HX-Request", "true"))
                .andExpect(header().string("HX-Redirect", acesso));
        assertThat(guardada()).isEqualTo("original");

        entrar(s, 1, "1111");
        assertThat(abrir(s)).contains("<html", "texto comprido", "ainda não está guardada");
        assertThat(abrir(s)).contains("original").doesNotContain("texto comprido");      // o rascunho só serve uma vez
    }

    @Test
    void comAExigenciaDesligadaNasDefinicoesANotaNaoPedePin() throws Exception {
        definicoesService.guardar(false, true, 2, null);
        mvc.perform(post(nota).param("nota", "sem pin").header("HX-Request", "true")).andExpect(status().isOk());
        assertThat(guardada()).isEqualTo("sem pin");
    }

    @Test
    void oRascunhoSoVoltaAQuemOEscreveu() throws Exception {
        MockHttpSession s = new MockHttpSession();
        entrar(s, 1, "1111");
        relogio.avancar(Duration.ofMinutes(3));
        mvc.perform(post(nota).session(s).param("nota", "texto da Ana").header("HX-Request", "true"));

        entrar(s, 2, "2222");
        assertThat(abrir(s)).contains("original").doesNotContain("texto da Ana");
        mvc.perform(post(nota).session(s).param("nota", "texto da Beatriz").header("HX-Request", "true")).andExpect(status().isOk());

        entrar(s, 1, "1111");
        assertThat(abrir(s)).as("não se perde, mas também não substitui a nota da outra")
                .contains("Entretanto outra pessoa mudou esta nota", "«<span>texto da Ana</span>»").containsPattern("(?s)<textarea[^>]*>texto da Beatriz<");
    }
}

package pt.lar.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pt.lar.BaseIntegracaoTest;
import pt.lar.models.Perfil;
import pt.lar.models.UtilizadorGestao;
import pt.lar.services.DemoDataService;

/** Só fica validado o texto que a enfermagem leu: nem o que mudou entretanto, nem o que «Repor» encontra editado. */
@AutoConfigureMockMvc
class ProtocoloAlteradoTest extends BaseIntegracaoTest {

    @Autowired MockMvc mvc;
    @Autowired DemoDataService demo;
    @Autowired PlatformTransactionManager transacoes;

    private UtilizadorGestao enfermeira;
    private UtilizadorGestao gerontologo;

    @BeforeEach
    void cenario() {
        enfermeira = utilizadores.save(new UtilizadorGestao("Enfermeira Ana", "enfermeira", "x", Perfil.ENFERMEIRO));
        gerontologo = utilizadores.save(new UtilizadorGestao("Gerontólogo Rui", "gerontologo", "x", Perfil.GERONTOLOGO));
        jdbc.update("update condicao_protocolo set validado_em = null, validado_por = null");
    }

    /** O que o botão «Validar» da página aberta agora vai enviar. */
    private String abrir(String codigo) throws Exception {
        String html = mvc.perform(get("/admin/protocolos/" + codigo).with(user("enfermeira").roles("ENFERMEIRO")))
                .andReturn().getResponse().getContentAsString();
        Matcher m = Pattern.compile("name=\"lido\" value=\"([^\"]*)\"").matcher(html);
        return m.find() ? m.group(1) : "";
    }

    private Object validar(String codigo, String lido, String atributo) throws Exception {
        return mvc.perform(post("/admin/protocolos/" + codigo + "/validar").param("lido", lido)
                .with(user("enfermeira").roles("ENFERMEIRO")).with(csrf())).andReturn().getFlashMap().get(atributo);
    }

    private boolean validado(String codigo) { return saudeService.protocolo(codigo).isValidado(); }

    // ---- Validar -----------------------------------------------------------------------------------------------

    @Test
    void naoValidaUmTextoQueMudouDepoisDeAPaginaAbrir() throws Exception {
        String lido = abrir("EPILEPSIA");
        saudeService.editarProtocolo("EPILEPSIA", "Epilepsia", "Segurar a pessoa com força", null, gerontologo);

        assertThat((String) validar("EPILEPSIA", lido, "erro")).contains("mudou depois de abrir").contains("Gerontólogo Rui");
        assertThat(validado("EPILEPSIA")).isFalse();

        assertThat(validar("EPILEPSIA", abrir("EPILEPSIA"), "sucesso")).isNotNull();       // lido o novo, já valida
        assertThat(validado("EPILEPSIA")).isTrue();
    }

    @Test
    void oNomeEOAvisoTambemContam() throws Exception {
        String texto = saudeService.protocolo("EPILEPSIA").getProtocolo();
        String lido = abrir("EPILEPSIA");
        saudeService.editarProtocolo("EPILEPSIA", "Epilepsia", texto, "Segurar", gerontologo);
        validar("EPILEPSIA", lido, "erro");
        assertThat(validado("EPILEPSIA")).isFalse();
    }

    @Test
    void desativarNaoMudaOTextoELogoNaoImpedeValidar() throws Exception {
        String lido = abrir("EPILEPSIA");
        relogio.avancar(java.time.Duration.ofMinutes(5));
        saudeService.definirCondicaoAtiva("EPILEPSIA", false, gerontologo);
        assertThat(validar("EPILEPSIA", lido, "sucesso")).isNotNull();
    }

    @Test
    void semSaberOQueFoiLidoNaoValida() throws Exception {
        assertThat(validar("EPILEPSIA", "", "erro")).isNotNull();
        assertThat(validado("EPILEPSIA")).isFalse();
    }

    @Test
    void validarEnquantoOutraPessoaGravaNaoRepoeOTextoAntigo() throws Exception {
        String lido = abrir("EPILEPSIA");
        CompletableFuture<Object> validacao = new TransactionTemplate(transacoes).execute(t -> {
            saudeService.editarProtocolo("EPILEPSIA", "Epilepsia", "Texto novo", null, gerontologo);
            t.flush();
            CompletableFuture<Object> r = CompletableFuture.supplyAsync(() -> {
                try {
                    return validar("EPILEPSIA", lido, "erro");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            dormir(700);                                       // a validação chega antes de a edição terminar
            return r;
        });
        assertThat((String) validacao.join()).contains("mudou depois de abrir");

        assertThat(saudeService.protocolo("EPILEPSIA").getProtocolo()).isEqualTo("Texto novo");
        assertThat(validado("EPILEPSIA")).isFalse();
    }

    private static void dormir(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- Repor dados de demonstração ---------------------------------------------------------------------------

    @Test
    void reporNaoValidaEmNomeDaEnfermeiraUmTextoEditado() {
        saudeService.editarProtocolo("ANTICOAGULADO", "Anticoagulado", "[DEMO] Texto mudado no lar", null, gerontologo);

        demo.repor();

        assertThat(validado("ANTICOAGULADO")).isFalse();
        assertThat(saudeService.protocolo("ANTICOAGULADO").getProtocolo()).isEqualTo("[DEMO] Texto mudado no lar");
        assertThat(validado("DEMENCIA")).as("os textos de origem continuam a servir a demonstração").isTrue();
        assertThat(validado("DIABETES_INSULINA")).isTrue();
    }

    @Test
    void reporNaoTiraAValidacaoDeUmTextoEscritoNoLar() throws Exception {
        saudeService.editarProtocolo("EPILEPSIA", "Epilepsia", "Protocolo do lar", null, gerontologo);
        validar("EPILEPSIA", abrir("EPILEPSIA"), "sucesso");
        saudeService.editarProtocolo("DEMENCIA", "Demência", "Protocolo do lar", null, gerontologo);
        validar("DEMENCIA", abrir("DEMENCIA"), "sucesso");
        relogio.avancar(java.time.Duration.ofHours(2));

        demo.repor();

        assertThat(validado("EPILEPSIA")).isTrue();
        assertThat(saudeService.protocolo("DEMENCIA").getValidadoEm())
                .as("não é revalidado com outra data").isEqualTo(relogio.instant().minus(java.time.Duration.ofHours(2)));
    }

    @Test
    void osTextosDeOrigemSaoOsDasMigracoes() {
        // se uma migração mudar um texto [DEMO], a impressão em DemoDataService tem de mudar com ela
        jdbc.update("update condicao_protocolo set validado_em = now()");
        demo.repor();
        assertThat(jdbc.queryForList("select codigo from condicao_protocolo where validado_em is not null order by codigo", String.class))
                .containsExactly("ANTICOAGULADO", "DEMENCIA", "DIABETES_INSULINA");
    }
}

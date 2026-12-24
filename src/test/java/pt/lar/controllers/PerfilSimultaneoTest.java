package pt.lar.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.HtmlUtils;
import pt.lar.BaseIntegracaoTest;
import pt.lar.models.Perfil;
import pt.lar.models.TexturaAlimentar;
import pt.lar.models.Utente;
import pt.lar.models.UtilizadorGestao;
import pt.lar.services.PerfilService;

/** Duas pessoas com o mesmo perfil aberto: nenhuma apaga em silêncio o que a outra gravou, sobretudo as alergias. */
@AutoConfigureMockMvc
class PerfilSimultaneoTest extends BaseIntegracaoTest {

    @Autowired MockMvc mvc;
    @Autowired PerfilService perfis;

    private Utente maria;

    @BeforeEach
    void cenario() {
        utilizadores.save(new UtilizadorGestao("Enfermeira Ana", "enfermeira", "x", Perfil.ENFERMEIRO));
        utilizadores.save(new UtilizadorGestao("Gerontólogo Rui", "gerontologo", "x", Perfil.GERONTOLOGO));
        maria = utente("Maria");
    }

    /** Os campos tal como o formulário os traz (é isto que o browser volta a enviar). */
    private Map<String, String> abrir(String quem) throws Exception {
        return campos(mvc.perform(get(url()).with(user(quem).roles("ENFERMEIRO"))).andReturn().getResponse().getContentAsString());
    }

    private static Map<String, String> campos(String html) {
        Map<String, String> r = new HashMap<>();
        for (String nome : new String[] {"versao", "alergias", "dieta", "avisos", "tratamento"}) {
            Matcher tag = Pattern.compile("<input[^>]*name=\"" + nome + "\"[^>]*>").matcher(html);
            if (!tag.find()) continue;
            Matcher valor = Pattern.compile(" value=\"([^\"]*)\"").matcher(tag.group());
            r.put(nome, valor.find() ? HtmlUtils.htmlUnescape(valor.group(1)) : "");
        }
        for (String nome : new String[] {"mobilidade", "transferencia", "riscoQueda", "textura"}) {
            Matcher s = Pattern.compile("name=\"" + nome + "\".*?</select>", Pattern.DOTALL).matcher(html);
            assertThat(s.find()).isTrue();
            Matcher o = Pattern.compile("<option value=\"([^\"]*)\"[^>]*selected").matcher(s.group());
            r.put(nome, o.find() ? o.group(1) : "");
        }
        Matcher g = Pattern.compile("<textarea name=\"gostos\"[^>]*>(.*?)</textarea>", Pattern.DOTALL).matcher(html);
        assertThat(g.find()).isTrue();
        r.put("gostos", HtmlUtils.htmlUnescape(g.group(1)));
        return r;
    }

    private String url() { return "/admin/utentes/" + maria.getId() + "/perfil"; }

    private MockHttpServletResponse guardar(String quem, Map<String, String> campos) throws Exception {
        var pedido = post(url()).with(user(quem).roles("ENFERMEIRO")).with(csrf());
        campos.forEach(pedido::param);
        return mvc.perform(pedido).andReturn().getResponse();
    }

    private String alergias() { return perfis.obter(maria.getId()).orElseThrow().getAlergias(); }

    @Test
    void quemGuardaDepoisNaoApagaAAlergiaQueAOutraPessoaAcabouDeEscrever() throws Exception {
        guardar("enfermeira", abrir("enfermeira"));
        Map<String, String> ana = abrir("enfermeira");
        Map<String, String> rui = abrir("gerontologo");

        ana.put("alergias", "Penicilina");
        assertThat(guardar("enfermeira", ana).getStatus()).isEqualTo(302);
        rui.put("gostos", "Gosta de fado");
        MockHttpServletResponse resposta = guardar("gerontologo", rui);

        assertThat(alergias()).isEqualTo("Penicilina");
        // nada se gravou: o formulário volta com o que os dois escreveram e diz o que mudou e quem mudou
        assertThat(resposta.getStatus()).isEqualTo(200);
        String html = HtmlUtils.htmlUnescape(resposta.getContentAsString());
        assertThat(html).contains("Ainda não foi guardado").contains("Enfermeira Ana").contains("Alergias: — → «Penicilina»");
        Map<String, String> juntos = campos(resposta.getContentAsString());
        assertThat(juntos).containsEntry("alergias", "Penicilina").containsEntry("gostos", "Gosta de fado");

        assertThat(guardar("gerontologo", juntos).getStatus()).isEqualTo(302);
        assertThat(alergias()).isEqualTo("Penicilina");
        assertThat(perfis.obter(maria.getId()).orElseThrow().getGostos()).isEqualTo("Gosta de fado");
    }

    @Test
    void doisAPreencherOPerfilPelaPrimeiraVezTambemNaoSeApagam() throws Exception {
        Map<String, String> ana = abrir("enfermeira");
        Map<String, String> rui = abrir("gerontologo");
        ana.put("alergias", "Penicilina");
        guardar("enfermeira", ana);
        rui.put("tratamento", "D. Maria");
        String html = guardar("gerontologo", rui).getContentAsString();

        assertThat(alergias()).isEqualTo("Penicilina");
        assertThat(campos(html)).containsEntry("alergias", "Penicilina").containsEntry("tratamento", "D. Maria");
    }

    @Test
    void seOsDoisMudaramAsAlergiasFicamTodasNoFormularioParaConfirmar() throws Exception {
        Map<String, String> inicial = abrir("enfermeira");
        inicial.put("alergias", "Marisco");
        guardar("enfermeira", inicial);
        Map<String, String> ana = abrir("enfermeira");
        Map<String, String> rui = abrir("gerontologo");

        ana.put("alergias", "Marisco, penicilina");
        guardar("enfermeira", ana);
        rui.put("alergias", "Marisco; látex (contacto, mãos)");
        String html = guardar("gerontologo", rui).getContentAsString();

        assertThat(alergias()).isEqualTo("Marisco, penicilina");
        assertThat(campos(html)).containsEntry("alergias", "Marisco, penicilina, látex (contacto, mãos)");
        assertThat(HtmlUtils.htmlUnescape(html)).contains("mudado pelos dois").contains("«Marisco; látex (contacto, mãos)»");
    }

    @Test
    void quemEsvaziaOCampoNaoApagaAAlergiaAcrescentadaEntretanto() throws Exception {
        Map<String, String> inicial = abrir("enfermeira");
        inicial.put("alergias", "Marisco");
        guardar("enfermeira", inicial);
        Map<String, String> ana = abrir("enfermeira");
        Map<String, String> rui = abrir("gerontologo");
        ana.put("alergias", "Marisco, penicilina");
        guardar("enfermeira", ana);
        rui.put("alergias", "");

        assertThat(campos(guardar("gerontologo", rui).getContentAsString())).containsEntry("alergias", "Marisco, penicilina");
        assertThat(alergias()).isEqualTo("Marisco, penicilina");
    }

    @Test
    void noutroCampoMudadoPelosDoisFicaOMeuEOAvisoDizOValorDaOutraPessoa() throws Exception {
        guardar("enfermeira", abrir("enfermeira"));
        Map<String, String> ana = abrir("enfermeira");
        Map<String, String> rui = abrir("gerontologo");
        ana.put("textura", "PASTOSA");
        guardar("enfermeira", ana);
        rui.put("textura", "MOLE");
        String html = guardar("gerontologo", rui).getContentAsString();

        assertThat(perfis.obter(maria.getId()).orElseThrow().getTextura()).isEqualTo(TexturaAlimentar.PASTOSA);
        assertThat(campos(html)).containsEntry("textura", "MOLE");
        assertThat(HtmlUtils.htmlUnescape(html)).contains("mudado pelos dois")
                .contains(TexturaAlimentar.PASTOSA.getEtiqueta()).contains(TexturaAlimentar.MOLE.getEtiqueta());
    }

    @Test
    void umErroDeValidacaoNaoFazPassarPorLidaAVersaoNova() throws Exception {
        guardar("enfermeira", abrir("enfermeira"));
        Map<String, String> ana = abrir("enfermeira");
        Map<String, String> rui = abrir("gerontologo");
        ana.put("alergias", "Penicilina");
        guardar("enfermeira", ana);
        rui.put("dieta", "x".repeat(121));
        Map<String, String> outraVez = campos(guardar("gerontologo", rui).getContentAsString());
        outraVez.put("dieta", "Sem sal");
        guardar("gerontologo", outraVez);

        assertThat(alergias()).isEqualTo("Penicilina");
    }

    @Test
    void formularioAntigoSemVersaoNaoGravaPorCima() throws Exception {
        Map<String, String> antigo = abrir("gerontologo");
        antigo.remove("versao");
        Map<String, String> ana = abrir("enfermeira");
        ana.put("alergias", "Penicilina");
        guardar("enfermeira", ana);
        antigo.put("gostos", "Fado");
        guardar("gerontologo", antigo);

        assertThat(alergias()).isEqualTo("Penicilina");
    }

    @Test
    void toqueDuploEmGuardarNaoDaAviso() throws Exception {
        Map<String, String> ana = abrir("enfermeira");
        ana.put("alergias", "Penicilina");
        ana.put("gostos", "Fado\r\nJardim");
        assertThat(guardar("enfermeira", ana).getStatus()).isEqualTo(302);
        assertThat(guardar("enfermeira", ana).getStatus()).isEqualTo(302);
    }

    @Test
    void doisPedidosNoMesmoInstanteNaoSePerdem() throws Exception {
        for (int volta = 0; volta < 10; volta++) {
            maria = utente("Maria " + volta);
            Map<String, String> ana = abrir("enfermeira");
            Map<String, String> rui = abrir("gerontologo");
            ana.put("alergias", "Penicilina");
            rui.put("alergias", "Marisco");
            CyclicBarrier partida = new CyclicBarrier(2);
            Callable<Integer> a = () -> { partida.await(); return guardar("enfermeira", ana).getStatus(); };
            Callable<Integer> b = () -> { partida.await(); return guardar("gerontologo", rui).getStatus(); };
            try (var executor = Executors.newFixedThreadPool(2)) {
                var fa = executor.submit(a);
                var fb = executor.submit(b);
                assertThat(java.util.List.of(fa.get(), fb.get())).as("um grava, o outro é avisado").containsExactlyInAnyOrder(302, 200);
            }
        }
    }

    @Test
    void utenteQueNaoExisteDa404() throws Exception {
        Map<String, String> campos = abrir("enfermeira");
        maria = new Utente("Ninguém", "9") {
            @Override public Long getId() { return 999_999L; }
        };
        assertThat(guardar("enfermeira", campos).getStatus()).isEqualTo(404);
    }
}

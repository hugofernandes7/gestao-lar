package pt.lar.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import pt.lar.BaseIntegracaoTest;
import pt.lar.models.Funcionario;
import pt.lar.models.Horario;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.Registo;
import pt.lar.models.Utente;
import pt.lar.services.RegistoService;
import pt.lar.services.UtenteAdminService;
import pt.lar.services.VigilanciaService;

/** No tablet só se mexe no utente que está no ecrã, e só se ele estiver ativo: se o ecrã diz que falhou, nada ficou gravado. */
@AutoConfigureMockMvc
class UtenteCertoMvcTest extends BaseIntegracaoTest {

    @Autowired MockMvc mvc;
    @Autowired RegistoService servico;
    @Autowired UtenteAdminService utentesAdmin;
    @Autowired VigilanciaService vigilancia;

    private Utente maria;
    private Funcionario ana;
    private MockHttpSession s;

    @BeforeEach
    void cenario() throws Exception {
        ana = funcionaria(1, "Ana Ferreira", "1111");
        maria = utente("Maria");
        s = new MockHttpSession();
        mvc.perform(post("/tablet/acesso").param("numero", "1").param("pin", "1111").session(s)).andExpect(status().isOk());
    }

    private ResultActions enviar(Utente u, String caminho, String... parametros) throws Exception {
        var p = post("/tablet/utentes/" + u.getId() + caminho).session(s).header("HX-Request", "true");
        for (int i = 0; i < parametros.length; i += 2) p.param(parametros[i], parametros[i + 1]);
        return mvc.perform(p);
    }

    @Test
    void aTomaDeUmUtenteDesativadoNaoFicaGravada() throws Exception {
        MedicacaoPlano p = plano(maria, "Ramipril", Horario.MANHA);
        String visto = visto(p);
        utentesAdmin.definirAtivo(maria.getId(), false);
        enviar(maria, "/tomas/" + p.getId(), "visto", visto).andExpect(status().isNotFound());
        enviar(maria, "/tomas/" + p.getId() + "/nao-tomou/NAO_QUIS", "visto", visto).andExpect(status().isNotFound());
        assertThat(registos.count()).isZero();
    }

    @Test
    void nemAVigilanciaNemANotaNemODesfazer() throws Exception {
        Registo queda = servico.queda(maria.getId(), true, ana).registo();
        var pontos = vigilanciaVerificacoes.daQueda(queda.getId());
        vigilancia.registar(maria.getId(), pontos.get(0).getId(), new VigilanciaService.Respostas(false, "FORTE", "SIM"), ana);
        utentesAdmin.definirAtivo(maria.getId(), false);

        enviar(maria, "/vigilancia/" + pontos.get(1).getId(), "consciente", "sim", "dor", "SEM_DOR", "move", "SIM").andExpect(status().isNotFound());
        enviar(maria, "/vigilancia/" + pontos.get(0).getId() + "/avisada").andExpect(status().isNotFound());
        enviar(maria, "/registos/" + queda.getId() + "/nota", "nota", "bateu com a cabeça").andExpect(status().isNotFound());
        enviar(maria, "/registos/" + queda.getId() + "/desfazer").andExpect(status().isNotFound());

        assertThat(registos.count()).isEqualTo(2);
        assertThat(registos.findById(queda.getId()).orElseThrow()).satisfies(r -> assertThat(r.isAnulado()).isFalse())
                .satisfies(r -> assertThat(r.getNota()).isNull());
        assertThat(vigilanciaVerificacoes.findById(pontos.get(0).getId()).orElseThrow().getAlertaVistoEm()).isNull();
    }

    @Test
    void naFichaDeUmUtenteNaoSeDesfazORegistoDeOutro() throws Exception {
        Registo banhoDoJose = servico.banho(utente("José").getId(), ana).registo();
        enviar(maria, "/registos/" + banhoDoJose.getId() + "/desfazer").andExpect(status().isNotFound());
        assertThat(registos.findById(banhoDoJose.getId()).orElseThrow().isAnulado()).isFalse();
        enviar(banhoDoJose.getUtente(), "/registos/" + banhoDoJose.getId() + "/desfazer").andExpect(status().isOk());
        assertThat(registos.findById(banhoDoJose.getId()).orElseThrow().isAnulado()).isTrue();
    }
}

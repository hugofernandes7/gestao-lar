package pt.lar.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import pt.lar.BaseIntegracaoTest;
import pt.lar.models.Horario;
import pt.lar.models.Utente;
import pt.lar.services.RegistoService;

/** Entre a meia-noite e as 05:00 o histórico abre no dia da noite que está a decorrer, e diz onde está o resto. */
@AutoConfigureMockMvc
class HistoricoDeMadrugadaTest extends BaseIntegracaoTest {

    @Autowired MockMvc mvc;
    @Autowired RegistoService servico;

    @BeforeEach
    void cenario() {
        relogio.definir("2026-11-04T00:30:00");
        var ana = funcionaria(1, "Ana Ferreira", "1111");
        Utente maria = utente("Maria");
        servico.toma(maria.getId(), plano(maria, "Lorazepam", Horario.DEITAR).getId(), ana);
        servico.queda(maria.getId(), false, ana);
    }

    private String abrir(String consulta) throws Exception {
        return mvc.perform(get("/admin/historico" + consulta).with(user("enfermeira").roles("ENFERMEIRO"))).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void abreNaNoiteQueEstaADecorrerComATomaAcabadaDeDar() throws Exception {
        assertThat(abrir("")).contains("value=\"2026-11-03\"", "Lorazepam", "00:30 (dia seguinte)")
                .contains("Até às 05:00, a medicação, as refeições e a hidratação ainda contam para 03/11", "dia=2026-11-04", "Ver 04/11");
        assertThat(abrir("?tipo=TOMA")).contains("value=\"2026-11-03\"", "Lorazepam");
    }

    @Test
    void asQuedasDepoisDaMeiaNoiteEstaoNoDiaDeHoje() throws Exception {
        assertThat(abrir("?tipo=QUEDA")).contains("value=\"2026-11-04\"", "Sem lesão");
        assertThat(abrir("?dia=2026-11-04")).contains("Sem lesão", "Ver 03/11").doesNotContain("Lorazepam");
    }

    @Test
    void deDiaAbreNoDiaDeHojeSemAviso() throws Exception {
        relogio.definir("2026-11-04T05:00:00");
        assertThat(abrir("")).contains("value=\"2026-11-04\"").doesNotContain("Até às 05:00");
        relogio.definir("2026-11-04T00:30:00");
        assertThat(abrir("?dia=2026-10-20")).as("num dia antigo o aviso não interessa").doesNotContain("Até às 05:00");
    }
}

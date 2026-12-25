package pt.lar.controllers;

import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import pt.lar.models.Funcionario;
import pt.lar.services.SessaoService;
import pt.lar.services.VigilanciaService;

/**
 * O que foi escrito ou respondido no tablet e ainda não está guardado, para não se perder quando a sessão de PIN acaba
 * ou o ecrã volta sozinho à grelha. Fica na HttpSession e só volta a aparecer a quem o escreveu: nunca fica registado em
 * nome de outra funcionária. Ao ler, {@code http} pode ser null (ainda não há sessão HTTP).
 */
@Component
class Rascunhos {

    /** As respostas descrevem como o utente estava naquele momento: passado este tempo, pergunta-se outra vez. */
    static final Duration VALIDADE_VIGILANCIA = Duration.ofMinutes(10);

    /** {@code notaAnterior}: a nota que estava guardada quando se escreveu esta. */
    record Nota(Long autoraId, Long registoId, String texto, String notaAnterior) implements Serializable {}

    /** Respostas ainda por guardar ("" = por responder). */
    record Vigilancia(Long autoraId, Long verificacaoId, String consciente, String dor, String move, Instant quando)
            implements Serializable {
        public boolean completa() {
            return !consciente.isEmpty() && !dor.isEmpty() && !move.isEmpty();
        }
    }

    private static final String NOTA = "lar.nota.rascunho.";        // um por registo
    private static final String VIGILANCIA = "lar.vigilancia.rascunho";

    private final Clock clock;

    Rascunhos(Clock clock) {
        this.clock = clock;
    }

    void guardarNota(HttpSession http, Long registoId, String texto, String notaAnterior) {
        http.setAttribute(NOTA + registoId, new Nota(SessaoService.ultimaFuncionaria(http), registoId, texto, notaAnterior));
    }

    /** Só serve uma vez. Se for de outra funcionária, fica à espera. */
    Optional<Nota> tirarNota(HttpSession http, Long registoId, Funcionario por) {
        if (http == null || !(http.getAttribute(NOTA + registoId) instanceof Nota n) || !da(n.autoraId(), por)) {
            return Optional.empty();
        }
        http.removeAttribute(NOTA + registoId);
        return Optional.of(n);
    }

    void guardarVigilancia(HttpSession http, Long verificacaoId, String consciente, String dor, String move) {
        http.setAttribute(VIGILANCIA, new Vigilancia(SessaoService.ultimaFuncionaria(http), verificacaoId,
                valida(consciente, "sim", "nao"),
                valida(dor, VigilanciaService.DOR_SEM, VigilanciaService.DOR_LIGEIRA, VigilanciaService.DOR_MODERADA, VigilanciaService.DOR_FORTE),
                valida(move, VigilanciaService.MOVE_SIM, VigilanciaService.MOVE_DIFICULDADE, VigilanciaService.MOVE_NAO),
                clock.instant()));
    }

    Optional<Vigilancia> vigilancia(HttpSession http, Long verificacaoId, Funcionario por) {
        if (http == null || !(http.getAttribute(VIGILANCIA) instanceof Vigilancia v) || !v.verificacaoId().equals(verificacaoId)
                || !da(v.autoraId(), por)) return Optional.empty();
        if (clock.instant().isAfter(v.quando().plus(VALIDADE_VIGILANCIA))) {
            apagarVigilancia(http);
            return Optional.empty();
        }
        return Optional.of(v);
    }

    void apagarVigilancia(HttpSession http) {
        if (http != null) http.removeAttribute(VIGILANCIA);
    }

    /** Autora desconhecida só quando a aplicação reiniciou a meio: quem entra a seguir é quem acabou de tocar em Guardar. */
    private static boolean da(Long autoraId, Funcionario por) {
        return autoraId == null || (por != null && Objects.equals(autoraId, por.getId()));
    }

    private static String valida(String resposta, String... possiveis) {
        return resposta != null && Set.of(possiveis).contains(resposta) ? resposta : "";
    }
}

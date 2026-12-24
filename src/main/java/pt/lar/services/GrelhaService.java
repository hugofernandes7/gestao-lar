package pt.lar.services;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.lar.models.Horario;
import pt.lar.models.Utente;
import pt.lar.repositories.MedicacaoPlanoRepository;
import pt.lar.repositories.RegistoRepository;
import pt.lar.repositories.UtenteInatividadeRepository;
import pt.lar.repositories.UtenteRepository;
import pt.lar.services.Regras;

@Service
@Transactional(readOnly = true)
public class GrelhaService {

    public record CartaoUtente(Utente utente, boolean ocorrencia, boolean atraso, boolean vigilancia, boolean alertaVigilancia) {}

    private final UtenteRepository utentes;
    private final RegistoRepository registos;
    private final MedicacaoPlanoRepository planos;
    private final Regras regras;
    private final Clock clock;
    private final VigilanciaService vigilancia;
    private final UtenteInatividadeRepository inatividades;

    public GrelhaService(UtenteRepository utentes, RegistoRepository registos,
                         MedicacaoPlanoRepository planos, Regras regras, Clock clock,
                         VigilanciaService vigilancia, UtenteInatividadeRepository inatividades) {
        this.inatividades = inatividades;
        this.vigilancia = vigilancia;
        this.utentes = utentes;
        this.registos = registos;
        this.planos = planos;
        this.regras = regras;
        this.clock = clock;
    }

    public List<CartaoUtente> cartoes() {
        Instant agora = clock.instant();

        Set<Long> comOcorrencia = registos.ocorrenciasDesde(regras.limiteOcorrencia(agora)).stream()
                .map(r -> r.getUtente().getId())
                .collect(Collectors.toSet());

        LocalDate diaMedicacao = regras.diaDaMedicacao(agora);
        Set<Long> tomasDadas = new HashSet<>(registos.planosComTomaNoDia(diaMedicacao));
        // quem estava desativado (fora do lar) à hora da toma não a tem em atraso
        Map<Horario, Set<Long>> fora = new EnumMap<>(Horario.class);
        for (Horario h : Horario.values()) {
            if (regras.passouDaHora(h, diaMedicacao, agora)) {
                fora.put(h, Set.copyOf(inatividades.utentesForaEm(regras.instanteDaToma(h, diaMedicacao))));
            }
        }
        Set<Long> comAtraso = planos.findAtivos().stream()
                .filter(p -> regras.emAtraso(p, tomasDadas.contains(p.getId()), agora)
                        && !fora.get(p.getHorario()).contains(p.getUtente().getId()))
                .map(p -> p.getUtente().getId())
                .collect(Collectors.toSet());

        Set<Long> comVigilancia = vigilancia.utentesEmAtraso();
        Set<Long> comAlerta = vigilancia.utentesComAlertaPorConfirmar();

        return utentes.findByAtivoTrueOrderByIdAsc().stream()
                .sorted(Comparator.comparingInt((Utente u) -> numeroQuarto(u.getQuarto())).thenComparing(Utente::getNome))
                .map(u -> new CartaoUtente(u, comOcorrencia.contains(u.getId()), comAtraso.contains(u.getId()), comVigilancia.contains(u.getId()),
                        comAlerta.contains(u.getId())))
                .toList();
    }

    private static int numeroQuarto(String quarto) {
        try {
            return Integer.parseInt(quarto.trim());
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }
}

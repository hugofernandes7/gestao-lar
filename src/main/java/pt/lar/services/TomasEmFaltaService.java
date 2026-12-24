package pt.lar.services;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.lar.models.Horario;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.MedicacaoPlanoAuditoria;
import pt.lar.models.Utente;
import pt.lar.models.UtenteInatividade;
import pt.lar.repositories.MedicacaoPlanoAuditoriaRepository;
import pt.lar.repositories.RegistoRepository;
import pt.lar.repositories.UtenteInatividadeRepository;

/**
 * Tomas previstas que ficaram sem registo, em qualquer dia de medicação. Calcula-se a partir das versões do plano
 * (auditoria): conta o que estava prescrito à hora da toma, mesmo que o plano tenha mudado ou sido retirado depois.
 */
@Service
@Transactional(readOnly = true)
public class TomasEmFaltaService {

    public record Falta(Long planoId, Long utenteId, String utente, String quarto, Horario horario, String hora, String descricao) {}

    private record Prevista(Horario horario, Instant instante, JsonNode versao) {}

    private final MedicacaoPlanoAuditoriaRepository auditoria;
    private final RegistoRepository registos;
    private final UtenteInatividadeRepository inatividades;
    private final Regras regras;
    private final ObjectMapper json;
    private final Formatos fmt;
    private final Clock clock;

    public TomasEmFaltaService(MedicacaoPlanoAuditoriaRepository auditoria, RegistoRepository registos,
                               UtenteInatividadeRepository inatividades, Regras regras, ObjectMapper json,
                               Formatos fmt, Clock clock) {
        this.auditoria = auditoria;
        this.registos = registos;
        this.inatividades = inatividades;
        this.regras = regras;
        this.json = json;
        this.fmt = fmt;
        this.clock = clock;
    }

    /** O dia de medicação anterior ao que está a decorrer (o último que já fechou). */
    public LocalDate ultimoDiaFechado() {
        return regras.diaDaMedicacao(clock.instant()).minusDays(1);
    }

    /** Quantas tomas desse dia foram registadas como recusadas ou não dadas. */
    public long naoDadas(LocalDate dia) {
        return registos.countByTipoAndDiaAndMotivoIsNotNullAndAnuladoFalse(pt.lar.models.TipoRegisto.TOMA, dia);
    }

    /** O dia de medicação que está a decorrer. */
    public LocalDate diaAtual() {
        return regras.diaDaMedicacao(clock.instant());
    }

    /** {@code utenteId} null = todos. No dia que está a decorrer só entram as que já estão em atraso. */
    public List<Falta> doDia(LocalDate dia, Long utenteId) {
        Instant agora = clock.instant();
        List<Horario> porHora = Stream.of(Horario.values()).sorted(Comparator.comparing(h -> regras.instanteDaToma(h, dia))).toList();
        if (!regras.passouDaHora(porHora.get(0), dia, agora)) return List.of();

        Set<Long> dadas = new HashSet<>(registos.planosComTomaNoDia(dia));
        Instant ultima = regras.instanteDaToma(porHora.get(porHora.size() - 1), dia);
        Map<Long, List<MedicacaoPlanoAuditoria>> porPlano = (utenteId == null
                ? auditoria.versoesAntesDe(ultima) : auditoria.versoesDoUtenteAntesDe(utenteId, ultima)).stream()
                .collect(Collectors.groupingBy(a -> a.getPlano().getId(), LinkedHashMap::new, Collectors.toList()));
        Map<Long, List<UtenteInatividade>> inativos = inatividades.findAll().stream()
                .collect(Collectors.groupingBy(i -> i.getUtente().getId()));

        List<Falta> faltas = new ArrayList<>();
        porPlano.forEach((planoId, versoes) -> {
            if (dadas.contains(planoId)) return;
            Utente u = versoes.get(0).getPlano().getUtente();
            // O que estava prescrito a cada hora. Se a hora do mesmo medicamento mudou nesse dia, a toma passou para a hora
            // nova: só essa conta (e, se ainda não chegou, não falta nada). Por nome, para não esconder a de outro medicamento.
            Map<String, Prevista> previstas = new LinkedHashMap<>();
            for (Horario horario : porHora) {
                Instant instante = regras.instanteDaToma(horario, dia);
                MedicacaoPlanoAuditoria emVigor = null;          // versões por ordem cronológica: fica a última
                for (MedicacaoPlanoAuditoria v : versoes) if (v.getAlteradoEm().isBefore(instante)) emVigor = v;
                if (emVigor == null) continue;
                JsonNode n = ler(emVigor);
                if (!n.path("ativo").asBoolean(true) || !horario.name().equals(n.path("horario").asText())) continue;
                previstas.put(MedicacaoPlano.chave(n.path("medicamento").asText()), new Prevista(horario, instante, n));
            }
            previstas.values().forEach(p -> {
                if (!regras.passouDaHora(p.horario(), dia, agora)) return;
                if (inativos.getOrDefault(u.getId(), List.of()).stream().anyMatch(i -> i.inclui(p.instante()))) return;
                faltas.add(new Falta(planoId, u.getId(), u.getNome(), u.getQuarto(), p.horario(), fmt.hora(p.instante()),
                        p.versao().path("medicamento").asText() + " " + p.versao().path("dose").asText()));
            });
        });
        faltas.sort(Comparator.comparing(Falta::horario).thenComparing(Falta::utente).thenComparing(Falta::descricao));
        return faltas;
    }

    private JsonNode ler(MedicacaoPlanoAuditoria a) {
        try {
            return json.readTree(a.getSnapshotJson());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}

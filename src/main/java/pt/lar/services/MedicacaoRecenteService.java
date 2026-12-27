package pt.lar.services;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.lar.models.Horario;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.MedicacaoPlanoAuditoria;
import pt.lar.models.Registo;
import pt.lar.repositories.MedicacaoPlanoAuditoriaRepository;
import pt.lar.repositories.RegistoRepository;

/**
 * O que mudou há pouco na medicação e as tomas que falharam (para a ficha de emergência). As mudanças leem-se por
 * medicamento e por dia: tirar uma de três tomas é uma alteração, não uma retirada, e um engano corrigido no próprio
 * dia não conta, a não ser que o medicamento tenha chegado a ser dado.
 */
@Service
@Transactional(readOnly = true)
public class MedicacaoRecenteService {

    /** Um medicamento retirado continua a fazer efeito durante dias ou semanas. */
    public static final int DIAS_ALTERACOES = 30;
    public static final int DIAS_TOMAS_FALHADAS = 7;
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DIA_MES = DateTimeFormatter.ofPattern("dd/MM");

    /** {@code ultimaToma} null: nenhuma dada dentro do prazo. {@code observacoes}: as que o plano tinha. */
    public record Retirado(String medicamento, String prescricao, String retiradoEm, String ultimaToma, List<String> observacoes) {}

    /** {@code notas}: por medicamento ainda ativo ({@link MedicacaoPlano#chave}), o que mudou, do mais antigo ao mais recente. */
    public record Alteracoes(Map<String, List<String>> notas, List<Retirado> retirados) {}

    /** As tomas de um medicamento recusadas, não dadas ou sem registo. */
    public record TomasFalhadas(String medicamento, String texto) {}

    private record Linha(String medicamento, String dose, Horario horario, String observacoes) {
        String chave() { return MedicacaoPlano.chave(medicamento); }
        String descricao() { return medicamento + " " + dose; }
    }

    private final MedicacaoPlanoAuditoriaRepository auditoria;
    private final RegistoRepository registos;
    private final TomasEmFaltaService faltas;
    private final Regras regras;
    private final Formatos fmt;
    private final ObjectMapper json;
    private final Clock clock;

    public MedicacaoRecenteService(MedicacaoPlanoAuditoriaRepository auditoria, RegistoRepository registos,
                                   TomasEmFaltaService faltas, Regras regras, Formatos fmt, ObjectMapper json, Clock clock) {
        this.auditoria = auditoria;
        this.registos = registos;
        this.faltas = faltas;
        this.regras = regras;
        this.fmt = fmt;
        this.json = json;
        this.clock = clock;
    }

    public Alteracoes alteracoes(Long utenteId) {
        Instant agora = clock.instant(), desde = agora.minus(Duration.ofDays(DIAS_ALTERACOES));
        LocalDate primeiroDia = regras.diaDe(desde);
        // os limites são exclusivos: o que foi mudado neste preciso instante também conta
        Map<LocalDate, List<MedicacaoPlanoAuditoria>> porDia = auditoria.versoesDoUtenteAntesDe(utenteId, agora.plusMillis(1)).stream()
                .collect(Collectors.groupingBy(v -> regras.diaDe(v.getAlteradoEm()), TreeMap::new, Collectors.toList()));
        List<Registo> dadas = registos.tomasDadasDoUtenteDesde(utenteId, desde);

        Map<Long, Linha> ativas = new LinkedHashMap<>();             // por linha do plano, tal como estava no fim de cada dia
        Map<String, Set<String>> descricoes = new HashMap<>();       // tudo o que já se chamou: é o que está escrito nas tomas
        Set<String> conhecidos = new HashSet<>();
        Map<String, List<String>> notas = new HashMap<>();
        Map<String, Retirado> retirados = new LinkedHashMap<>();

        porDia.forEach((dia, versoes) -> {
            Map<String, List<Linha>> antes = porMedicamento(ativas);
            Map<String, List<Linha>> durante = new LinkedHashMap<>(antes);
            for (MedicacaoPlanoAuditoria v : versoes) {
                Linha nova = ler(v);
                descricoes.computeIfAbsent(nova.chave(), k -> new HashSet<>()).add(MedicacaoPlano.chave(nova.descricao()));
                if (estavaAtiva(v)) ativas.put(v.getPlano().getId(), nova);
                else {
                    Linha anterior = ativas.remove(v.getPlano().getId());
                    if (anterior == null) continue;
                }
                porMedicamento(ativas).forEach(durante::put);
            }
            Map<String, List<Linha>> depois = porMedicamento(ativas);
            for (String m : durante.keySet()) {
                List<Linha> a = antes.get(m), d = depois.get(m);
                boolean recente = !dia.isBefore(primeiroDia);
                if (d == null) {
                    String ultima = ultimaToma(dadas, descricoes.get(m));
                    if (recente && (a != null || ultima != null)) {
                        List<Linha> eram = a != null ? a : durante.get(m);
                        retirados.put(m, new Retirado(eram.get(0).medicamento(), prescricao(eram), DATA.format(dia), ultima,
                                eram.stream().map(Linha::observacoes).filter(Objects::nonNull).distinct().toList()));
                        nota(notas, m, "Retirado em " + DATA.format(dia));
                    }
                } else {
                    retirados.remove(m);
                    if (recente && a == null) {
                        nota(notas, m, (conhecidos.contains(m) ? "Retomado em " : "No plano do lar desde ") + DATA.format(dia));
                    } else if (recente && !prescricao(a).equals(prescricao(d))) {
                        nota(notas, m, "Alterado em " + DATA.format(dia) + "; antes: " + prescricao(a));
                    }
                }
                conhecidos.add(m);
            }
        });
        retirados.keySet().forEach(notas::remove);
        return new Alteracoes(notas, List.copyOf(retirados.values()));
    }

    /** Recusadas ou não dadas (com motivo e nota) e as que ninguém registou, por medicamento. */
    public List<TomasFalhadas> tomasFalhadas(Long utenteId) {
        LocalDate hoje = faltas.diaAtual(), desde = hoje.minusDays(DIAS_TOMAS_FALHADAS);
        Map<String, List<String>> naoDadas = new TreeMap<>();
        Map<String, Map<String, List<LocalDate>>> semRegisto = new TreeMap<>();     // por medicamento e hora
        for (Registo r : registos.tomasNaoDadasDoUtenteDesde(utenteId, desde)) {
            naoDadas.computeIfAbsent(r.getDescricao(), k -> new ArrayList<>()).add(r.getMotivo().texto() + " em " + quandoFoi(r)
                    + (r.getNota() == null ? "" : ": «" + r.getNota() + "»"));
        }
        for (LocalDate dia = desde; !dia.isAfter(hoje); dia = dia.plusDays(1)) {
            for (TomasEmFaltaService.Falta f : faltas.doDia(dia, utenteId)) {
                semRegisto.computeIfAbsent(f.descricao(), k -> new TreeMap<>()).computeIfAbsent(f.hora(), k -> new ArrayList<>()).add(dia);
            }
        }
        Set<String> todos = new java.util.TreeSet<>(naoDadas.keySet());
        todos.addAll(semRegisto.keySet());
        return todos.stream().map(m -> {
            List<String> partes = new ArrayList<>(naoDadas.getOrDefault(m, List.of()));
            semRegisto.getOrDefault(m, Map.of()).forEach((hora, dias) -> partes.add("Sem registo às " + hora + ": " + dias(dias)));
            return new TomasFalhadas(m, String.join(". ", partes));
        }).toList();
    }

    /** «30/10 a 02/11, 05/11»: três ou mais dias seguidos escrevem-se como um intervalo. */
    static String dias(List<LocalDate> dias) {
        List<String> partes = new ArrayList<>();
        for (int i = 0, j; i < dias.size(); i = j) {
            for (j = i + 1; j < dias.size() && dias.get(j - 1).plusDays(1).equals(dias.get(j)); ) j++;
            if (j - i >= 3) partes.add(DIA_MES.format(dias.get(i)) + " a " + DIA_MES.format(dias.get(j - 1)));
            else dias.subList(i, j).forEach(d -> partes.add(DIA_MES.format(d)));
        }
        return String.join(", ", partes.stream().distinct().toList());
    }

    /** «03/11/2026 09:10»; se foi a gestão a registá-la depois, só se sabe a hora prevista. */
    String quandoFoi(Registo r) {
        return fmt.dataHora(r.getDataHora()) + (r.getRegistadoEm() != null ? " (hora prevista)" : "");
    }

    private String ultimaToma(List<Registo> dadas, Set<String> descricoes) {
        return dadas.stream().filter(r -> descricoes.contains(MedicacaoPlano.chave(r.getDescricao()))).findFirst()
                .map(this::quandoFoi).orElse(null);
    }

    private static void nota(Map<String, List<String>> notas, String medicamento, String texto) {
        notas.computeIfAbsent(medicamento, k -> new ArrayList<>()).add(texto);
    }

    private static Map<String, List<Linha>> porMedicamento(Map<Long, Linha> ativas) {
        return ativas.values().stream().sorted(Comparator.comparing(Linha::horario).thenComparing(Linha::dose))
                .collect(Collectors.groupingBy(Linha::chave, LinkedHashMap::new, Collectors.toList()));
    }

    /** «5 mg (Manhã, Deitar)» ou «5 mg (Manhã); 10 mg (Deitar)». */
    private static String prescricao(List<Linha> linhas) {
        Map<String, List<String>> porDose = new LinkedHashMap<>();
        for (Linha l : linhas) porDose.computeIfAbsent(l.dose(), k -> new ArrayList<>()).add(l.horario().getEtiqueta());
        return porDose.entrySet().stream().map(e -> e.getKey() + " (" + String.join(", ", e.getValue()) + ")").collect(Collectors.joining("; "));
    }

    private boolean estavaAtiva(MedicacaoPlanoAuditoria a) {
        return no(a).path("ativo").asBoolean(true);
    }

    private Linha ler(MedicacaoPlanoAuditoria a) {
        JsonNode n = no(a);
        return new Linha(n.path("medicamento").asText(), n.path("dose").asText(), Horario.valueOf(n.path("horario").asText()),
                n.path("observacoes").isTextual() ? n.path("observacoes").asText() : null);
    }

    private JsonNode no(MedicacaoPlanoAuditoria a) {
        try {
            return json.readTree(a.getSnapshotJson());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}

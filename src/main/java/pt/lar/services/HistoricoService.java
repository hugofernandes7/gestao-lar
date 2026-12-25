package pt.lar.services;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.lar.models.LocalDor;
import pt.lar.models.Registo;
import pt.lar.models.RegistoNotaHistorico;
import pt.lar.repositories.RegistoNotaHistoricoRepository;
import pt.lar.repositories.RegistoRepository;

@Service
@Transactional(readOnly = true)
public class HistoricoService {

    /** Uma versão da nota; {@code texto == null} significa "nota removida"; {@code quem == null}, sem sessão de PIN. */
    public record VersaoNota(String quando, String texto, String quem) {}

    /** Linha do histórico. {@code quem} = funcionária com sessão de PIN ao registar (null = sem sessão). {@code anuladoPor} é "Tablet (sem identificação)" quando anulado no tablet. */
    public record Linha(Long id, String hora, String utente, String tipo, String descricao, String quem, String nota,
                        boolean anulado, String anuladoPor, String anuladoEm, List<VersaoNota> versoesNota,
                        boolean substituiuOutro) {}

    private final RegistoRepository registos;
    private final RegistoNotaHistoricoRepository notas;
    private final Formatos fmt;

    private final VigilanciaService vigilancia;
    private final Regras regras;

    public HistoricoService(RegistoRepository registos, RegistoNotaHistoricoRepository notas, Formatos fmt,
                            VigilanciaService vigilancia, Regras regras) {
        this.regras = regras;
        this.vigilancia = vigilancia;
        this.registos = registos;
        this.notas = notas;
        this.fmt = fmt;
    }

    public List<Linha> listar(LocalDate dia, Long utenteId) {
        return listar(dia, utenteId, null);
    }

    /** {@code tipo} null = todos os tipos de registo. */
    public List<Linha> listar(LocalDate dia, Long utenteId, pt.lar.models.TipoRegisto tipo) {
        List<Registo> lista = (utenteId == null
                ? registos.historicoDoDia(dia)
                : registos.historicoDoDiaDoUtente(dia, utenteId)).stream()
                .filter(r -> tipo == null || r.getTipo() == tipo).toList();

        Map<Long, List<VersaoNota>> versoes = lista.isEmpty() ? Map.of()
                : notas.dosRegistos(lista.stream().map(Registo::getId).toList()).stream()
                        .collect(Collectors.groupingBy(h -> h.getRegisto().getId(),
                                Collectors.mapping(this::paraVersao, Collectors.toList())));

        Map<Long, String> vigilancias = vigilancia.descricoesDosRegistos(
                lista.stream().filter(r -> r.getTipo() == pt.lar.models.TipoRegisto.VIGILANCIA).map(Registo::getId).toList());

        return lista.stream().map(r -> paraLinha(r, versoes.getOrDefault(r.getId(), List.of()), vigilancias.get(r.getId()))).toList();
    }

    private VersaoNota paraVersao(RegistoNotaHistorico h) {
        return new VersaoNota(fmt.dataHora(h.getAlteradoEm()), h.getNota(),
                h.getAlteradoPorGestao() != null ? h.getAlteradoPorGestao().getNome() + ", na gestão"
                        : h.getAlteradoPor() == null ? null : h.getAlteradoPor().etiqueta());
    }

    private Linha paraLinha(Registo r, List<VersaoNota> versoesNota, String textoVigilancia) {
        String tipo = switch (r.getTipo()) {
            case BANHO -> "Banho";
            case QUEDA -> "Queda";
            case DOR -> "Dor / mal-estar";
            case TOMA -> "Toma";
            case REFEICAO -> "Refeição";
            case HIDRATACAO -> "Hidratação";
            case PESO -> "Peso";
            case VIGILANCIA -> "Vigilância";
        };
        String descricao = switch (r.getTipo()) {
            case BANHO -> "";
            case QUEDA -> "COM_LESAO".equals(r.getDetalhe()) ? "Com lesão" : "Sem lesão";
            case DOR -> LocalDor.de(r.getDetalhe()).map(LocalDor::getEtiqueta).orElse("Outro");
            case TOMA -> (r.isTomaNaoDada() ? r.getMotivo().texto() + ": " : "") + (r.getDescricao() == null ? "" : r.getDescricao());
            case REFEICAO -> RefeicaoService.texto(r);
            case HIDRATACAO -> HidratacaoService.texto(r);
            case PESO -> "";
            case VIGILANCIA -> textoVigilancia == null ? r.getDescricao() : textoVigilancia;
        };
        String por = !r.isAnulado() ? null
                : r.getAnuladoPor() != null ? r.getAnuladoPor().getNome() : "Tablet (sem identificação)";
        // uma toma da noite dada depois da meia-noite pertence à véspera
        String hora = fmt.hora(r.getDataHora()) + (regras.diaDe(r.getDataHora()).isAfter(r.getDia()) ? " (dia seguinte)" : "")
                + (r.getRegistadoEm() != null ? " (prevista)" : "");
        String quem = r.getRegistadoPor() != null
                ? r.getRegistadoPor().getNome() + ", na gestão, em " + fmt.dataHora(r.getRegistadoEm())
                : r.getRealizadoPor() == null ? null : r.getRealizadoPor().etiqueta();
        return new Linha(r.getId(), hora, r.getUtente().getNome(), tipo, descricao,
                quem, r.getNota(), r.isAnulado(), por, fmt.dataHora(r.getAnuladoEm()), versoesNota,
                r.getSubstituiId() != null);
    }
}

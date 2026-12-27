package pt.lar.services;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import pt.lar.config.LarProperties;
import pt.lar.models.FichaEmergenciaEmitida;
import pt.lar.models.Funcionario;
import pt.lar.models.LocalDor;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.NivelHidratacao;
import pt.lar.models.QuantidadeRefeicao;
import pt.lar.models.Registo;
import pt.lar.models.TipoRegisto;
import pt.lar.models.Utente;
import pt.lar.models.UtenteCondicao;
import pt.lar.models.UtentePerfil;
import pt.lar.models.UtilizadorGestao;
import pt.lar.models.VigilanciaVerificacao;
import pt.lar.repositories.FichaEmergenciaEmitidaRepository;
import pt.lar.repositories.MedicacaoPlanoRepository;
import pt.lar.repositories.RegistoRepository;
import pt.lar.repositories.UtenteCondicaoRepository;
import pt.lar.repositories.UtenteRepository;
import pt.lar.repositories.VigilanciaRepository;
import pt.lar.services.MedicacaoRecenteService.Retirado;
import pt.lar.services.MedicacaoRecenteService.TomasFalhadas;

/**
 * Ficha de emergência (INEM): tudo o que uma equipa de emergência precisa de saber sobre o utente (quem é, alergias,
 * condições, medicação atual, alterada e retirada, tomas que falharam, ocorrências e vigilâncias, o que comeu e bebeu,
 * estado funcional e peso) e nada do dia a dia (banhos, gostos). O que não estiver registado aparece como tal em vez de ser omitido. Cada emissão
 * fica registada (quem, de quem e quando).
 */
@Service
public class FichaEmergenciaService {

    /** Dores e vigilâncias normais. */
    public static final int DIAS_OCORRENCIAS = 7;
    /** Quedas e vigilâncias fora do normal: uma hemorragia craniana pode só dar sinais semanas depois. */
    public static final int DIAS_QUEDAS = 30;
    public static final String NAO_REGISTADO = "Não registado";
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DIA_MES = DateTimeFormatter.ofPattern("dd/MM");

    /** Um par rótulo/valor (estado funcional). */
    public record Par(String rotulo, String valor) {}

    public record LinhaCondicao(String nome, String detalhe, String desde, String notas) {}

    /** {@code alteracoes}: o que mudou há pouco neste medicamento (só na primeira das linhas dele). */
    public record LinhaMedicacao(String medicamento, String dose, String horario, String observacoes, String ultimaToma, String alteracoes) {}

    /** {@code alerta}: fora do normal ou por fazer. */
    public record LinhaOcorrencia(String quando, String texto, String nota, boolean alerta) {}

    /**
     * Os dados da ficha, já formatados para o PDF. {@code null} (ou lista vazia) significa «não registado»; é o
     * desenho do PDF que o escreve como tal. {@code alergiasNoPlano}: observações da medicação com alergias que não
     * estão no perfil.
     */
    public record FichaEmergencia(String lar, String emitidaEm, String emitidaPor,
                                  String nome, String quarto, String idade, String dataNascimento, String sexo,
                                  String numeroUtenteSns, String contactoNome, String contactoParentesco,
                                  String contactoTelefone, String medicoAssistente,
                                  String alergias, boolean perfilPreenchido, List<String> alergiasNoPlano,
                                  List<LinhaCondicao> condicoes, List<LinhaMedicacao> medicacao,
                                  List<Retirado> medicacaoRetirada, List<TomasFalhadas> tomasFalhadas, List<Par> alimentacao,
                                  List<Par> estadoFuncional, String peso,
                                  List<LinhaOcorrencia> ocorrencias, String infoEmergencia) {}

    /** O PDF pronto a descarregar. */
    public record Pdf(String nomeFicheiro, byte[] bytes) {}

    /** Linha da lista de emissões no /admin. */
    public record LinhaEmissao(String quando, String quem, String utente, String quarto) {}

    private final UtenteRepository utentes;
    private final UtenteCondicaoRepository condicoes;
    private final MedicacaoPlanoRepository planos;
    private final RegistoRepository registos;
    private final FichaEmergenciaEmitidaRepository emitidas;
    private final PerfilService perfis;
    private final PesoService pesos;
    private final MedicacaoRecenteService medicacaoRecente;
    private final VigilanciaService vigilancia;
    private final VigilanciaRepository verificacoes;
    private final LarProperties props;
    private final Formatos fmt;
    private final Regras regras;
    private final Clock clock;
    private final FichaEmergenciaPdf pdf;

    public FichaEmergenciaService(UtenteRepository utentes, UtenteCondicaoRepository condicoes,
                                  MedicacaoPlanoRepository planos, RegistoRepository registos,
                                  FichaEmergenciaEmitidaRepository emitidas, PerfilService perfis, PesoService pesos,
                                  MedicacaoRecenteService medicacaoRecente, VigilanciaService vigilancia, VigilanciaRepository verificacoes,
                                  LarProperties props, Formatos fmt, Regras regras, Clock clock, FichaEmergenciaPdf pdf) {
        this.utentes = utentes;
        this.condicoes = condicoes;
        this.planos = planos;
        this.registos = registos;
        this.emitidas = emitidas;
        this.perfis = perfis;
        this.pesos = pesos;
        this.medicacaoRecente = medicacaoRecente;
        this.vigilancia = vigilancia;
        this.verificacoes = verificacoes;
        this.props = props;
        this.fmt = fmt;
        this.regras = regras;
        this.clock = clock;
        this.pdf = pdf;
    }

    /**
     * Gera o PDF e regista a emissão (exatamente um dos dois autores: funcionária no tablet, utilizador no /admin).
     * {@code soAtivo}: no tablet só há utentes ativos; no /admin também se pode emitir a ficha de um desativado.
     */
    @Transactional
    public Pdf emitir(Long utenteId, Funcionario funcionaria, UtilizadorGestao utilizador, boolean soAtivo) {
        Utente u = utentes.findById(utenteId).filter(x -> !soAtivo || x.isAtivo())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Instant agora = clock.instant();
        String por = funcionaria != null ? funcionaria.etiqueta() : utilizador != null ? utilizador.getNome() : "—";
        byte[] bytes = pdf.gerar(montar(u, por, agora));
        emitidas.save(new FichaEmergenciaEmitida(u, agora, funcionaria, utilizador));
        return new Pdf(nomeFicheiro(u, agora), bytes);
    }

    /** Monta os dados sem registar nada (para os testes e para o PDF). */
    @Transactional(readOnly = true)
    public FichaEmergencia montar(Long utenteId, String emitidaPor) {
        Utente u = utentes.findById(utenteId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return montar(u, emitidaPor, clock.instant());
    }

    private FichaEmergencia montar(Utente u, String emitidaPor, Instant agora) {
        Long id = u.getId();
        LocalDate hoje = regras.diaDe(agora);
        Optional<UtentePerfil> perfil = perfis.obter(id);

        String idade = u.getDataNascimento() == null ? null : Period.between(u.getDataNascimento(), hoje).getYears() + " anos";
        String nascimento = u.getDataNascimento() == null ? null : DATA.format(u.getDataNascimento());

        List<LinhaCondicao> listaCondicoes = new ArrayList<>();
        for (UtenteCondicao c : condicoes.ativasDoUtente(id)) {
            boolean outra = SaudeService.CODIGO_OUTRA.equals(c.getCondicao().getCodigo()) && c.getDetalhe() != null;
            listaCondicoes.add(new LinhaCondicao(outra ? c.getDetalhe() : c.getCondicao().getNome(),
                    outra ? null : c.getDetalhe(), c.getDesde() == null ? null : DATA.format(c.getDesde()), c.getNotas()));
        }

        MedicacaoRecenteService.Alteracoes alteracoes = medicacaoRecente.alteracoes(id);
        Map<String, List<String>> notas = new HashMap<>(alteracoes.notas());
        List<MedicacaoPlano> ativos = planos.findAtivosDoUtente(id);
        List<LinhaMedicacao> listaMedicacao = new ArrayList<>();
        for (MedicacaoPlano p : ativos) {
            String ultima = ultimaToma(p);
            List<String> mudou = notas.remove(MedicacaoPlano.chave(p.getMedicamento()));
            listaMedicacao.add(new LinhaMedicacao(p.getMedicamento(), p.getDose(),
                    p.getHorario().getEtiqueta() + " (" + props.horaDe(p.getHorario()) + ")", p.getObservacoes(), ultima,
                    mudou == null ? null : String.join(". ", mudou)));
        }

        String alergias = perfil.map(UtentePerfil::getAlergias).orElse(null);
        Stream<String> observacoes = Stream.concat(ativos.stream().map(MedicacaoPlano::getObservacoes),
                alteracoes.retirados().stream().flatMap(r -> r.observacoes().stream()));

        return new FichaEmergencia(fmt.nomeDoLar(), fmt.dataHora(agora), emitidaPor, u.getNome(), u.getQuarto(), idade,
                nascimento, u.getSexo() == null ? null : u.getSexo().getEtiqueta(), u.getNumeroUtenteSns(),
                u.getContactoNome(), u.getContactoParentesco(), u.getContactoTelefone(), u.getMedicoAssistente(),
                alergias, perfil.isPresent(),
                AlergiasNoPlano.nasObservacoes(alergias, observacoes),
                listaCondicoes, listaMedicacao, alteracoes.retirados(), medicacaoRecente.tomasFalhadas(id), alimentacao(id, agora),
                perfil.map(this::estadoFuncional).orElse(List.of()), peso(id), ocorrencias(id, agora), u.getInfoEmergencia());
    }

    /** Quedas, dores e vigilâncias, da mais recente à mais antiga; à cabeça, a vigilância que está por fazer. */
    private List<LinhaOcorrencia> ocorrencias(Long utenteId, Instant agora) {
        Instant recente = agora.minus(Duration.ofDays(DIAS_OCORRENCIAS)), desde = agora.minus(Duration.ofDays(DIAS_QUEDAS));
        TreeMap<Instant, List<LinhaOcorrencia>> porHora = new TreeMap<>(Comparator.reverseOrder());
        for (VigilanciaVerificacao v : verificacoes.feitasDoUtenteDesde(utenteId, desde)) {
            if (!v.isAlerta() && v.getFeitaEm().isBefore(recente)) continue;
            porHora.computeIfAbsent(v.getFeitaEm(), k -> new ArrayList<>()).add(new LinhaOcorrencia(fmt.dataHora(v.getFeitaEm()),
                    v.getRegisto().getDescricao() + " após queda — consciente e orientado: " + (Boolean.TRUE.equals(v.getConscienteOrientado()) ? "sim" : "NÃO")
                            + " · " + VigilanciaService.textoDor(v.getDor()) + " · " + VigilanciaService.textoMove(v.getMoveComoHabitual()), null, v.isAlerta()));
        }
        for (Registo r : registos.ocorrenciasDoUtenteDesde(utenteId, desde)) {
            boolean queda = r.getTipo() == TipoRegisto.QUEDA;
            if (!queda && r.getDataHora().isBefore(recente)) continue;
            String texto = queda ? "Queda — " + ("COM_LESAO".equals(r.getDetalhe()) ? "com lesão" : "sem lesão")
                    : "Dor / mal-estar — " + LocalDor.de(r.getDetalhe()).map(LocalDor::getEtiqueta).orElse("outro").toLowerCase();
            porHora.computeIfAbsent(r.getDataHora(), k -> new ArrayList<>())
                    .add(new LinhaOcorrencia(fmt.dataHora(r.getDataHora()), texto, r.getNota(), false));
        }
        List<LinhaOcorrencia> linhas = new ArrayList<>();
        vigilancia.proxima(utenteId).filter(p -> p.emAtraso() && p.prevista().isAfter(desde)).ifPresent(p -> linhas.add(new LinhaOcorrencia(
                fmt.dataHora(p.prevista()), "Vigilância " + p.ordem() + " de " + p.total() + " após queda — prevista e POR FAZER", null, true)));
        porHora.values().forEach(linhas::addAll);
        return linhas;
    }

    /** A última refeição que comeu (com quanto e quando) e o que comeu e bebeu hoje e ontem. */
    private List<Par> alimentacao(Long utenteId, Instant agora) {
        List<Registo> refeicoes = registos.findTop15ByUtenteIdAndTipoAndAnuladoFalseOrderByDiaDesc(utenteId, TipoRegisto.REFEICAO).stream()
                .sorted(Comparator.comparing(Registo::getDia).thenComparing(Registo::getRefeicao)).toList();
        List<Registo> liquidos = registos.findTop15ByUtenteIdAndTipoAndAnuladoFalseOrderByDiaDesc(utenteId, TipoRegisto.HIDRATACAO).stream()
                .sorted(Comparator.comparing(Registo::getDia).thenComparing(Registo::getMomento)).toList();
        String ultima = refeicoes.stream().filter(r -> !QuantidadeRefeicao.RECUSOU.name().equals(r.getDetalhe()))
                .reduce((a, b) -> b).map(r -> RefeicaoService.texto(r) + " (registada em " + fmt.dataHora(r.getDataHora()) + ")").orElse(null);
        LocalDate hoje = regras.diaDaMedicacao(agora);
        return List.of(new Par("Última refeição que comeu", ultima),
                new Par("Refeições (ontem e hoje)", ontemEHoje(refeicoes, hoje, RefeicaoService::texto)),
                new Par("Líquidos (ontem e hoje)", ontemEHoje(liquidos, hoje, r -> r.getMomento().getEtiqueta() + ": "
                        + NivelHidratacao.de(r.getDetalhe()).map(NivelHidratacao::getEtiqueta).orElse("—"))));
    }

    private static String ontemEHoje(List<Registo> registos, LocalDate hoje, Function<Registo, String> texto) {
        return Stream.of(hoje.minusDays(1), hoje).map(dia -> DIA_MES.format(dia) + " — " + registos.stream()
                        .filter(r -> r.getDia().equals(dia)).map(texto).reduce((a, b) -> a + ", " + b).orElse("nada registado"))
                .collect(Collectors.joining("\n"));
    }

    private String peso(Long utenteId) {
        return pesos.resumo(utenteId).map(p -> p.kg() + " kg (em " + p.quando() + ")"
                + (p.variacao() == null ? "" : ". Variação: " + p.variacao())
                + (pesos.perdaDePeso(utenteId) ? ". PERDA DE PESO superior a " + props.peso().perdaPercentagem().stripTrailingZeros().toPlainString().replace('.', ',')
                        + " % em " + props.peso().perdaDias() + " dias" : "")).orElse(null);
    }

    /**
     * A última toma dada e, se depois dela houve uma recusada ou não dada, também essa: quem trata tem de saber que o
     * utente pode não ter tomado o medicamento. Se a linha mudou, diz o que foi mesmo dado: nunca atribui ao medicamento
     * (ou à dose) de agora uma toma de outro.
     */
    private String ultimaToma(MedicacaoPlano p) {
        Long planoId = p.getId();
        Optional<Registo> daLinha = ultimaDada(planoId);
        for (Long id = p.getSubstituiId(); daLinha.isEmpty() && id != null;
                id = planos.findById(id).map(MedicacaoPlano::getSubstituiId).orElse(null)) {
            daLinha = ultimaDada(id);                                 // o medicamento que esta linha substituiu
        }
        Optional<Registo> dada = daLinha;
        Optional<Registo> falhada = registos.findFirstByMedicacaoPlanoIdAndTipoAndMotivoIsNotNullAndAnuladoFalseOrderByDataHoraDesc(planoId, TipoRegisto.TOMA)
                .filter(f -> dada.isEmpty() || f.getDataHora().isAfter(dada.get().getDataHora()));
        String texto = dada.map(r -> oQueFoiDado(p, r)).orElse(null);
        if (falhada.isEmpty()) return texto;
        Registo f = falhada.get();
        String outro = MedicacaoPlano.chave(f.getDescricao()).equals(MedicacaoPlano.chave(p.descricao())) ? "" : " (" + f.getDescricao() + ")";
        return (texto == null ? "nenhuma dada" : texto) + ". " + f.getMotivo().texto() + " em " + quandoFoiAToma(f) + outro;
    }

    private Optional<Registo> ultimaDada(Long planoId) {
        return registos.findFirstByMedicacaoPlanoIdAndTipoAndMotivoIsNullAndAnuladoFalseOrderByDataHoraDesc(planoId, TipoRegisto.TOMA);
    }

    private String oQueFoiDado(MedicacaoPlano p, Registo r) {
        if (MedicacaoPlano.chave(r.getDescricao()).equals(MedicacaoPlano.chave(p.descricao()))) return quandoFoiAToma(r);
        return p.mesmoMedicamentoNaDescricao(r.getDescricao())
                ? quandoFoiAToma(r) + " (foi dado: " + r.getDescricao() + ")"
                : "nenhuma deste medicamento. Antes: " + r.getDescricao() + ", dado em " + quandoFoiAToma(r);
    }

    private String quandoFoiAToma(Registo r) {
        return medicacaoRecente.quandoFoi(r);
    }

    /** Estado funcional e de comunicação (o que importa a quem vai tratar e transportar); sem gostos nem tratamento. */
    private List<Par> estadoFuncional(UtentePerfil p) {
        List<Par> r = new ArrayList<>();
        String transferencia = p.getTransferencia() == null ? ""
                : " (transferência: " + (p.getTransferencia() == 1 ? "1 pessoa" : p.getTransferencia() + " pessoas") + ")";
        r.add(new Par("Mobilidade", p.getMobilidade().getEtiqueta() + transferencia));
        r.add(new Par("Risco de queda", p.getRiscoQueda().getEtiqueta()));
        r.add(new Par("Orientação", p.isDesorientado() ? "Desorientado" : "Sem desorientação registada"));
        List<String> alimentacao = new ArrayList<>();
        alimentacao.add("textura " + p.getTextura().getEtiqueta().toLowerCase());
        if (p.getDieta() != null) alimentacao.add("dieta: " + p.getDieta());
        if (p.isAjudaAComer()) alimentacao.add("precisa de ajuda a comer");
        r.add(new Par("Alimentação", String.join("; ", alimentacao)));
        List<String> comunicacao = new ArrayList<>();
        if (p.isOuveMalEsq()) comunicacao.add("ouve mal (esquerdo)");
        if (p.isOuveMalDir()) comunicacao.add("ouve mal (direito)");
        if (p.isProteseAuditiva()) comunicacao.add("prótese auditiva");
        if (p.isUsaOculos()) comunicacao.add("óculos");
        if (p.isProteseDentaria()) comunicacao.add("prótese dentária");
        r.add(new Par("Comunicação e próteses", comunicacao.isEmpty() ? "Sem necessidades registadas" : String.join(", ", comunicacao)));
        if (p.getAvisos() != null) r.add(new Par("Avisos especiais", p.getAvisos()));
        return r;
    }

    /** {@code ficha-emergencia-maria-silva-20261103.pdf}: sem acentos nem espaços (funciona em qualquer sistema). */
    private String nomeFicheiro(Utente u, Instant agora) {
        String base = Normalizer.normalize(u.getNome(), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        String dia = DateTimeFormatter.ofPattern("yyyyMMdd").format(agora.atZone(clock.getZone()));
        return "ficha-emergencia-" + (base.isEmpty() ? "utente" : base) + "-" + dia + ".pdf";
    }

    @Transactional(readOnly = true)
    public List<LinhaEmissao> emissoesRecentes(int limite) {
        return emitidas.recentes(PageRequest.of(0, limite)).stream()
                .map(e -> new LinhaEmissao(fmt.dataHora(e.getDataHora()),
                        e.getFuncionario() != null ? e.getFuncionario().etiqueta()
                                : e.getUtilizador() != null ? e.getUtilizador().getNome() + " (gestão)" : "—",
                        e.getUtente().getNome(), e.getUtente().getQuarto()))
                .toList();
    }
}

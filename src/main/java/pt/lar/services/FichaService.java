package pt.lar.services;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import pt.lar.models.Horario;
import pt.lar.models.LocalDor;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.MomentoHidratacao;
import pt.lar.models.NivelHidratacao;
import pt.lar.models.QuantidadeRefeicao;
import pt.lar.models.Refeicao;
import pt.lar.models.Registo;
import pt.lar.models.RiscoQueda;
import pt.lar.models.TipoRegisto;
import pt.lar.models.Utente;
import pt.lar.models.UtentePerfil;
import pt.lar.repositories.MedicacaoPlanoRepository;
import pt.lar.repositories.RegistoRepository;
import pt.lar.repositories.UtenteInatividadeRepository;
import pt.lar.repositories.UtenteRepository;
import pt.lar.services.Formatos;
import pt.lar.services.Regras;

/** Monta tudo o que a ficha do utente mostra. */
@Service
@Transactional(readOnly = true)
public class FichaService {

    public enum Painel {
        NENHUM, QUEDA, DOR, MEDICACAO, NOTA, REFEICAO, HIDRATACAO, VIGILANCIA, NAO_TOMOU;

        public static Painel de(String s) {
            if (s == null) return NENHUM;
            try {
                return valueOf(s.toUpperCase());
            } catch (IllegalArgumentException e) {
                return NENHUM;
            }
        }
    }

    /** Mensagem de confirmação. {@code registoId} != null permite Desfazer (e nota, se {@code permiteNota}). */
    public record Mensagem(String texto, Long registoId, boolean permiteNota, String painelRetorno, boolean aviso) {
        public static Mensagem ok(String texto, Registo r, boolean permiteNota, Painel painelRetorno) {
            return new Mensagem(texto, r.getId(), permiteNota, painelRetorno.name().toLowerCase(), false);
        }

        public static Mensagem info(String texto) {
            return new Mensagem(texto, null, false, "nenhum", true);
        }
    }

    public record Aviso(String texto) {}

    /**
     * {@code naoTomou}: "Recusou (não quis)" quando a toma foi registada como não dada; null nos outros casos.
     * {@code mudanca}: aviso sobre esta toma: o que já foi dado hoje antes de a linha mudar (outra dose, ou o medicamento
     * que esta substituiu), ou que o utente estava fora do lar a essa hora.
     * {@code visto}: ver {@link Regras#visto}.
     */
    public record LinhaToma(MedicacaoPlano plano, boolean dada, String horaDada, boolean atraso, String naoTomou,
                            String mudanca, String visto) {}

    public record GrupoToma(Horario horario, String hora, List<LinhaToma> linhas) {}

    /** {@code ocorrencia} (queda, dor ou, com PIN, toma não dada) permite o botão "Nota" na secção Hoje. */
    public record LinhaHoje(Long registoId, boolean ocorrencia, String hora, String texto, String nota) {}

    /** Separadores da ficha: os registos de sempre (por defeito) e "Sobre mim" (só leitura). */
    public enum Aba {
        REGISTOS, SOBRE, SAUDE;

        public static Aba de(String s) {
            if ("sobre".equalsIgnoreCase(s)) return SOBRE;
            return "saude".equalsIgnoreCase(s) ? SAUDE : REGISTOS;
        }
    }

    /** Pequena etiqueta com ícone (comunicação). */
    public record Chip(String icone, String texto) {}

    /**
     * Bloco "Atenção": sempre visível no topo da ficha, sem PIN. {@code preenchido} = false quando o utente ainda não
     * tem perfil (o bloco avisa em vez de mostrar valores por defeito que dariam uma falsa segurança).
     */
    public record Atencao(boolean preenchido, String alergias, String mobilidade, String transferencia, RiscoQueda risco,
                          String textura, String dieta, boolean ajudaAComer, List<Chip> comunicacao, List<String> avisos,
                          String revisto, List<String> avisosAcao, List<String> alertas) {
        public String riscoClasse() {
            return risco == null ? "" : risco.name().toLowerCase();
        }
    }

    /** Uma refeição na lista de escolha: {@code existente} é a quantidade já registada hoje (ou null). */
    public record OpcaoRefeicao(Refeicao refeicao, String etiqueta, String existente) {}

    /**
     * Painel da refeição: a refeição escolhida (a detetada pela hora, ou a que a funcionária escolheu), o que já está
     * registado nela, e o pedido de confirmação quando se vai substituir.
     */
    public record PainelRefeicao(Refeicao escolhida, String etiqueta, String existente, String horaExistente,
                                 QuantidadeRefeicao confirmar, List<OpcaoRefeicao> opcoes) {
        public List<QuantidadeRefeicao> quantidades() {
            return List.of(QuantidadeRefeicao.values());
        }
    }

    /** Um momento na lista de escolha da hidratação: {@code existente} é o nível já registado hoje (ou null). */
    public record OpcaoHidratacao(MomentoHidratacao momento, String etiqueta, String existente) {}

    /**
     * Painel da hidratação: o momento escolhido (o detetado pela hora, ou o que a funcionária escolheu), o que já está
     * registado nele, e o pedido de confirmação quando se vai substituir.
     */
    public record PainelHidratacao(MomentoHidratacao escolhido, String etiqueta, String existente, String horaExistente,
                                   NivelHidratacao confirmar, List<OpcaoHidratacao> opcoes) {
        public List<NivelHidratacao> niveis() {
            return List.of(NivelHidratacao.values());
        }
    }

    /** Tomas do dia de medicação anterior que ficaram sem registo: no topo do painel de medicação (sempre com PIN). */
    public record FaltasAnteriores(String dia, List<TomasEmFaltaService.Falta> linhas) {}

    /** Separador "Sobre mim". */
    public record SobreMim(String tratamento, String gostos) {}

    public record Ficha(Utente utente, List<Aviso> avisos, Registo banho, Painel painel, Mensagem mensagem,
                        List<GrupoToma> grupos, String planoAtualizado, List<LinhaHoje> hoje, Long registoNota,
                        String notaAtual, Aba aba, Atencao atencao, SobreMim sobre,
                        List<SaudeService.CartaoCondicao> saude, String textoRefeicao, PainelRefeicao refeicao,
                        PesoService.Resumo peso, VigilanciaService.Proxima vigilancia, String textoHidratacao,
                        PainelHidratacao hidratacao, String avisoMadrugada,
                        FaltasAnteriores faltasAnteriores, VigilanciaService.AlertaPorConfirmar alertaVigilancia) {
        public List<LocalDor> locaisDor() {
            return List.of(LocalDor.values());
        }
    }

    private static final String ALERGIA_POR_CONFIRMAR = "nas observações da medicação: confirmar com a enfermagem";
    /** Registos que, de madrugada, ainda são da véspera. */
    private static final java.util.Set<TipoRegisto> DIA_DE_MEDICACAO =
            java.util.EnumSet.of(TipoRegisto.TOMA, TipoRegisto.REFEICAO, TipoRegisto.HIDRATACAO);
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM");

    private final UtenteRepository utentes;
    private final RegistoRepository registos;
    private final MedicacaoPlanoRepository planos;
    private final Regras regras;
    private final Formatos fmt;
    private final Clock clock;
    private final pt.lar.config.LarProperties props;
    private final PerfilService perfis;
    private final SaudeService saudeService;
    private final RefeicaoService refeicoes;
    private final PesoService pesos;
    private final VigilanciaService vigilanciaService;
    private final HidratacaoService hidratacaoService;
    private final TomasEmFaltaService tomasEmFalta;
    private final UtenteInatividadeRepository inatividades;

    public FichaService(UtenteRepository utentes, RegistoRepository registos, MedicacaoPlanoRepository planos,
                        Regras regras, Formatos fmt, Clock clock, pt.lar.config.LarProperties props,
                        PerfilService perfis, SaudeService saudeService, RefeicaoService refeicoes, PesoService pesos,
                        VigilanciaService vigilanciaService, HidratacaoService hidratacaoService,
                        TomasEmFaltaService tomasEmFalta, UtenteInatividadeRepository inatividades) {
        this.inatividades = inatividades;
        this.tomasEmFalta = tomasEmFalta;
        this.hidratacaoService = hidratacaoService;
        this.vigilanciaService = vigilanciaService;
        this.refeicoes = refeicoes;
        this.pesos = pesos;
        this.perfis = perfis;
        this.saudeService = saudeService;
        this.utentes = utentes;
        this.registos = registos;
        this.planos = planos;
        this.regras = regras;
        this.fmt = fmt;
        this.clock = clock;
        this.props = props;
    }

    public Ficha montar(Long utenteId, Painel painel, Mensagem mensagem, Long registoNota) {
        return montar(utenteId, painel, mensagem, registoNota, Aba.REGISTOS);
    }

    public Ficha montar(Long utenteId, Painel painel, Mensagem mensagem, Long registoNota, Aba aba) {
        return montar(utenteId, painel, mensagem, registoNota, aba, false);
    }

    /**
     * {@code comSessao}: há uma funcionária com sessão de PIN. Sem sessão a ficha não tem nada de medicação:
     * nem o painel, nem o plano, nem o nome dos medicamentos na secção "Hoje".
     */
    public Ficha montar(Long utenteId, Painel painel, Mensagem mensagem, Long registoNota, Aba aba, boolean comSessao) {
        return montar(utenteId, painel, mensagem, registoNota, aba, comSessao, (Refeicao) null, (QuantidadeRefeicao) null);
    }

    /**
     * Com o painel da refeição: {@code refeicaoEscolhida} (null = a detetada pela hora), {@code confirmar} (a quantidade
     * a confirmar quando já existe registo).
     */
    public Ficha montar(Long utenteId, Painel painel, Mensagem mensagem, Long registoNota, Aba aba, boolean comSessao,
                        Refeicao refeicaoEscolhida, QuantidadeRefeicao confirmar) {
        return montar(utenteId, painel, mensagem, registoNota, aba, comSessao, refeicaoEscolhida, confirmar, null, null);
    }

    /** Com o painel da hidratação: {@code momentoEscolhido} (null = o detetado pela hora) e {@code nivelConfirmar}. */
    public Ficha montar(Long utenteId, Painel painel, Mensagem mensagem, Long registoNota, Aba aba, boolean comSessao,
                        MomentoHidratacao momentoEscolhido, NivelHidratacao nivelConfirmar) {
        return montar(utenteId, painel, mensagem, registoNota, aba, comSessao, null, null, momentoEscolhido, nivelConfirmar);
    }

    private Ficha montar(Long utenteId, Painel painel, Mensagem mensagem, Long registoNota, Aba aba, boolean comSessao,
                         Refeicao refeicaoEscolhida, QuantidadeRefeicao confirmar,
                         MomentoHidratacao momentoEscolhido, NivelHidratacao nivelConfirmar) {
        if ((painel == Painel.MEDICACAO || painel == Painel.NAO_TOMOU) && !comSessao) painel = Painel.NENHUM;
        if (aba == Aba.SAUDE && !comSessao) aba = Aba.REGISTOS;   // a Saúde nunca se mostra sem sessão de PIN
        if (aba != Aba.REGISTOS) painel = Painel.NENHUM;          // "Sobre mim" e "Saúde" são só leitura: sem painéis
        Utente utente = utentes.findById(utenteId).filter(Utente::isAtivo)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Instant agora = clock.instant();

        List<Aviso> avisos = registos.ocorrenciasDoUtenteDesde(utenteId, regras.limiteOcorrencia(agora)).stream()
                .map(r -> new Aviso(textoAviso(r)))
                .toList();

        // Tomas, refeições e hidratação têm o seu próprio dia (até às 05:00 ainda é a véspera). A secção «Hoje» é do dia
        // civil: junta as da véspera registadas já depois da meia-noite, e deixa de fora as registadas ontem.
        LocalDate hojeCivil = regras.diaDe(agora);
        LocalDate diaMedicacao = regras.diaDaMedicacao(agora);
        List<Registo> daVespera = registos.findByUtenteIdAndDiaAndAnuladoFalseOrderByDataHoraAsc(utenteId, hojeCivil.minusDays(1))
                .stream().filter(r -> DIA_DE_MEDICACAO.contains(r.getTipo())).toList();
        List<Registo> doDia = new ArrayList<>(registos.findByUtenteIdAndDiaAndAnuladoFalseOrderByDataHoraAsc(utenteId, hojeCivil));
        List<Registo> deTrabalho = diaMedicacao.equals(hojeCivil) ? List.copyOf(doDia) : daVespera;
        daVespera.stream().filter(r -> regras.diaDe(r.getDataHora()).equals(hojeCivil)).forEach(doDia::add);
        doDia.sort(Comparator.comparing(Registo::getDataHora));
        Registo banho = doDia.stream().filter(r -> r.getTipo() == TipoRegisto.BANHO).findFirst().orElse(null);
        Map<Long, Registo> tomasRegistadas = new HashMap<>();
        for (Registo r : deTrabalho) {
            if (r.getTipo() == TipoRegisto.TOMA && r.getMedicacaoPlano() != null) {
                tomasRegistadas.put(r.getMedicacaoPlano().getId(), r);
            }
        }

        List<MedicacaoPlano> plano = comSessao ? planos.findAtivosDoUtente(utenteId) : List.of();
        Map<Horario, List<LinhaToma>> porHorario = new EnumMap<>(Horario.class);
        for (MedicacaoPlano p : plano) {
            Registo r = tomasRegistadas.get(p.getId());
            boolean dada = r != null && !r.isTomaNaoDada();
            Instant prevista = regras.instanteDaToma(p.getHorario(), diaMedicacao);
            boolean estavaFora = r == null && !prevista.isAfter(agora) && inatividades.utentesForaEm(prevista).contains(utenteId);
            String mudanca = mudanca(p, r, tomasRegistadas);
            if (mudanca == null && estavaFora) {
                mudanca = "Estava fora do lar às " + fmt.hora(prevista) + ": confirmar com a enfermagem antes de dar";
            }
            porHorario.computeIfAbsent(p.getHorario(), h -> new ArrayList<>()).add(new LinhaToma(
                    p, dada, r == null ? null : fmt.hora(r.getDataHora()), regras.emAtraso(p, r != null, agora) && !estavaFora,
                    r != null && !dada ? r.getMotivo().texto() : null, mudanca,
                    regras.visto(p, diaMedicacao)));
        }
        List<GrupoToma> grupos = porHorario.entrySet().stream()
                .map(e -> new GrupoToma(e.getKey(), props.horaDe(e.getKey()).toString(), e.getValue()))
                .toList();

        List<LinhaHoje> hoje = new ArrayList<>();
        for (int i = doDia.size() - 1; i >= 0; i--) {
            Registo r = doDia.get(i);
            String texto = textoHoje(r, comSessao);
            if (texto == null) continue;                  // p. ex. o peso: não aparece nas vistas normais
            hoje.add(new LinhaHoje(r.getId(), r.getTipo().isOcorrencia() || (comSessao && r.isTomaNaoDada()),
                    fmt.hora(r.getDataHora()), texto, r.getTipo() == TipoRegisto.TOMA && !comSessao ? null : r.getNota()));
        }

        // Refeição: o botão mostra «Almoço: Metade» se a refeição de agora já está registada; o painel abre na detetada
        Refeicao detetada = refeicoes.atual(agora);
        Map<Refeicao, Registo> refeicoesDeHoje = new EnumMap<>(Refeicao.class);
        for (Registo r : deTrabalho) if (r.getTipo() == TipoRegisto.REFEICAO && r.getRefeicao() != null) refeicoesDeHoje.put(r.getRefeicao(), r);
        Registo daDetetada = refeicoesDeHoje.get(detetada);
        String textoRefeicao = daDetetada == null ? null : RefeicaoService.texto(daDetetada);
        // Hidratação: o botão mostra «Hidratação tarde: 2 (Razoável)» se o momento de agora já está registado
        MomentoHidratacao momentoAtual = hidratacaoService.atual(agora);
        Map<MomentoHidratacao, Registo> hidratacoesDeHoje = new EnumMap<>(MomentoHidratacao.class);
        for (Registo r : deTrabalho) if (r.getTipo() == TipoRegisto.HIDRATACAO && r.getMomento() != null) hidratacoesDeHoje.put(r.getMomento(), r);
        Registo daAtual = hidratacoesDeHoje.get(momentoAtual);
        String textoHidratacao = daAtual == null ? null : HidratacaoService.textoCurto(daAtual);
        PainelHidratacao painelHidratacao = null;
        if (painel == Painel.HIDRATACAO) {
            MomentoHidratacao escolhido = momentoEscolhido != null ? momentoEscolhido : momentoAtual;
            Registo existente = hidratacoesDeHoje.get(escolhido);
            List<OpcaoHidratacao> opcoes = new ArrayList<>();
            for (MomentoHidratacao m : MomentoHidratacao.values()) {
                Registo x = hidratacoesDeHoje.get(m);
                opcoes.add(new OpcaoHidratacao(m, m.getEtiqueta(), x == null ? null
                        : NivelHidratacao.de(x.getDetalhe()).map(n -> n.getValor() + " · " + n.getEtiqueta()).orElse(null)));
            }
            painelHidratacao = new PainelHidratacao(escolhido, escolhido.getEtiqueta(),
                    existente == null ? null : NivelHidratacao.de(existente.getDetalhe()).map(n -> n.getValor() + " (" + n.getEtiqueta() + ")").orElse(null),
                    existente == null ? null : fmt.hora(existente.getDataHora()), existente == null ? null : nivelConfirmar, opcoes);
        }
        // Vigilância pós-queda: a próxima verificação aparece no aviso da queda; o painel só abre se houver uma pendente
        VigilanciaService.Proxima proximaVigilancia = vigilanciaService.proxima(utenteId).orElse(null);
        if (painel == Painel.VIGILANCIA && (proximaVigilancia == null || !comSessao)) painel = Painel.NENHUM;
        PainelRefeicao painelRefeicao = null;
        if (painel == Painel.REFEICAO) {
            Refeicao escolhida = refeicaoEscolhida != null ? refeicaoEscolhida : detetada;
            Registo existente = refeicoesDeHoje.get(escolhida);
            List<OpcaoRefeicao> opcoes = new ArrayList<>();
            for (Refeicao r : Refeicao.values()) {
                Registo x = refeicoesDeHoje.get(r);
                opcoes.add(new OpcaoRefeicao(r, r.getEtiqueta(), x == null ? null
                        : QuantidadeRefeicao.de(x.getDetalhe()).map(QuantidadeRefeicao::getEtiqueta).orElse(null)));
            }
            painelRefeicao = new PainelRefeicao(escolhida, escolhida.getEtiqueta(),
                    existente == null ? null : QuantidadeRefeicao.de(existente.getDetalhe()).map(QuantidadeRefeicao::getEtiqueta).orElse(null),
                    existente == null ? null : fmt.hora(existente.getDataHora()), existente == null ? null : confirmar, opcoes);
        }

        // Painel de nota: pré-preenche com a nota existente (a funcionária pode editar mais tarde).
        String notaAtual = null;
        if (painel == Painel.NOTA && registoNota != null) {
            notaAtual = registos.findById(registoNota)
                    .filter(r -> !r.isAnulado() && r.getUtente().getId().equals(utenteId))
                    .map(Registo::getNota).orElse(null);
        }

        Optional<UtentePerfil> perfil = perfis.obter(utenteId);
        // Avisos de atuação das condições (sem o nome da condição): aparecem sem PIN. Os nomes só existem na aba Saúde.
        List<String> avisosAcao = saudeService.avisosDeAtuacao(utenteId);
        // Alertas (sem diagnósticos, sem medicamentos): aparecem no bloco Atenção, nunca na grelha
        List<String> alertas = new ArrayList<>();
        if (refeicoes.comePouco(utenteId)) alertas.add(RefeicaoService.ALERTA_COME_POUCO);
        if (pesos.perdaDePeso(utenteId)) alertas.add(PesoService.ALERTA_PERDA);
        // Alergia só nas observações da medicação: avisa-se sem PIN, mas sem mostrar o texto (pode ter medicamentos)
        boolean alergiaNoPlano = !AlergiasNoPlano.porPassar(perfil.map(UtentePerfil::getAlergias).orElse(null),
                planos.findAtivosDoUtente(utenteId)).isEmpty();
        if (alergiaNoPlano && perfil.isEmpty()) alertas.add("Alergia — " + ALERGIA_POR_CONFIRMAR);
        Atencao atencao = perfil.map(p -> atencao(p, avisosAcao, alertas, alergiaNoPlano)).orElse(new Atencao(false, null, null, null, null, null, null,
                false, List.of(), List.of(), null, avisosAcao, alertas));
        SobreMim sobre = perfil.map(p -> new SobreMim(p.getTratamento(), p.getGostos())).orElse(new SobreMim(null, null));

        return new Ficha(utente, avisos, banho, painel, mensagem, grupos, textoPlanoAtualizado(plano), hoje,
                registoNota, notaAtual, aba, atencao, sobre,
                aba == Aba.SAUDE ? saudeService.cartoes(utenteId) : null, textoRefeicao, painelRefeicao,
                aba == Aba.SAUDE ? pesos.resumo(utenteId).orElse(null) : null, proximaVigilancia,
                textoHidratacao, painelHidratacao, diaMedicacao.equals(hojeCivil) ? null
                        : "Até às " + props.medicacao().inicioDia() + " ainda conta para ontem ("
                                + DIA.format(diaMedicacao) + ").",
                painel == Painel.MEDICACAO ? faltasAnteriores(utenteId) : null,
                vigilanciaService.alertaPorConfirmar(utenteId).orElse(null));
    }

    private String mudanca(MedicacaoPlano p, Registo r, Map<Long, Registo> tomasRegistadas) {
        if (r != null) return r.getDescricao().equals(p.descricao()) ? null : "Registado como: " + r.getDescricao();
        for (Long id = p.getSubstituiId(); id != null; id = planos.findById(id).map(MedicacaoPlano::getSubstituiId).orElse(null)) {
            Registo anterior = tomasRegistadas.get(id);
            if (anterior != null && !anterior.isTomaNaoDada()) {
                return "Substitui " + anterior.getDescricao() + ", já dado às " + fmt.hora(anterior.getDataHora());
            }
        }
        return null;
    }

    private FaltasAnteriores faltasAnteriores(Long utenteId) {
        LocalDate dia = tomasEmFalta.ultimoDiaFechado();
        List<TomasEmFaltaService.Falta> linhas = tomasEmFalta.doDia(dia, utenteId);
        return linhas.isEmpty() ? null : new FaltasAnteriores(DIA.format(dia), linhas);
    }

    private Atencao atencao(UtentePerfil p, List<String> avisosAcao, List<String> alertas, boolean alergiaNoPlano) {
        String alergias = !alergiaNoPlano ? p.getAlergias()
                : (p.getAlergias() == null ? "Há uma " : p.getAlergias() + " · e outra ") + ALERGIA_POR_CONFIRMAR;
        List<Chip> comunicacao = new ArrayList<>();
        if (p.isOuveMalEsq()) comunicacao.add(new Chip("ouvido", "Ouve mal (esq.)"));
        if (p.isOuveMalDir()) comunicacao.add(new Chip("ouvido", "Ouve mal (dir.)"));
        if (p.isProteseAuditiva()) comunicacao.add(new Chip("ouvido", "Prótese auditiva"));
        if (p.isUsaOculos()) comunicacao.add(new Chip("oculos", "Óculos"));
        if (p.isProteseDentaria()) comunicacao.add(new Chip("dentes", "Prótese dentária"));
        if (p.isDesorientado()) comunicacao.add(new Chip("desorientado", "Desorientado"));
        String transferencia = p.getTransferencia() == null ? null
                : (p.getTransferencia() == 1 ? "1 pessoa" : p.getTransferencia() + " pessoas");
        String revisto = "Revisto em " + fmt.data(p.getRevistoEm())
                + (p.getRevistoPor() != null ? " por " + p.getRevistoPor().getNome() : "");
        return new Atencao(true, alergias, p.getMobilidade().getEtiqueta(), transferencia, p.getRiscoQueda(),
                p.getTextura().getEtiqueta(), p.getDieta(), p.isAjudaAComer(), comunicacao,
                p.getAvisos() == null ? List.of() : List.of(p.getAvisos()), revisto, avisosAcao, alertas);
    }

    private String textoAviso(Registo r) {
        String quando = fmt.ha(r.getDataHora());
        if (r.getTipo() == TipoRegisto.QUEDA) {
            return "Queda " + quando + " — " + ("COM_LESAO".equals(r.getDetalhe()) ? "com lesão" : "sem lesão");
        }
        return "Dor / mal-estar " + quando + " — " + localDor(r).toLowerCase();
    }

    private String textoHoje(Registo r, boolean comSessao) {
        return switch (r.getTipo()) {
            case BANHO -> "Banho";
            case QUEDA -> "Queda — " + ("COM_LESAO".equals(r.getDetalhe()) ? "com lesão" : "sem lesão");
            case DOR -> "Dor / mal-estar — " + localDor(r).toLowerCase();
            case TOMA -> !comSessao ? (r.isTomaNaoDada() ? "Medicação não tomada" : "Medicação dada")
                    : "Medicação: " + r.getDescricao() + (r.isTomaNaoDada() ? " — " + r.getMotivo().texto().toLowerCase() : "");
            case REFEICAO -> RefeicaoService.texto(r);
            case HIDRATACAO -> HidratacaoService.texto(r);
            case PESO -> comSessao ? "Peso registado" : null;     // o valor nunca aparece aqui; só na Saúde
            case VIGILANCIA -> r.getDescricao();                    // só «Vigilância 1 de 4»: as respostas ficam no admin
        };
    }

    private String localDor(Registo r) {
        return LocalDor.de(r.getDetalhe()).map(LocalDor::getEtiqueta).orElse("outro");
    }

    private String textoPlanoAtualizado(List<MedicacaoPlano> plano) {
        return plano.stream().max(Comparator.comparing(MedicacaoPlano::getAtualizadoEm))
                .map(p -> "Plano atualizado em " + fmt.data(p.getAtualizadoEm())
                        + (p.getAtualizadoPor() != null ? " por " + p.getAtualizadoPor().getNome() : ""))
                .orElse("Sem medicação prescrita.");
    }
}

package pt.lar.services;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import pt.lar.models.Mobilidade;
import pt.lar.models.RiscoQueda;
import pt.lar.models.TexturaAlimentar;
import pt.lar.models.UtentePerfil;
import pt.lar.models.UtentePerfilAuditoria;
import pt.lar.models.UtilizadorGestao;
import pt.lar.repositories.UtentePerfilAuditoriaRepository;
import pt.lar.repositories.UtentePerfilRepository;
import pt.lar.repositories.UtenteRepository;

/**
 * Perfil de atenção e "Sobre mim". Edição só no /admin: cada gravação atualiza "revisto em / por" e guarda uma
 * versão completa na auditoria (como no plano de medicação).
 */
@Service
public class PerfilService {

    /** Dados editáveis. Os textos vazios são guardados como nulos. */
    public record Dados(String alergias, Mobilidade mobilidade, Integer transferencia, RiscoQueda riscoQueda,
                        TexturaAlimentar textura, String dieta, boolean ajudaAComer,
                        boolean ouveMalEsq, boolean ouveMalDir, boolean usaOculos, boolean proteseAuditiva,
                        boolean proteseDentaria, boolean desorientado, String avisos,
                        String tratamento, String gostos) {

        public static Dados padrao() {
            return new Dados(null, Mobilidade.AUTONOMO, null, RiscoQueda.BAIXO, TexturaAlimentar.NORMAL, null, false,
                    false, false, false, false, false, false, null, null, null);
        }

        /** Como se grava: textos vazios a nulo e valores em falta ou inválidos no valor por defeito. */
        Dados limpos() {
            return new Dados(limpar(alergias), mobilidade == null ? Mobilidade.AUTONOMO : mobilidade,
                    transferencia != null && (transferencia == 1 || transferencia == 2) ? transferencia : null,
                    riscoQueda == null ? RiscoQueda.BAIXO : riscoQueda, textura == null ? TexturaAlimentar.NORMAL : textura,
                    limpar(dieta), ajudaAComer, ouveMalEsq, ouveMalDir, usaOculos, proteseAuditiva, proteseDentaria,
                    desorientado, limpar(avisos), limpar(tratamento), limpar(gostos));
        }

        static Dados de(UtentePerfil p) {
            return new Dados(p.getAlergias(), p.getMobilidade(), p.getTransferencia(), p.getRiscoQueda(), p.getTextura(),
                    p.getDieta(), p.isAjudaAComer(), p.isOuveMalEsq(), p.isOuveMalDir(), p.isUsaOculos(),
                    p.isProteseAuditiva(), p.isProteseDentaria(), p.isDesorientado(), p.getAvisos(),
                    p.getTratamento(), p.getGostos());
        }
    }

    /** O perfil tal como se abre para editar. {@code versao}: a última gravação que lá está (0 = ainda sem perfil). */
    public record Aberto(Dados dados, long versao) {}

    /**
     * Outra pessoa gravou o perfil depois de este formulário ser aberto. Nada foi gravado. {@code juntos} é o que
     * deve voltar ao formulário: as alterações de ambos.
     */
    public static class PerfilMudouException extends RuntimeException {
        private final transient Dados juntos;
        private final long versao;
        private final transient List<Versao> entretanto;
        private final transient List<String> aceites;
        private final transient List<String> porDecidir;

        PerfilMudouException(Dados juntos, long versao, List<Versao> entretanto, List<String> aceites, List<String> porDecidir) {
            super("O perfil mudou depois de aberto.");
            this.juntos = juntos;
            this.versao = versao;
            this.entretanto = entretanto;
            this.aceites = aceites;
            this.porDecidir = porDecidir;
        }

        public Dados juntos() { return juntos; }
        public long versao() { return versao; }
        /** Gravações feitas entretanto, da mais recente para a mais antiga. */
        public List<Versao> entretanto() { return entretanto; }
        /** Campos que só a outra pessoa mudou: já estão no formulário. */
        public List<String> aceites() { return aceites; }
        /** Campos que os dois mudaram. */
        public List<String> porDecidir() { return porDecidir; }
    }

    /** Uma versão do perfil, para o histórico de alterações no admin. */
    public record Versao(long id, Instant quando, String quem, List<String> alteracoes) {}

    private static final Map<String, String> ROTULOS = new LinkedHashMap<>();
    static {
        ROTULOS.put("alergias", "Alergias");
        ROTULOS.put("mobilidade", "Mobilidade");
        ROTULOS.put("transferencia", "Transferência");
        ROTULOS.put("riscoQueda", "Risco de queda");
        ROTULOS.put("textura", "Textura");
        ROTULOS.put("dieta", "Dieta");
        ROTULOS.put("ajudaAComer", "Precisa de ajuda a comer");
        ROTULOS.put("ouveMalEsq", "Ouve mal (esq.)");
        ROTULOS.put("ouveMalDir", "Ouve mal (dir.)");
        ROTULOS.put("usaOculos", "Óculos");
        ROTULOS.put("proteseAuditiva", "Prótese auditiva");
        ROTULOS.put("proteseDentaria", "Prótese dentária");
        ROTULOS.put("desorientado", "Desorientado");
        ROTULOS.put("avisos", "Avisos especiais");
        ROTULOS.put("tratamento", "Como gosta de ser tratado");
        ROTULOS.put("gostos", "Gostos e temas de conversa");
    }

    private final UtentePerfilRepository perfis;
    private final UtenteRepository utentes;
    private final UtentePerfilAuditoriaRepository auditoria;
    private final ObjectMapper json;
    private final Clock clock;

    public PerfilService(UtentePerfilRepository perfis, UtentePerfilAuditoriaRepository auditoria, UtenteRepository utentes,
                         ObjectMapper json, Clock clock) {
        this.utentes = utentes;
        this.perfis = perfis;
        this.auditoria = auditoria;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<UtentePerfil> obter(Long utenteId) {
        return perfis.findWithRevistoPorByUtenteId(utenteId);
    }

    /** Dados atuais, ou os valores por defeito se o utente ainda não tem perfil. */
    @Transactional(readOnly = true)
    public Dados dadosOuPadrao(Long utenteId) {
        return obter(utenteId).map(Dados::de).orElse(Dados.padrao());
    }

    /** Para o formulário. A versão lê-se primeiro: se alguém gravar a meio, o aviso aparece a mais, nunca a menos. */
    @Transactional(readOnly = true)
    public Aberto abrir(Long utenteId) {
        long versao = versaoAtual(utenteId);
        return new Aberto(dadosOuPadrao(utenteId), versao);
    }

    /**
     * Grava o que veio do formulário aberto na versão {@code lida}. Se entretanto outra pessoa gravou, não grava nada e
     * lança {@link PerfilMudouException} com as alterações de ambos, para rever.
     */
    @Transactional
    public UtentePerfil guardar(Long utenteId, Dados d, UtilizadorGestao autor, long lida) {
        utentes.bloquear(utenteId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        long atual = versaoAtual(utenteId);
        if (atual != lida) {
            JsonNode meu = arvore(d.limpos());
            JsonNode gravado = arvore(dadosOuPadrao(utenteId));
            if (!diferentes(meu, gravado).isEmpty()) throw juntar(utenteId, lida, atual, meu, gravado);
        }
        return guardar(utenteId, d, autor);
    }

    private long versaoAtual(Long utenteId) {
        return auditoria.findFirstByUtenteIdOrderByIdDesc(utenteId).map(UtentePerfilAuditoria::getId).orElse(0L);
    }

    /**
     * Junta as duas edições a partir do que estava no formulário quando se abriu: o que só a outra pessoa mudou entra;
     * o que só eu mudei fica; se mudámos os dois, fica o meu e avisa-se, exceto nas alergias, que ficam todas.
     */
    private PerfilMudouException juntar(Long utenteId, long lida, long atual, JsonNode meu, JsonNode gravado) {
        JsonNode aberto = auditoria.findByIdAndUtenteId(lida, utenteId).map(a -> ler(a.getSnapshotJson()))
                .orElseGet(() -> arvore(Dados.padrao()));
        ObjectNode juntos = meu.deepCopy();
        List<String> aceites = new ArrayList<>();
        List<String> porDecidir = new ArrayList<>();
        for (String campo : diferentes(meu, gravado)) {
            JsonNode antes = aberto.path(campo);
            JsonNode deles = gravado.path(campo);
            if (igual(antes, deles)) continue;                              // só eu mudei
            String rotulo = ROTULOS.get(campo);
            if (igual(antes, meu.path(campo))) {
                juntos.set(campo, deles);
                aceites.add(rotulo + ": " + formatar(campo, antes) + " → " + formatar(campo, deles));
                continue;
            }
            String valores = rotulo + ": entretanto foi gravado " + formatar(campo, deles) + " e aqui estava "
                    + formatar(campo, meu.path(campo)) + ". ";
            if (campo.equals("alergias")) {
                juntos.put(campo, juntarAlergias(texto(deles), texto(meu.path(campo))));
                porDecidir.add(valores + "Ficaram todas no formulário.");
            } else {
                porDecidir.add(valores + "Ficou no formulário o que estava aqui.");
            }
        }
        List<Versao> entretanto = historico(utenteId).stream().filter(v -> v.id() > lida).toList();
        try {
            return new PerfilMudouException(json.treeToValue(juntos, Dados.class), atual, entretanto, aceites, porDecidir);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** As gravadas mais as minhas que lá faltam: na dúvida fica a mais, nunca a menos. */
    static String juntarAlergias(String gravadas, String minhas) {
        List<String> r = new ArrayList<>(alergias(gravadas));
        for (String a : alergias(minhas)) {
            if (r.stream().noneMatch(a::equalsIgnoreCase)) r.add(a);
        }
        return r.isEmpty() ? null : String.join(", ", r);
    }

    /** Separa por vírgula ou ponto e vírgula, exceto dentro de parênteses. */
    private static List<String> alergias(String s) {
        if (s == null) return List.of();
        return Arrays.stream(s.split("[,;](?![^(]*\\))")).map(String::strip).filter(a -> !a.isEmpty()).toList();
    }

    private static String texto(JsonNode v) {
        return v.isMissingNode() || v.isNull() ? null : v.asText();
    }

    /** O browser envia as quebras de linha como CRLF: só isso não é uma alteração. */
    private static boolean igual(JsonNode a, JsonNode b) {
        if (a.isTextual() && b.isTextual()) {
            return a.asText().replace("\r\n", "\n").equals(b.asText().replace("\r\n", "\n"));
        }
        return a.equals(b);
    }

    private static List<String> diferentes(JsonNode a, JsonNode b) {
        return ROTULOS.keySet().stream().filter(c -> !igual(a.path(c), b.path(c))).toList();
    }

    /** Sem controlo de versão: só para a demo e para quem não parte de um formulário aberto. */
    @Transactional
    public UtentePerfil guardar(Long utenteId, Dados d, UtilizadorGestao autor) {
        return guardar(utenteId, d, autor, clock.instant());
    }

    /** {@code quando} permite à demo gerar revisões antigas. */
    @Transactional
    public UtentePerfil guardar(Long utenteId, Dados d, UtilizadorGestao autor, Instant quando) {
        UtentePerfil p = perfis.findById(utenteId).orElseGet(() -> new UtentePerfil(utenteId));
        Dados l = d.limpos();
        p.setAlergias(l.alergias());
        p.setMobilidade(l.mobilidade());
        p.setTransferencia(l.transferencia());
        p.setRiscoQueda(l.riscoQueda());
        p.setTextura(l.textura());
        p.setDieta(l.dieta());
        p.setAjudaAComer(l.ajudaAComer());
        p.setOuveMalEsq(l.ouveMalEsq());
        p.setOuveMalDir(l.ouveMalDir());
        p.setUsaOculos(l.usaOculos());
        p.setProteseAuditiva(l.proteseAuditiva());
        p.setProteseDentaria(l.proteseDentaria());
        p.setDesorientado(l.desorientado());
        p.setAvisos(l.avisos());
        p.setTratamento(l.tratamento());
        p.setGostos(l.gostos());
        p.setRevistoEm(quando);
        p.setRevistoPor(autor);
        p = perfis.save(p);
        auditoria.save(new UtentePerfilAuditoria(utenteId, arvore(l).toString(), quando, autor));
        return p;
    }

    /** Versões do perfil, da mais recente para a mais antiga, cada uma com o que mudou face à anterior. */
    @Transactional(readOnly = true)
    public List<Versao> historico(Long utenteId) {
        List<UtentePerfilAuditoria> versoes = auditoria.doUtente(utenteId);
        List<Versao> resultado = new ArrayList<>();
        JsonNode anterior = null;
        for (UtentePerfilAuditoria a : versoes) {
            JsonNode atual = ler(a.getSnapshotJson());
            resultado.add(new Versao(a.getId(), a.getAlteradoEm(), a.getAlteradoPor() == null ? "—" : a.getAlteradoPor().getNome(),
                    diferencas(anterior, atual)));
            anterior = atual;
        }
        Collections.reverse(resultado);
        return resultado;
    }

    private List<String> diferencas(JsonNode antes, JsonNode depois) {
        if (antes == null) return List.of("Perfil criado");
        List<String> mudancas = new ArrayList<>();
        for (String campo : diferentes(antes, depois)) {
            mudancas.add(ROTULOS.get(campo) + ": " + formatar(campo, antes.path(campo)) + " → " + formatar(campo, depois.path(campo)));
        }
        return mudancas.isEmpty() ? List.of("Revisto, sem alterações") : mudancas;
    }

    private String formatar(String chave, JsonNode v) {
        if (v.isMissingNode() || v.isNull()) return "—";
        if (v.isBoolean()) return v.asBoolean() ? "sim" : "não";
        return switch (chave) {
            case "mobilidade" -> Mobilidade.valueOf(v.asText()).getEtiqueta();
            case "riscoQueda" -> RiscoQueda.valueOf(v.asText()).getEtiqueta();
            case "textura" -> TexturaAlimentar.valueOf(v.asText()).getEtiqueta();
            case "transferencia" -> v.asInt() == 1 ? "1 pessoa" : v.asInt() + " pessoas";
            default -> "«" + v.asText() + "»";
        };
    }

    /** Os nomes dos campos são os de {@link Dados} (e os das chaves de ROTULOS). */
    private ObjectNode arvore(Dados d) {
        return json.valueToTree(d);
    }

    private JsonNode ler(String s) {
        try {
            return json.readTree(s);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String limpar(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}

package pt.lar.services;

import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import pt.lar.models.MedicacaoPlano;

/**
 * Alergias escritas nas observações da medicação e que não estão no perfil de atenção. O sítio certo é o perfil, mas
 * nunca se pode dizer «sem alergias» quando há uma escrita noutro lado.
 */
final class AlergiasNoPlano {

    /** «Sem alergias conhecidas», «nega alergias», «não tem história de alergias»: não é uma alergia. */
    private static final Pattern NEGACAO = Pattern.compile("\\b(sem|nega|nenhuma|nao tem|nao ha)( \\w+){0,3}? alerg\\w*");
    private static final Pattern ALERGIA = Pattern.compile("\\balerg\\w*");

    private AlergiasNoPlano() {}

    /** As observações (tal como estão escritas) que falam de uma alergia ausente do perfil. */
    static List<String> porPassar(String alergiasDoPerfil, List<MedicacaoPlano> plano) {
        return nasObservacoes(alergiasDoPerfil, plano.stream().map(MedicacaoPlano::getObservacoes));
    }

    static List<String> nasObservacoes(String alergiasDoPerfil, Stream<String> observacoes) {
        return observacoes.filter(Objects::nonNull)
                .filter(o -> falta(alergiasDoPerfil, o)).distinct().toList();
    }

    private static boolean falta(String alergiasDoPerfil, String observacoes) {
        String obs = NEGACAO.matcher(MedicacaoPlano.chave(observacoes)).replaceAll(" ");
        Matcher m = ALERGIA.matcher(obs);
        if (!m.find()) return false;
        List<String> doPerfil = List.of(MedicacaoPlano.chave(alergiasDoPerfil == null ? "" : alergiasDoPerfil).split(" "));
        List<String> palavras = List.of(obs.substring(m.end()).strip().split(" ")).stream().filter(p -> p.length() > 3).toList();
        return palavras.isEmpty() || !doPerfil.containsAll(palavras);     // na dúvida, mostra-se
    }
}

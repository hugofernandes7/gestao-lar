package pt.lar.models;

import java.util.Optional;

/** Motivos de uma toma recusada ou não dada. O motivo escolhido define o resultado (um só toque). */
public enum MotivoToma {
    NAO_QUIS(ResultadoToma.RECUSOU, "Não quis"),
    CUSPIU(ResultadoToma.RECUSOU, "Cuspiu"),
    RECUSOU_OUTRO(ResultadoToma.RECUSOU, "Outro motivo"),
    NAO_ENGOLE(ResultadoToma.NAO_DADA, "Não consegue engolir"),
    VOMITOS(ResultadoToma.NAO_DADA, "Vómitos"),
    A_DORMIR(ResultadoToma.NAO_DADA, "A dormir"),
    AUSENTE(ResultadoToma.NAO_DADA, "Ausente do lar"),
    SEM_MEDICAMENTO(ResultadoToma.NAO_DADA, "Falta o medicamento"),
    INDICACAO(ResultadoToma.NAO_DADA, "Indicação clínica"),
    NAO_DADA_OUTRO(ResultadoToma.NAO_DADA, "Outro motivo");

    private final ResultadoToma resultado;
    private final String etiqueta;

    MotivoToma(ResultadoToma resultado, String etiqueta) {
        this.resultado = resultado;
        this.etiqueta = etiqueta;
    }

    public ResultadoToma getResultado() {
        return resultado;
    }

    public String getEtiqueta() {
        return etiqueta;
    }

    /** «Outro motivo» só diz alguma coisa com uma nota: o tablet abre-a logo. */
    public boolean isOutro() {
        return this == RECUSOU_OUTRO || this == NAO_DADA_OUTRO;
    }

    /** "Recusou (não quis)" */
    public String texto() {
        return resultado.getEtiqueta() + " (" + etiqueta.toLowerCase() + ")";
    }

    public static Optional<MotivoToma> de(String nome) {
        for (MotivoToma m : values()) {
            if (m.name().equals(nome)) return Optional.of(m);
        }
        return Optional.empty();
    }
}

package pt.lar.models;

import java.util.Arrays;
import java.util.List;

/** Porque é que uma toma não aconteceu. Uma toma dada não tem resultado (detalhe nulo). */
public enum ResultadoToma {
    RECUSOU("Recusou"), NAO_DADA("Não dada");

    private final String etiqueta;

    ResultadoToma(String etiqueta) {
        this.etiqueta = etiqueta;
    }

    public String getEtiqueta() {
        return etiqueta;
    }

    public List<MotivoToma> getMotivos() {
        return Arrays.stream(MotivoToma.values()).filter(m -> m.getResultado() == this).toList();
    }
}

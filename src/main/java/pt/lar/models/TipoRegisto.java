package pt.lar.models;

public enum TipoRegisto {
    BANHO("Banho"), QUEDA("Queda"), DOR("Dor / mal-estar"), TOMA("Medicação"), REFEICAO("Refeição"), HIDRATACAO("Hidratação"), PESO("Peso"), VIGILANCIA("Vigilância");

    private final String etiqueta;

    TipoRegisto(String etiqueta) {
        this.etiqueta = etiqueta;
    }

    public String getEtiqueta() {
        return etiqueta;
    }

    /** O dia destes registos começa às 05:00: de madrugada ainda são da véspera. */
    public boolean isDoDiaDeMedicacao() {
        return this == TOMA || this == REFEICAO || this == HIDRATACAO;
    }

    /** Queda e dor contam como "ocorrência". */
    public boolean isOcorrencia() {
        return this == QUEDA || this == DOR;
    }
}

package pt.lar.models;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "medicacao_plano")
public class MedicacaoPlano {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "utente_id")
    private Utente utente;
    @Column(nullable = false)
    private String medicamento;
    @Column(nullable = false)
    private String dose;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Horario horario;
    private String observacoes;
    @Column(nullable = false)
    private boolean ativo = true;
    /** A linha que esta veio substituir, quando se trocou um medicamento que já tinha registo nesse dia. */
    @Column(name = "substitui_id")
    private Long substituiId;
    @Column(name = "criado_em", nullable = false)
    private Instant criadoEm;
    @Column(name = "atualizado_em", nullable = false)
    private Instant atualizadoEm;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "atualizado_por")
    private UtilizadorGestao atualizadoPor;

    protected MedicacaoPlano() {}

    public MedicacaoPlano(Utente utente, String medicamento, String dose, Horario horario,
                          String observacoes, Instant agora, UtilizadorGestao autor) {
        this.utente = utente;
        this.medicamento = medicamento;
        this.dose = dose;
        this.horario = horario;
        this.observacoes = observacoes;
        this.criadoEm = agora;
        this.atualizadoEm = agora;
        this.atualizadoPor = autor;
    }

    public Long getId() { return id; }
    public Utente getUtente() { return utente; }
    public String getMedicamento() { return medicamento; }
    public String getDose() { return dose; }
    public Horario getHorario() { return horario; }
    public String getObservacoes() { return observacoes; }
    public Long getSubstituiId() { return substituiId; }
    public void setSubstituiId(Long substituiId) { this.substituiId = substituiId; }
    public boolean isAtivo() { return ativo; }
    public Instant getCriadoEm() { return criadoEm; }
    public Instant getAtualizadoEm() { return atualizadoEm; }
    public UtilizadorGestao getAtualizadoPor() { return atualizadoPor; }

    public void atualizar(String medicamento, String dose, Horario horario, String observacoes,
                          boolean ativo, Instant agora, UtilizadorGestao autor) {
        // Mudar o horário começa a valer agora: não pode gerar um "atraso" retroativo.
        if (this.horario != horario) this.criadoEm = agora;
        this.medicamento = medicamento;
        this.dose = dose;
        this.horario = horario;
        this.observacoes = observacoes;
        this.ativo = ativo;
        this.atualizadoEm = agora;
        this.atualizadoPor = autor;
    }

    /** O horário atual já valia nesta data: mudá-lo e voltar atrás não o torna novo (não apaga um atraso). */
    public void horarioEmVigorDesde(Instant quando) { this.criadoEm = quando; }

    /** Texto comparável: sem acentos, maiúsculas nem pontuação. */
    public static String chave(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase().replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    public boolean mesmoMedicamento(String outroNome) {
        return chave(medicamento).equals(chave(outroNome));
    }

    /** Se um registo com esta descrição ("Ramipril 5 mg") foi deste medicamento, com esta ou outra dose. */
    public boolean mesmoMedicamentoNaDescricao(String descricaoDoRegisto) {
        return (chave(descricaoDoRegisto) + " ").startsWith(chave(medicamento) + " ");
    }

    /** Texto curto usado no registo de toma, p.ex. "Paracetamol 1 g". */
    public String descricao() {
        return medicamento + " " + dose;
    }
}

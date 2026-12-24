package pt.lar.models;

import jakarta.persistence.*;
import java.time.Instant;

/** Período em que um utente esteve desativado. {@code fim == null}: continua desativado. */
@Entity
@Table(name = "utente_inatividade")
public class UtenteInatividade {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "utente_id")
    private Utente utente;
    @Column(nullable = false)
    private Instant inicio;
    private Instant fim;

    protected UtenteInatividade() {}

    public UtenteInatividade(Utente utente, Instant inicio) {
        this.utente = utente;
        this.inicio = inicio;
    }

    public Utente getUtente() { return utente; }

    public void terminar(Instant quando) { this.fim = quando; }

    public boolean inclui(Instant i) {
        return !i.isBefore(inicio) && (fim == null || i.isBefore(fim));
    }
}

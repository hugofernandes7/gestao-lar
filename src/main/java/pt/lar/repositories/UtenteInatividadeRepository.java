package pt.lar.repositories;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import pt.lar.models.UtenteInatividade;

public interface UtenteInatividadeRepository extends JpaRepository<UtenteInatividade, Long> {

    Optional<UtenteInatividade> findByUtenteIdAndFimIsNull(Long utenteId);

    /** Utentes que estavam desativados neste instante. */
    @Query("select i.utente.id from UtenteInatividade i where i.inicio <= :instante and (i.fim is null or i.fim > :instante)")
    List<Long> utentesForaEm(Instant instante);
}

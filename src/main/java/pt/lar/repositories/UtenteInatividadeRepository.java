package pt.lar.repositories;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import pt.lar.models.UtenteInatividade;

public interface UtenteInatividadeRepository extends JpaRepository<UtenteInatividade, Long> {

    Optional<UtenteInatividade> findByUtenteIdAndFimIsNull(Long utenteId);
}

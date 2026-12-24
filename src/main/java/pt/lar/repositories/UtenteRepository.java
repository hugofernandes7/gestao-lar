package pt.lar.repositories;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import pt.lar.models.Utente;

public interface UtenteRepository extends JpaRepository<Utente, Long> {
    List<Utente> findByAtivoTrueOrderByIdAsc();

    List<Utente> findAllByOrderByIdAsc();

    /** Lê o utente e segura a linha até ao fim da transação: quem gravar o mesmo perfil ao mesmo tempo espera. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Utente u where u.id = :id")
    Optional<Utente> bloquear(Long id);
}

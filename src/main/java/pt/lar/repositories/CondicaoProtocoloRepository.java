package pt.lar.repositories;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import pt.lar.models.CondicaoProtocolo;

public interface CondicaoProtocoloRepository extends JpaRepository<CondicaoProtocolo, String> {
    List<CondicaoProtocolo> findAllByOrderByOrdemAsc();

    List<CondicaoProtocolo> findAllByAtivaTrueOrderByOrdemAsc();

    /** Para alterar: segura a linha até ao fim da transação, para uma validação e uma edição não se cruzarem. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CondicaoProtocolo c where c.codigo = :codigo")
    Optional<CondicaoProtocolo> bloquear(String codigo);
}

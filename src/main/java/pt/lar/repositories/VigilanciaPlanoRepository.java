package pt.lar.repositories;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import pt.lar.models.VigilanciaPlano;

public interface VigilanciaPlanoRepository extends JpaRepository<VigilanciaPlano, Long> {
    Optional<VigilanciaPlano> findByQuedaId(Long registoQuedaId);

    /** O plano desta verificação, bloqueado: as verificações da mesma queda registam-se uma de cada vez. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from VigilanciaPlano p where p.id = (select v.plano.id from VigilanciaVerificacao v where v.id = :verificacaoId)")
    Optional<VigilanciaPlano> bloquearDaVerificacao(Long verificacaoId);
}

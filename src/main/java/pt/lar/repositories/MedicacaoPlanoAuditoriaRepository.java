package pt.lar.repositories;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import pt.lar.models.MedicacaoPlanoAuditoria;

public interface MedicacaoPlanoAuditoriaRepository extends JpaRepository<MedicacaoPlanoAuditoria, Long> {

    /** A versão que estava em vigor nesse instante. */
    Optional<MedicacaoPlanoAuditoria> findFirstByPlanoIdAndAlteradoEmBeforeOrderByAlteradoEmDescIdDesc(Long planoId, Instant quando);

    @Query("""
            select a from MedicacaoPlanoAuditoria a left join fetch a.alteradoPor
            where a.plano.utente.id = :utenteId
            order by a.alteradoEm desc, a.id desc
            """)
    List<MedicacaoPlanoAuditoria> historicoDoUtente(Long utenteId);

    /** Versões de todos os planos anteriores ao instante, da mais antiga à mais recente. */
    @Query("""
            select a from MedicacaoPlanoAuditoria a join fetch a.plano p join fetch p.utente
            where a.alteradoEm < :ate order by a.alteradoEm, a.id
            """)
    List<MedicacaoPlanoAuditoria> versoesAntesDe(Instant ate);

    @Query("""
            select a from MedicacaoPlanoAuditoria a join fetch a.plano p join fetch p.utente
            where p.utente.id = :utenteId and a.alteradoEm < :ate order by a.alteradoEm, a.id
            """)
    List<MedicacaoPlanoAuditoria> versoesDoUtenteAntesDe(Long utenteId, Instant ate);
}

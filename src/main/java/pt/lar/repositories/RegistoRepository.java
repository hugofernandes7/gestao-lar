package pt.lar.repositories;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import pt.lar.models.Registo;
import pt.lar.models.TipoRegisto;

public interface RegistoRepository extends JpaRepository<Registo, Long> {

    /** Para o alterar: a anulação, a nota e a substituição do mesmo registo nunca se atropelam. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Registo r where r.id = :id")
    Optional<Registo> bloquear(Long id);

    List<Registo> findByUtenteIdAndDiaAndAnuladoFalseOrderByDataHoraAsc(Long utenteId, LocalDate dia);

    Optional<Registo> findFirstByUtenteIdAndTipoAndDiaAndAnuladoFalse(Long utenteId, TipoRegisto tipo, LocalDate dia);

    Optional<Registo> findFirstByMedicacaoPlanoIdAndTipoAndDiaAndAnuladoFalse(Long planoId, TipoRegisto tipo, LocalDate dia);

    /** Ocorrências (queda/dor) ativas desde um instante, mais recentes primeiro. */
    @Query("""
            select r from Registo r join fetch r.utente
            where r.anulado = false
              and r.tipo in (pt.lar.models.TipoRegisto.QUEDA, pt.lar.models.TipoRegisto.DOR)
              and r.dataHora >= :desde
            order by r.dataHora desc
            """)
    List<Registo> ocorrenciasDesde(Instant desde);

    @Query("""
            select r from Registo r
            where r.anulado = false and r.utente.id = :utenteId
              and r.tipo in (pt.lar.models.TipoRegisto.QUEDA, pt.lar.models.TipoRegisto.DOR)
              and r.dataHora >= :desde
            order by r.dataHora desc
            """)
    List<Registo> ocorrenciasDoUtenteDesde(Long utenteId, Instant desde);

    /** Histórico do admin: inclui anulados. */
    @Query("""
            select r from Registo r join fetch r.utente left join fetch r.anuladoPor left join fetch r.realizadoPor
            where r.dia = :dia order by r.dataHora desc
            """)
    List<Registo> historicoDoDia(LocalDate dia);

    @Query("""
            select r from Registo r join fetch r.utente left join fetch r.anuladoPor left join fetch r.realizadoPor
            where r.dia = :dia and r.utente.id = :utenteId order by r.dataHora desc
            """)
    List<Registo> historicoDoDiaDoUtente(LocalDate dia, Long utenteId);

    /** Os registos ativos deste tipo dos dias mais recentes. */
    List<Registo> findTop15ByUtenteIdAndTipoAndAnuladoFalseOrderByDiaDesc(Long utenteId, TipoRegisto tipo);

    Optional<Registo> findFirstByUtenteIdAndTipoAndRefeicaoAndDiaAndAnuladoFalse(Long utenteId, TipoRegisto tipo, pt.lar.models.Refeicao refeicao, LocalDate dia);

    Optional<Registo> findFirstByUtenteIdAndTipoAndMomentoAndDiaAndAnuladoFalse(Long utenteId, TipoRegisto tipo, pt.lar.models.MomentoHidratacao momento, LocalDate dia);

    /** A última toma DADA deste plano (motivo nulo), de qualquer dia. */
    Optional<Registo> findFirstByMedicacaoPlanoIdAndTipoAndMotivoIsNullAndAnuladoFalseOrderByDataHoraDesc(Long planoId, TipoRegisto tipo);

    /** A última toma recusada ou não dada deste plano, de qualquer dia. */
    Optional<Registo> findFirstByMedicacaoPlanoIdAndTipoAndMotivoIsNotNullAndAnuladoFalseOrderByDataHoraDesc(Long planoId, TipoRegisto tipo);

    /** Tomas dadas, da mais recente à mais antiga, também as de medicamentos que já não estão no plano. */
    @Query("""
            select r from Registo r
            where r.anulado = false and r.utente.id = :utenteId and r.tipo = pt.lar.models.TipoRegisto.TOMA
              and r.motivo is null and r.dataHora >= :desde
            order by r.dataHora desc
            """)
    List<Registo> tomasDadasDoUtenteDesde(Long utenteId, Instant desde);

    /** Tomas recusadas ou não dadas, da mais antiga à mais recente. */
    @Query("""
            select r from Registo r
            where r.anulado = false and r.utente.id = :utenteId and r.tipo = pt.lar.models.TipoRegisto.TOMA
              and r.motivo is not null and r.dia >= :desde
            order by r.dataHora
            """)
    List<Registo> tomasNaoDadasDoUtenteDesde(Long utenteId, LocalDate desde);

    long countByTipoAndDiaAndMotivoIsNotNullAndAnuladoFalse(TipoRegisto tipo, LocalDate dia);

    /** Ids dos planos com registo de toma ativo no dia (dada, recusada ou não dada: já não está por tratar). */
    @Query("""
            select r.medicacaoPlano.id from Registo r
            where r.anulado = false and r.tipo = pt.lar.models.TipoRegisto.TOMA and r.dia = :dia
            """)
    List<Long> planosComTomaNoDia(LocalDate dia);
}

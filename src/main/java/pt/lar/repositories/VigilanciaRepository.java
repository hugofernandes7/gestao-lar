package pt.lar.repositories;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import pt.lar.models.VigilanciaVerificacao;

/**
 * Verificações pós-queda (o plano chega-se pela verificação). A mesma verificação (plano e ordem) pode ter várias linhas:
 * refeita depois de anulada, ou respondida por duas pessoas. Pendente = nenhuma delas tem um registo válido.
 */
public interface VigilanciaRepository extends JpaRepository<VigilanciaVerificacao, Long> {

    String PENDENTE = "(r is null or r.anulado = true) and not exists (select 1 from VigilanciaVerificacao o join o.registo f "
            + "where o.plano = p and o.ordem = v.ordem and f.anulado = false) ";

    @Query("select v from VigilanciaVerificacao v join fetch v.plano p left join v.registo r "
            + "where p.utente.id = :utenteId and p.cancelado = false and " + PENDENTE
            + "order by v.previstaEm asc, v.ordem asc")
    List<VigilanciaVerificacao> pendentesDoUtente(Long utenteId);

    /** Utentes (ativos) com alguma verificação pendente prevista antes de {@code limite} (= agora − tolerância). */
    @Query("select distinct p.utente.id from VigilanciaVerificacao v join v.plano p left join v.registo r "
            + "where p.cancelado = false and p.utente.ativo = true and v.previstaEm < :limite and " + PENDENTE)
    List<Long> utentesEmAtraso(Instant limite);

    /** Alertas que ninguém confirmou ainda, do mais recente para o mais antigo (sem registos nem quedas anulados). */
    @Query("select v from VigilanciaVerificacao v join fetch v.plano p join fetch v.registo r "
            + "where p.utente.id = :utenteId and p.cancelado = false and r.anulado = false "
            + "and v.alerta = true and v.alertaVistoEm is null order by v.feitaEm desc")
    List<VigilanciaVerificacao> alertasPorConfirmar(Long utenteId);

    @Query("select distinct p.utente.id from VigilanciaVerificacao v join v.plano p join v.registo r "
            + "where p.cancelado = false and r.anulado = false and v.alerta = true and v.alertaVistoEm is null")
    List<Long> utentesComAlertaPorConfirmar();

    @Query("select v from VigilanciaVerificacao v join fetch v.plano p where p.queda.id = :quedaId order by v.ordem")
    List<VigilanciaVerificacao> daQueda(Long quedaId);

    /** Quantas verificações tem o plano («1 de 4»). */
    @Query("select count(distinct v.ordem) from VigilanciaVerificacao v where v.plano.id = :planoId")
    long totalDoPlano(Long planoId);

    @Query("select v from VigilanciaVerificacao v join fetch v.plano where v.registo.id in :registoIds")
    List<VigilanciaVerificacao> dosRegistos(Collection<Long> registoIds);

    @Query("select v from VigilanciaVerificacao v join fetch v.plano p join fetch v.registo r left join fetch r.realizadoPor "
            + "where p.id = :planoId and v.ordem = :ordem and r.anulado = false order by v.feitaEm, v.id")
    List<VigilanciaVerificacao> jaFeitas(Long planoId, int ordem);

    /** As feitas desde um instante (sem registos nem quedas anulados). */
    @Query("select v from VigilanciaVerificacao v join fetch v.plano p join fetch v.registo r "
            + "where p.utente.id = :utenteId and p.cancelado = false and r.anulado = false and v.feitaEm >= :desde order by v.feitaEm desc")
    List<VigilanciaVerificacao> feitasDoUtenteDesde(Long utenteId, Instant desde);

    @Query("select v from VigilanciaVerificacao v join fetch v.plano p where v.id = :id")
    Optional<VigilanciaVerificacao> comPlano(Long id);
}

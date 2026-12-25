package pt.lar.services;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.stereotype.Component;
import pt.lar.config.LarProperties;
import pt.lar.models.Horario;
import pt.lar.models.MedicacaoPlano;
import pt.lar.models.TipoRegisto;

/** Regras de negócio puras (sem acesso a base de dados), fáceis de testar com um Clock fixo. */
@Component
public class Regras {

    private final Clock clock;
    private final LarProperties props;

    public Regras(Clock clock, LarProperties props) {
        this.clock = clock;
        this.props = props;
    }

    public LocalDate hoje() {
        return LocalDate.now(clock);
    }

    public LocalDate diaDe(Instant instante) {
        return instante.atZone(clock.getZone()).toLocalDate();
    }

    /** Dia a que pertence uma toma, refeição ou hidratação deste instante: até {@code lar.medicacao.inicio-dia} ainda é a véspera. */
    public LocalDate diaDaMedicacao(Instant instante) {
        LocalDate dia = diaDe(instante);
        return deMadrugada(instante) ? dia.minusDays(1) : dia;
    }

    /** Hora a que começa o dia de medicação, refeições e hidratação. */
    public java.time.LocalTime inicioDoDia() {
        return props.medicacao().inicioDia();
    }

    /** Depois da meia-noite, mas ainda na noite da véspera. */
    public boolean deMadrugada(Instant instante) {
        return instante.atZone(clock.getZone()).toLocalTime().isBefore(props.medicacao().inicioDia());
    }

    /** O dia que está a decorrer para este tipo de registo ({@code null} = todos: o dia de medicação). */
    public LocalDate diaAtual(TipoRegisto tipo) {
        return tipo == null || tipo.isDoDiaDeMedicacao() ? diaDaMedicacao(clock.instant()) : hoje();
    }

    /** Já passou a tolerância de atraso desta toma. */
    public boolean passouDaHora(Horario horario, LocalDate dia, Instant agora) {
        return agora.isAfter(instanteDaToma(horario, dia).plus(Duration.ofMinutes(props.atrasoMinutos())));
    }

    /** Instante em que a toma do dia {@code dia} deve ser dada. */
    public Instant instanteDaToma(Horario horario, LocalDate dia) {
        return dia.atTime(props.horaDe(horario)).atZone(clock.getZone()).toInstant();
    }

    /** Início da janela de "ocorrência recente" (queda ou dor nas últimas N horas). */
    public Instant limiteOcorrencia(Instant agora) {
        return agora.minus(Duration.ofHours(props.ocorrenciaHoras()));
    }

    public boolean ocorrenciaRecente(Instant dataHoraRegisto, Instant agora) {
        return !dataHoraRegisto.isBefore(limiteOcorrencia(agora));
    }

    /**
     * O que estava no ecrã quando se mostrou esta linha do plano: o dia de medicação e a versão da linha. Vai com o
     * «Dado» e o «Não tomou», para nada ficar registado num dia ou numa prescrição que a funcionária não viu.
     */
    public String visto(MedicacaoPlano plano, LocalDate dia) {
        return dia + "_" + plano.getAtualizadoEm().toEpochMilli();
    }

    /**
     * Toma em atraso: no dia de medicação atual, sem registo ativo, e hora atual estritamente depois de horário + atraso.
     * Um plano criado depois do horário de hoje não conta como atraso (a toma já não lhe dizia respeito).
     */
    public boolean emAtraso(MedicacaoPlano plano, boolean tomaDada, Instant agora) {
        if (tomaDada || !plano.isAtivo()) return false;
        LocalDate dia = diaDaMedicacao(agora);
        Instant horaToma = instanteDaToma(plano.getHorario(), dia);
        if (!plano.getCriadoEm().isBefore(horaToma)) return false;
        return passouDaHora(plano.getHorario(), dia, agora);
    }
}

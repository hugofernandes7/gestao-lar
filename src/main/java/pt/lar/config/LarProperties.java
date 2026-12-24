package pt.lar.config;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import pt.lar.models.Horario;
import pt.lar.models.MomentoHidratacao;
import pt.lar.models.Refeicao;

@ConfigurationProperties(prefix = "lar")
public record LarProperties(
        @DefaultValue("Europe/Lisbon") String fuso,
        Map<Horario, LocalTime> horarios,
        @DefaultValue("60") int atrasoMinutos,
        @DefaultValue("48") int ocorrenciaHoras,
        @DefaultValue Registo registo,
        @DefaultValue Sessao sessao,
        @DefaultValue Demo demo,
        @DefaultValue Refeicoes refeicoes,
        @DefaultValue Peso peso,
        @DefaultValue Hidratacao hidratacao,
        @DefaultValue Vigilancia vigilancia,
        @DefaultValue Medicacao medicacao) {

    public LarProperties {
        if (horarios != null && medicacao != null) {
            horarios.forEach((h, hora) -> {
                if (hora.isBefore(medicacao.inicioDia())) {
                    throw new IllegalArgumentException("lar.horarios." + h + " (" + hora
                            + ") não pode ser antes de lar.medicacao.inicio-dia (" + medicacao.inicioDia() + ")");
                }
            });
        }
    }

    /**
     * O dia de medicação começa a {@code inicioDia} e não à meia-noite: uma toma das 22:00 dada às 00:10 ainda é da
     * véspera. Tem de ser antes do primeiro horário.
     */
    public record Medicacao(@DefaultValue("05:00") LocalTime inicioDia) {}

    /** Que registos exigem sessão de PIN (valores por defeito; editáveis no /admin, página "Definições"). */
    public record Registo(@DefaultValue ExigeSessao exigeSessao) {}

    public record ExigeSessao(@DefaultValue("true") boolean ocorrencia,
                              @DefaultValue("true") boolean toma,
                              @DefaultValue("false") boolean refeicao,
                              @DefaultValue("true") boolean peso) {}

    /** Duração da sessão de PIN, em minutos depois da última interação. */
    public record Sessao(@DefaultValue("2") int minutos) {}

    public record Demo(@DefaultValue("demo1234") String password) {}

    /**
     * Refeições: hora a que começa cada janela. A refeição de um registo é a última janela que já começou nesse dia
     * (o registo faz-se depois de comer); antes da primeira janela, o pequeno-almoço. {@code poucasSeguidas}: quantas
     * refeições seguidas «Pouco»/«Recusou» disparam o alerta.
     */
    public record Refeicoes(Map<Refeicao, LocalTime> inicio, @DefaultValue("3") int poucasSeguidas) {}

    /**
     * Hidratação: hora a que começa cada momento (manhã, tarde, noite). O momento de um registo é o último que já
     * começou nesse dia; antes do primeiro, a manhã.
     */
    public record Hidratacao(Map<MomentoHidratacao, LocalTime> inicio) {}

    /** Peso: perda de mais de {@code perdaPercentagem} % dentro de {@code perdaDias} dias gera alerta. */
    public record Peso(@DefaultValue("5") BigDecimal perdaPercentagem, @DefaultValue("30") int perdaDias) {}

    /**
     * Vigilância pós-queda: horas depois da queda a que se faz cada verificação (por defeito 1, 4, 8 e 24) e a tolerância
     * em minutos: passada a hora prevista mais esta tolerância sem a fazer, está em atraso (selo laranja na grelha).
     */
    public record Vigilancia(@DefaultValue({"1", "4", "8", "24"}) java.util.List<Integer> intervalosHoras,
                             @DefaultValue("30") int toleranciaMinutos) {}

    public LocalTime horaDe(Horario h) {
        return horarios.get(h);
    }
}

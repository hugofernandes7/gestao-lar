package pt.lar.controllers;

import java.security.Principal;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import pt.lar.services.HistoricoService;
import pt.lar.services.RegistoService;
import pt.lar.services.Regras;
import pt.lar.services.UtenteAdminService;
import pt.lar.repositories.UtilizadorGestaoRepository;

@Controller
@AdminPagina
public class AdminHistoricoController {

    private final HistoricoService historico;
    private final RegistoService registos;
    private final UtenteAdminService utentes;
    private final UtilizadorGestaoRepository utilizadores;
    private final Regras regras;
    private final pt.lar.services.TomasEmFaltaService tomasEmFalta;

    public AdminHistoricoController(HistoricoService historico, RegistoService registos, UtenteAdminService utentes,
                                    UtilizadorGestaoRepository utilizadores, Regras regras,
                                    pt.lar.services.TomasEmFaltaService tomasEmFalta) {
        this.tomasEmFalta = tomasEmFalta;
        this.historico = historico;
        this.registos = registos;
        this.utentes = utentes;
        this.utilizadores = utilizadores;
        this.regras = regras;
    }

    @GetMapping("/admin/historico")
    String historico(@RequestParam(required = false) Long utente,
                     @RequestParam(required = false) pt.lar.models.TipoRegisto tipo,
                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dia,
                     Model model) {
        LocalDate d = dia != null ? dia : regras.diaAtual(tipo);
        model.addAttribute("linhas", historico.listar(d, utente, tipo));
        model.addAttribute("resultadosToma", pt.lar.models.ResultadoToma.values());
        model.addAttribute("faltas", tipo == null || tipo == pt.lar.models.TipoRegisto.TOMA
                ? tomasEmFalta.doDia(d, utente) : java.util.List.of());
        model.addAttribute("utentes", utentes.listar(true));
        model.addAttribute("utenteSel", utente);
        model.addAttribute("tipos", pt.lar.models.TipoRegisto.values());
        model.addAttribute("tipoSel", tipo);
        model.addAttribute("dia", d);
        // de madrugada há dois dias a decorrer: a página diz o que está em cada um e leva ao outro
        LocalDate hoje = regras.hoje(), noite = regras.diaAtual(null);
        if (!noite.equals(hoje) && (d.equals(hoje) || d.equals(noite))) {
            var dm = java.time.format.DateTimeFormatter.ofPattern("dd/MM");
            LocalDate outro = d.equals(hoje) ? noite : hoje;
            model.addAttribute("madrugada", "Até às " + regras.inicioDoDia() + ", a medicação, as refeições e a hidratação ainda contam para "
                    + dm.format(noite) + ". Os outros registos feitos depois da meia-noite estão em " + dm.format(hoje) + ".");
            model.addAttribute("outroDia", outro);
            model.addAttribute("verOutroDia", "Ver " + dm.format(outro));
        }
        model.addAttribute("menu", "historico");
        return "admin/historico";
    }

    /** Trata uma toma sem registo: {@code resultado} é «DADA» ou um motivo. */
    @PostMapping("/admin/historico/faltas")
    String registarFalta(@RequestParam Long utenteId, @RequestParam Long planoId, @RequestParam(required = false) pt.lar.models.Horario horario,
                         @RequestParam String resultado,
                         @RequestParam(defaultValue = "") String nota,
                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dia,
                         @RequestParam(required = false) Long utente,
                         @RequestParam(required = false) pt.lar.models.TipoRegisto tipo,
                         Principal quem, RedirectAttributes ra) {
        pt.lar.models.MotivoToma motivo = "DADA".equals(resultado) ? null : pt.lar.models.MotivoToma.de(resultado)
                .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST));
        boolean ok = registos.registarFalta(utenteId, planoId, horario, dia, motivo, nota,
                utilizadores.findByUsername(quem.getName()).orElse(null));
        ra.addFlashAttribute(ok ? "sucesso" : "erro", ok ? "Toma registada." : "Esta toma já não estava sem registo.");
        return "redirect:/admin/historico?dia=" + dia + (utente != null ? "&utente=" + utente : "")
                + (tipo != null ? "&tipo=" + tipo : "");
    }

    @PostMapping("/admin/registos/{id}/anular")
    String anular(@PathVariable Long id, @RequestParam(required = false) Long utente,
                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dia,
                  Principal quem, RedirectAttributes ra,
                  @RequestParam(defaultValue = "false") boolean reativar) {
        registos.anularNoAdmin(id, utilizadores.findByUsername(quem.getName()).orElse(null), reativar);
        ra.addFlashAttribute("sucesso", reativar ? "Registo anulado. O registo anterior foi reativado." : "Registo anulado.");
        return "redirect:/admin/historico?dia=" + dia + (utente != null ? "&utente=" + utente : "");
    }
}

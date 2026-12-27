package pt.lar.services;

import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.HeaderFooter;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.text.Normalizer;
import java.util.List;
import org.springframework.stereotype.Component;
import pt.lar.services.FichaEmergenciaService.FichaEmergencia;
import pt.lar.services.FichaEmergenciaService.LinhaCondicao;
import pt.lar.services.FichaEmergenciaService.LinhaMedicacao;
import pt.lar.services.FichaEmergenciaService.LinhaOcorrencia;
import pt.lar.services.FichaEmergenciaService.Par;
import pt.lar.services.MedicacaoRecenteService.Retirado;
import pt.lar.services.MedicacaoRecenteService.TomasFalhadas;

/**
 * Desenha a ficha de emergência em A4 (PDF). As fontes (Liberation Sans, em {@code fontes-pdf/}) vão dentro do PDF: as
 * fontes base do PDF só têm os caracteres do Windows-1252 e apagavam os outros sem aviso («50 μg» saía «50 g»). Tudo o que falta aparece como «Não registado».
 */
@Component
public class FichaEmergenciaPdf {

    private static final Color AZUL = new Color(0x0E, 0x2B, 0x4A);
    private static final Color AZUL_CLARO = new Color(0xE3, 0xEC, 0xF6);
    private static final Color VERMELHO = new Color(0xB0, 0x1E, 0x1E);
    private static final Color CINZA = new Color(0x55, 0x5B, 0x63);
    private static final Color LINHA = new Color(0xC9, 0xCF, 0xD6);

    private static final BaseFont NORMAL = fonte("Regular");
    private static final BaseFont CARREGADA = fonte("Bold");
    private static final BaseFont ITALICA = fonte("Italic");

    private static final Font TITULO = new Font(CARREGADA, 20, Font.NORMAL, AZUL);
    private static final Font SUBTITULO = new Font(NORMAL, 9.5f, Font.NORMAL, CINZA);
    private static final Font SECAO = new Font(CARREGADA, 11, Font.NORMAL, AZUL);
    private static final Font ROTULO = new Font(CARREGADA, 9.5f, Font.NORMAL, CINZA);
    private static final Font TEXTO = new Font(NORMAL, 10.5f, Font.NORMAL, Color.BLACK);
    private static final Font NEGRITO = new Font(CARREGADA, 10.5f, Font.NORMAL, Color.BLACK);
    private static final Font NOME = new Font(CARREGADA, 15, Font.NORMAL, Color.BLACK);
    private static final Font PEQUENO = new Font(NORMAL, 9, Font.NORMAL, CINZA);
    private static final Font PEQUENO_CARREGADO = new Font(CARREGADA, 9, Font.NORMAL, Color.BLACK);
    private static final Font NEGRITO_ALERTA = new Font(CARREGADA, 10.5f, Font.NORMAL, VERMELHO);
    private static final Font FALTA = new Font(ITALICA, 10.5f, Font.NORMAL, CINZA);
    private static final Font ALERTA = new Font(CARREGADA, 12, Font.NORMAL, VERMELHO);

    private static final float[] MEDICACAO = {3.2f, 1.6f, 2f, 2.6f};

    /** A folha A4 e quem a escreve, para saber quanto espaço ainda há na página. */
    private static final class Folha extends Document {
        private PdfWriter escritor;

        Folha() { super(PageSize.A4, 36, 36, 34, 44); }

        boolean cabemMais(float pontos) { return escritor.getVerticalPosition(true) - pontos > bottom(); }
    }

    public byte[] gerar(FichaEmergencia f) {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        Folha doc = new Folha();
        try {
            doc.escritor = PdfWriter.getInstance(doc, saida);
            doc.addTitle("Ficha de emergência — " + f.nome());
            doc.addCreator("Gestão do Lar");
            // em todas as páginas: o nome do utente e o número da página (se as folhas se separarem, não se perdem)
            HeaderFooter rodape = new HeaderFooter(frase("Ficha de emergência — " + f.nome() + " — página ", PEQUENO), true);
            rodape.setAlignment(Element.ALIGN_CENTER);
            rodape.setBorder(Rectangle.TOP);
            doc.setFooter(rodape);
            doc.open();

            cabecalho(doc, f);
            identificacao(doc, f);
            alergias(doc, f);
            if (naoVazio(f.infoEmergencia())) {
                secao(doc, "OUTRAS INFORMAÇÕES IMPORTANTES");
                doc.add(paragrafo(f.infoEmergencia(), TEXTO));
            }
            ocorrencias(doc, f.ocorrencias());
            condicoes(doc, f.condicoes());
            medicacao(doc, f.medicacao());
            medicacaoRetirada(doc, f.medicacaoRetirada());
            tomasFalhadas(doc, f);
            pares(doc, "ALIMENTAÇÃO E LÍQUIDOS", f.alimentacao());
            estadoFuncional(doc, f);
            peso(doc, f);
            Paragraph aviso = paragrafo("Documento gerado pelo sistema de gestão do lar a partir dos registos da equipa, "
                    + "à data e hora indicadas. Confirmar com o utente, a família e o registo clínico. "
                    + "Não substitui um relatório médico.", PEQUENO);
            aviso.setSpacingBefore(14);
            doc.add(aviso);
        } catch (DocumentException e) {
            throw new IllegalStateException("Não foi possível gerar a ficha de emergência", e);
        } finally {
            if (doc.isOpen()) doc.close();
        }
        return saida.toByteArray();
    }

    // ---- Blocos ---------------------------------------------------------------------------------------------

    private void cabecalho(Document doc, FichaEmergencia f) throws DocumentException {
        doc.add(paragrafo("FICHA DE EMERGÊNCIA", TITULO));
        Paragraph sub = paragrafo(f.lar() + "  ·  Emitida em " + f.emitidaEm() + " por " + f.emitidaPor(), SUBTITULO);
        sub.setSpacingAfter(8);
        doc.add(sub);
    }

    private void identificacao(Document doc, FichaEmergencia f) throws DocumentException {
        PdfPTable t = tabela(new float[] {1.5f, 3f, 1.5f, 2.2f});
        t.addCell(rotulo("Nome"));
        PdfPCell nome = celula(frase(f.nome(), NOME));
        nome.setColspan(3);
        t.addCell(nome);

        t.addCell(rotulo("Idade"));
        t.addCell(celula(f.idade() == null ? falta() : frase(f.idade()
                + (f.dataNascimento() == null ? "" : "  (nasc. " + f.dataNascimento() + ")"), NEGRITO)));
        t.addCell(rotulo("Sexo"));
        t.addCell(valor(f.sexo()));

        t.addCell(rotulo("N.º utente SNS"));
        t.addCell(valor(f.numeroUtenteSns()));
        t.addCell(rotulo("Quarto (lar)"));
        t.addCell(valor(f.quarto()));

        t.addCell(rotulo("Contacto de emergência"));
        PdfPCell contacto = celula(contactoTexto(f));
        contacto.setColspan(3);
        t.addCell(contacto);

        t.addCell(rotulo("Médico assistente"));
        PdfPCell medico = valor(f.medicoAssistente());
        medico.setColspan(3);
        t.addCell(medico);
        doc.add(t);
    }

    private Phrase contactoTexto(FichaEmergencia f) {
        if (!naoVazio(f.contactoNome()) && !naoVazio(f.contactoTelefone())) return falta();
        StringBuilder s = new StringBuilder();
        if (naoVazio(f.contactoNome())) s.append(f.contactoNome());
        if (naoVazio(f.contactoParentesco())) s.append(" (").append(f.contactoParentesco()).append(")");
        if (naoVazio(f.contactoTelefone())) s.append(s.length() > 0 ? " — " : "").append("tel. ").append(f.contactoTelefone());
        return frase(s.toString(), NEGRITO);
    }

    /** O bloco mais importante: moldura vermelha. Perfil por preencher é dito às claras, não é «sem alergias». */
    private void alergias(Document doc, FichaEmergencia f) throws DocumentException {
        String texto;
        String noPlano = f.alergiasNoPlano().isEmpty() ? null
                : "nas observações da medicação: «" + String.join("», «", f.alergiasNoPlano()) + "»";
        if (noPlano != null) texto = (naoVazio(f.alergias()) ? f.alergias() + ". Também " : "Por confirmar, ") + noPlano;
        else if (!f.perfilPreenchido()) texto = "NÃO REGISTADO — o perfil de atenção deste utente ainda não foi preenchido.";
        else if (naoVazio(f.alergias())) texto = f.alergias();
        else texto = "Nenhuma alergia registada no lar.";
        PdfPTable t = tabela(new float[] {1});
        t.setSpacingBefore(8);
        PdfPCell c = new PdfPCell(frase("ALERGIAS:  " + texto, ALERTA));
        c.setBorderColor(VERMELHO);
        c.setBorderWidth(2f);
        c.setPadding(7);
        t.addCell(c);
        doc.add(t);
    }

    private void condicoes(Folha doc, List<LinhaCondicao> condicoes) throws DocumentException {
        secao(doc, "CONDIÇÕES DE SAÚDE");
        if (condicoes.isEmpty()) {
            doc.add(paragrafo("Nenhuma condição de saúde registada.", FALTA));
            return;
        }
        for (LinhaCondicao c : condicoes) {
            Paragraph p = new Paragraph();
            p.add(pedaco(c.nome(), NEGRITO));
            StringBuilder extra = new StringBuilder();
            if (naoVazio(c.detalhe())) extra.append(" — ").append(c.detalhe());
            if (naoVazio(c.desde())) extra.append("  (desde ").append(c.desde()).append(")");
            p.add(pedaco(extra.toString(), TEXTO));
            p.setSpacingAfter(naoVazio(c.notas()) ? 0 : 3);
            doc.add(p);
            if (naoVazio(c.notas())) {
                Paragraph n = paragrafo(c.notas(), PEQUENO);
                n.setIndentationLeft(12);
                n.setSpacingAfter(3);
                doc.add(n);
            }
        }
    }

    private void medicacao(Folha doc, List<LinhaMedicacao> medicacao) throws DocumentException {
        secao(doc, "MEDICAÇÃO HABITUAL");
        if (medicacao.isEmpty()) {
            doc.add(paragrafo("Sem medicação prescrita registada.", FALTA));
            return;
        }
        PdfPTable cabecalho = tabela(MEDICACAO);
        for (String h : new String[] {"Medicamento", "Dose", "Horário", "Última toma registada"}) {
            PdfPCell c = celula(frase(h, ROTULO));
            c.setBackgroundColor(AZUL_CLARO);
            cabecalho.addCell(c);
        }
        doc.add(cabecalho);
        for (LinhaMedicacao m : medicacao) {
            PdfPTable t = tabela(MEDICACAO);
            t.setKeepTogether(true);                             // as observações nunca ficam noutra página, sem o nome
            t.addCell(celula(frase(m.medicamento(), NEGRITO)));
            t.addCell(celula(frase(m.dose(), TEXTO)));
            t.addCell(celula(frase(m.horario(), TEXTO)));
            t.addCell(celula(m.ultimaToma() == null ? frase("nenhuma registada", FALTA) : frase(m.ultimaToma(), TEXTO)));
            if (naoVazio(m.observacoes())) t.addCell(aTodaALargura("Obs.: " + m.observacoes(), PEQUENO));
            if (naoVazio(m.alteracoes())) t.addCell(aTodaALargura(m.alteracoes() + ".", PEQUENO_CARREGADO));
            doc.add(t);
        }
    }

    private static PdfPCell aTodaALargura(String texto, Font f) {
        PdfPCell c = celula(frase(texto, f));
        c.setColspan(MEDICACAO.length);
        return c;
    }

    private void medicacaoRetirada(Folha doc, List<Retirado> retirados) throws DocumentException {
        secao(doc, "MEDICAÇÃO RETIRADA NOS ÚLTIMOS " + MedicacaoRecenteService.DIAS_ALTERACOES + " DIAS");
        if (retirados.isEmpty()) doc.add(paragrafo("Nenhuma.", FALTA));
        for (Retirado r : retirados) {
            linha(doc, "", r.medicamento() + " " + r.prescricao(), NEGRITO, " — retirado em " + r.retiradoEm() + ". Última toma: "
                    + (r.ultimaToma() == null ? "nenhuma nestes " + MedicacaoRecenteService.DIAS_ALTERACOES + " dias" : r.ultimaToma())
                    + (r.observacoes().isEmpty() ? "" : ". Obs.: " + String.join("; ", r.observacoes())));
        }
    }

    private void tomasFalhadas(Folha doc, FichaEmergencia f) throws DocumentException {
        if (f.tomasFalhadas().isEmpty() && f.medicacao().isEmpty()) return;
        secao(doc, "TOMAS QUE FALHARAM NOS ÚLTIMOS " + MedicacaoRecenteService.DIAS_TOMAS_FALHADAS + " DIAS");
        if (f.tomasFalhadas().isEmpty()) {
            doc.add(paragrafo("Nenhuma recusada, não dada ou sem registo.", FALTA));
            return;
        }
        for (TomasFalhadas t : f.tomasFalhadas()) linha(doc, "", t.medicamento(), NEGRITO, " — " + t.texto());
        if (f.tomasFalhadas().stream().anyMatch(t -> t.texto().contains("Sem registo"))) {
            doc.add(paragrafo("«Sem registo»: pode não ter sido dada, ou ter sido dada sem se registar.", PEQUENO));
        }
    }

    private void estadoFuncional(Folha doc, FichaEmergencia f) throws DocumentException {
        secao(doc, "ESTADO FUNCIONAL E COMUNICAÇÃO");
        if (f.estadoFuncional().isEmpty()) {
            doc.add(paragrafo("Perfil de atenção por preencher: mobilidade, orientação e comunicação não registadas.", FALTA));
            return;
        }
        tabelaDePares(doc, f.estadoFuncional());
    }

    private void pares(Folha doc, String titulo, List<Par> pares) throws DocumentException {
        secao(doc, titulo);
        tabelaDePares(doc, pares);
    }

    private void tabelaDePares(Folha doc, List<Par> pares) throws DocumentException {
        PdfPTable t = tabela(new float[] {2f, 6f});
        for (Par p : pares) {
            t.addCell(rotulo(p.rotulo()));
            t.addCell(valor(p.valor()));
        }
        doc.add(t);
    }

    private void peso(Folha doc, FichaEmergencia f) throws DocumentException {
        secao(doc, "PESO");
        doc.add(paragrafo(naoVazio(f.peso()) ? f.peso() : FichaEmergenciaService.NAO_REGISTADO,
                naoVazio(f.peso()) ? TEXTO : FALTA));
    }

    private void ocorrencias(Folha doc, List<LinhaOcorrencia> ocorrencias) throws DocumentException {
        secao(doc, "OCORRÊNCIAS RECENTES");
        doc.add(paragrafo("Quedas e vigilâncias fora do normal dos últimos " + FichaEmergenciaService.DIAS_QUEDAS
                + " dias; dores e restantes vigilâncias dos últimos " + FichaEmergenciaService.DIAS_OCORRENCIAS + ".", PEQUENO));
        if (ocorrencias.isEmpty()) {
            doc.add(paragrafo("Nenhuma registada.", FALTA));
            return;
        }
        for (LinhaOcorrencia o : ocorrencias) {
            linha(doc, o.quando() + "  ", o.texto(), o.alerta() ? NEGRITO_ALERTA : NEGRITO, naoVazio(o.nota()) ? " — " + o.nota() : "");
        }
    }

    private static void linha(Folha doc, String antes, String destaque, Font fonte, String resto) throws DocumentException {
        Paragraph p = new Paragraph();
        p.add(pedaco(antes, PEQUENO));
        p.add(pedaco(destaque, fonte));
        p.add(pedaco(resto, TEXTO));
        p.setSpacingAfter(3);
        p.setKeepTogether(true);
        doc.add(p);
    }

    // ---- Texto: tudo o que se escreve no PDF passa por aqui ---------------------------------------------------

    private static BaseFont fonte(String estilo) {
        String nome = "LiberationSans-" + estilo + ".ttf";
        try (InputStream f = FichaEmergenciaPdf.class.getResourceAsStream("/fontes-pdf/" + nome)) {
            return BaseFont.createFont(nome, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, f.readAllBytes(), null);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Nenhum carácter desaparece: o que a fonte não tiver (um emoji, por exemplo) sai como «?», à vista. */
    static String legivel(String texto) {
        StringBuilder s = new StringBuilder();
        Normalizer.normalize(texto, Normalizer.Form.NFC).codePoints().forEach(c -> {
            if (c == '\n' || c == '\t') s.appendCodePoint(c);
            else if (Character.getType(c) == Character.FORMAT || c == '\r') return;      // invisíveis (ex.: espaço de largura zero)
            else if (Character.isISOControl(c)) s.append(' ');
            else if (NORMAL.charExists(c)) s.appendCodePoint(c);
            else s.append('?');
        });
        return s.toString();
    }

    private static Phrase frase(String texto, Font f) {
        return new Phrase(legivel(texto), f);
    }

    private static Paragraph paragrafo(String texto, Font f) {
        return new Paragraph(legivel(texto), f);
    }

    private static Chunk pedaco(String texto, Font f) {
        return new Chunk(legivel(texto), f);
    }

    // ---- Auxiliares -----------------------------------------------------------------------------------------

    private void secao(Folha doc, String titulo) throws DocumentException {
        if (!doc.cabemMais(120)) doc.newPage();               // o título nunca fica sozinho no fundo da página
        PdfPTable t = tabela(new float[] {1});
        t.setSpacingBefore(10);
        t.setSpacingAfter(3);
        PdfPCell c = new PdfPCell(frase(titulo, SECAO));
        c.setBackgroundColor(AZUL_CLARO);
        c.setBorder(Rectangle.NO_BORDER);
        c.setPadding(4);
        t.addCell(c);
        t.setKeepTogether(true);
        doc.add(t);
    }

    private static PdfPTable tabela(float[] larguras) {
        PdfPTable t = new PdfPTable(larguras);
        t.setWidthPercentage(100);
        return t;
    }

    private static PdfPCell celula(Phrase p) {
        PdfPCell c = new PdfPCell(p);
        c.setBorderColor(LINHA);
        c.setBorderWidth(.6f);
        c.setPadding(4);
        return c;
    }

    private static PdfPCell rotulo(String texto) {
        return celula(frase(texto, ROTULO));
    }

    /** O valor, ou «Não registado» em cinzento itálico. */
    private static PdfPCell valor(String texto) {
        return celula(naoVazio(texto) ? frase(texto, NEGRITO) : falta());
    }

    private static Phrase falta() {
        return frase(FichaEmergenciaService.NAO_REGISTADO, FALTA);
    }

    private static boolean naoVazio(String s) {
        return s != null && !s.isBlank();
    }
}

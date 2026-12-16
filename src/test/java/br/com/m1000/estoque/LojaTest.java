package br.com.m1000.estoque;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LojaTest {

    @TempDir
    Path tempDir;

    private Loja novaLoja() {
        return new Loja(tempDir.resolve("itens.txt"));
    }

    @Test
    void criarEListar() {
        Loja loja = novaLoja();
        Loja.Item item = loja.criar("Teclado", "Periféricos", 19990, 10);
        assertEquals(1L, item.id());
        assertEquals(1, loja.listar(null, null).size());
        assertEquals("Teclado", loja.buscarOuFalhar(1L).nome());
        assertTrue(loja.buscar(999L).isEmpty());
    }

    @Test
    void validarNomeCategoriaPrecoEstoque() {
        Loja loja = novaLoja();
        assertThrows(RegraException.class, () -> loja.criar("", "Cat", 100, 1));
        assertThrows(RegraException.class, () -> loja.criar("Nome", " ", 100, 1));
        assertThrows(RegraException.class, () -> loja.criar("Nome", "Cat", -1, 1));
        assertThrows(RegraException.class, () -> loja.criar("Nome", "Cat", 100, -1));
        RegraException erro = assertThrows(RegraException.class,
                () -> loja.criar("Nome", "Cat", -5, 1));
        assertEquals(400, erro.getStatus());
    }

    @Test
    void listarFiltraPorCategoriaEBusca() {
        Loja loja = novaLoja();
        loja.criar("Teclado", "Periféricos", 10000, 2);
        loja.criar("Mouse", "Periféricos", 5000, 3);
        loja.criar("Cadeira", "Móveis", 30000, 1);
        assertEquals(2, loja.listar("periféricos", null).size());
        assertEquals(1, loja.listar(null, "cade").size());
        assertEquals(0, loja.listar("Inexistente", null).size());
    }

    @Test
    void atualizarEManterCriadoEm() {
        Loja loja = novaLoja();
        Loja.Item item = loja.criar("Teclado", "Periféricos", 10000, 2);
        Loja.Item atualizado = loja.atualizar(item.id(), "Teclado Pro", "Periféricos", 15000, 5);
        assertEquals("Teclado Pro", atualizado.nome());
        assertEquals(15000L, atualizado.precoCentavos());
        assertEquals(item.criadoEm(), atualizado.criadoEm());
        assertThrows(RegraException.class, () -> loja.atualizar(999L, "X", "Y", 100, 1));
    }

    @Test
    void resumirCalculaTotaisEmCentavos() {
        Loja loja = novaLoja();
        loja.criar("Teclado", "Periféricos", 10000, 2);
        loja.criar("Mouse", "Periféricos", 5000, 3);
        loja.criar("Cadeira", "Móveis", 30000, 1);
        Loja.Resumo r = loja.resumir();
        assertEquals(3L, r.totalItens());
        assertEquals(6L, r.totalUnidades());
        assertEquals(20000L + 15000L + 30000L, r.valorEstoqueCentavos());
        assertEquals(2L, r.totalCategorias());
    }

    @Test
    void removerItem() {
        Loja loja = novaLoja();
        Loja.Item item = loja.criar("Teclado", "Periféricos", 10000, 2);
        loja.remover(item.id());
        assertTrue(loja.listar(null, null).isEmpty());
        assertThrows(RegraException.class, () -> loja.remover(item.id()));
    }

    @Test
    void persistenciaEmArquivoTemporarioComEscape() {
        Path caminho = tempDir.resolve("sub/itens.txt");
        Loja loja = new Loja(caminho);
        loja.criar("Mouse | com \\ barra", "Periféricos", 5000, 3);

        Loja recarregada = new Loja(caminho);
        List<Loja.Item> itens = recarregada.listar(null, null);
        assertEquals(1, itens.size());
        assertEquals("Mouse | com \\ barra", itens.get(0).nome());
        // próximo id continua após o maior existente
        assertEquals(2L, recarregada.criar("Teclado", "Periféricos", 10000, 1).id());
    }

    @Test
    void registrarEntradaESaidaAjustaEstoqueEHistorico() {
        Loja loja = novaLoja();
        Loja.Item item = loja.criar("Teclado", "Periféricos", 10000, 10);

        Loja.Movimentacao entrada = loja.registrarMovimentacao(item.id(), "entrada", 5, "Compra");
        assertEquals(1L, entrada.id());
        assertEquals(item.id(), entrada.itemId());
        assertEquals("entrada", entrada.tipo());
        assertEquals(5, entrada.quantidade());
        assertEquals("Compra", entrada.motivo());
        assertNotNull(entrada.criadoEm());
        assertEquals(15, loja.buscarOuFalhar(item.id()).estoque());

        Loja.Movimentacao saida = loja.registrarMovimentacao(item.id(), "SAIDA", 3, null);
        assertEquals(2L, saida.id());
        assertEquals("saida", saida.tipo());
        assertEquals("", saida.motivo());
        assertEquals(12, loja.buscarOuFalhar(item.id()).estoque());

        // histórico do item: mais recente primeiro
        List<Loja.Movimentacao> historico = loja.listarMovimentacoesDoItem(item.id());
        assertEquals(2, historico.size());
        assertEquals(2L, historico.get(0).id());
        assertEquals(1L, historico.get(1).id());
    }

    @Test
    void saidaSemEstoqueRetorna422SemAlterarNada() {
        Loja loja = novaLoja();
        Loja.Item item = loja.criar("Mouse", "Periféricos", 5000, 2);

        RegraException erro = assertThrows(RegraException.class,
                () -> loja.registrarMovimentacao(item.id(), "saida", 3, "Venda"));
        assertEquals(422, erro.getStatus());
        // estoque e histórico intactos, e o próximo id não foi consumido
        assertEquals(2, loja.buscarOuFalhar(item.id()).estoque());
        assertTrue(loja.listarMovimentacoesDoItem(item.id()).isEmpty());
        assertEquals(1L, loja.registrarMovimentacao(item.id(), "entrada", 1, "Compra").id());
        assertEquals(3, loja.buscarOuFalhar(item.id()).estoque());
    }

    @Test
    void registrarMovimentacaoValidaTipoQuantidadeMotivoEItem() {
        Loja loja = novaLoja();
        Loja.Item item = loja.criar("Mouse", "Periféricos", 5000, 2);

        RegraException tipoInvalido = assertThrows(RegraException.class,
                () -> loja.registrarMovimentacao(item.id(), "transferencia", 1, "X"));
        assertEquals(400, tipoInvalido.getStatus());
        assertEquals(400, assertThrows(RegraException.class,
                () -> loja.registrarMovimentacao(item.id(), null, 1, "X")).getStatus());
        assertEquals(400, assertThrows(RegraException.class,
                () -> loja.registrarMovimentacao(item.id(), "entrada", 0, "X")).getStatus());
        assertEquals(400, assertThrows(RegraException.class,
                () -> loja.registrarMovimentacao(item.id(), "entrada", -1, "X")).getStatus());
        assertEquals(400, assertThrows(RegraException.class,
                () -> loja.registrarMovimentacao(item.id(), "entrada", 1, "x".repeat(201))).getStatus());

        RegraException naoEncontrado = assertThrows(RegraException.class,
                () -> loja.registrarMovimentacao(999L, "entrada", 1, "X"));
        assertEquals(404, naoEncontrado.getStatus());
        assertEquals(404, assertThrows(RegraException.class,
                () -> loja.listarMovimentacoesDoItem(999L)).getStatus());

        // nenhuma validação falha pode ter alterado estoque ou histórico
        assertEquals(2, loja.buscarOuFalhar(item.id()).estoque());
        assertTrue(loja.listarMovimentacoesDoItem(item.id()).isEmpty());
    }

    @Test
    void listarMovimentacoesFiltraPorTipoEItemIdEmOrdemDesc() {
        Loja loja = novaLoja();
        Loja.Item teclado = loja.criar("Teclado", "Periféricos", 10000, 10);
        Loja.Item mouse = loja.criar("Mouse", "Periféricos", 5000, 10);
        loja.registrarMovimentacao(teclado.id(), "entrada", 5, "Compra");
        loja.registrarMovimentacao(mouse.id(), "entrada", 2, "Compra");
        loja.registrarMovimentacao(teclado.id(), "saida", 1, "Venda");

        List<Loja.Movimentacao> todas = loja.listarMovimentacoes(null, null);
        assertEquals(3, todas.size());
        assertEquals(3L, todas.get(0).id());

        List<Loja.Movimentacao> saidas = loja.listarMovimentacoes("saida", null);
        assertEquals(1, saidas.size());
        assertEquals("saida", saidas.get(0).tipo());

        List<Loja.Movimentacao> doMouse = loja.listarMovimentacoes(null, mouse.id());
        assertEquals(1, doMouse.size());
        assertEquals(mouse.id(), doMouse.get(0).itemId());

        assertEquals(400, assertThrows(RegraException.class,
                () -> loja.listarMovimentacoes("outro", null)).getStatus());
        assertEquals(404, assertThrows(RegraException.class,
                () -> loja.listarMovimentacoes(null, 999L)).getStatus());
    }

    @Test
    void resumoMensalSomandoEntradasSaidas() {
        Loja loja = novaLoja();
        Loja.Item item = loja.criar("Teclado", "Periféricos", 10000, 10);
        loja.registrarMovimentacao(item.id(), "entrada", 5, "Compra");
        loja.registrarMovimentacao(item.id(), "saida", 2, "Venda");

        String mesAtual = YearMonth.now(ZoneOffset.UTC).toString();
        Loja.ResumoMovimentacoes r = loja.resumirMovimentacoes(mesAtual);
        assertEquals(mesAtual, r.mes());
        assertEquals(5L, r.entradas());
        assertEquals(2L, r.saidas());
        assertEquals(3L, r.saldo());
        assertEquals(2L, r.totalMovimentacoes());

        // mês sem movimentações e mês corrente via resumo geral (aditivo)
        Loja.ResumoMovimentacoes vazio = loja.resumirMovimentacoes("2000-01");
        assertEquals(0L, vazio.entradas());
        assertEquals(0L, vazio.totalMovimentacoes());
        assertEquals(5L, loja.resumir().entradasMesCorrente());
        assertEquals(2L, loja.resumir().saidasMesCorrente());
        assertEquals(0L, loja.resumirMovimentacoes(null).entradas() - 5L);

        assertEquals(400, assertThrows(RegraException.class,
                () -> loja.resumirMovimentacoes("2026-13")).getStatus());
        assertEquals(400, assertThrows(RegraException.class,
                () -> loja.resumirMovimentacoes("2026/01")).getStatus());
        assertEquals(400, assertThrows(RegraException.class,
                () -> loja.resumirMovimentacoes("2026-1")).getStatus());
    }

    @Test
    void removerItemRemoveMovimentacoesAssociadas() {
        Loja loja = novaLoja();
        Loja.Item item = loja.criar("Teclado", "Periféricos", 10000, 10);
        loja.registrarMovimentacao(item.id(), "entrada", 5, "Compra");
        loja.remover(item.id());
        assertTrue(loja.listarMovimentacoes(null, null).isEmpty());
        assertEquals(404, assertThrows(RegraException.class,
                () -> loja.listarMovimentacoesDoItem(item.id())).getStatus());
    }

    @Test
    void persistenciaMovimentacoesComEscapeERecarga() {
        Path caminho = tempDir.resolve("itens.txt");
        Loja loja = new Loja(caminho);
        Loja.Item item = loja.criar("Mouse | com \\ barra", "Periféricos", 5000, 3);
        loja.registrarMovimentacao(item.id(), "entrada", 2, "Compra | filial \\ centro");
        loja.registrarMovimentacao(item.id(), "saida", 1, "Venda");

        Loja recarregada = new Loja(caminho);
        assertEquals(4, recarregada.buscarOuFalhar(item.id()).estoque());
        List<Loja.Movimentacao> movs = recarregada.listarMovimentacoesDoItem(item.id());
        assertEquals(2, movs.size());
        assertEquals("Compra | filial \\ centro", movs.get(1).motivo());
        // próximo id de movimentação continua após o maior existente
        assertEquals(3L, recarregada.registrarMovimentacao(item.id(), "entrada", 1, "Compra").id());
    }

    @Test
    void arquivoLegadoSemMovimentacoesCarregaNormalmente() throws Exception {
        Path caminho = tempDir.resolve("legado.txt");
        Files.write(caminho, List.of(
                "1|Teclado|Periféricos|19990|10|2024-01-01T00:00:00Z",
                "MOV|1|1|entrada|5|Compra antiga|2024-05-10T12:00:00Z",
                "2|Mouse|Periféricos|5000|3|2024-01-02T00:00:00Z"), StandardCharsets.UTF_8);

        Loja loja = new Loja(caminho);
        assertEquals(2, loja.listar(null, null).size());
        assertEquals(1, loja.listarMovimentacoesDoItem(1L).size());
        assertTrue(loja.listarMovimentacoesDoItem(2L).isEmpty());

        Loja.ResumoMovimentacoes maio = loja.resumirMovimentacoes("2024-05");
        assertEquals(5L, maio.entradas());
        assertEquals(1L, maio.totalMovimentacoes());

        // sem histórico para o novo item, ids continuam a partir dos maiores do arquivo
        assertEquals(2L, loja.registrarMovimentacao(2L, "saida", 1, "Venda").id());
        assertEquals(2, loja.buscarOuFalhar(2L).estoque());
    }

    @Test
    void arquivoLegadoSomenteItensSemMovimentacoes() throws Exception {
        Path caminho = tempDir.resolve("so-itens.txt");
        Files.write(caminho, List.of(
                "7|Cadeira|Móveis|30000|1|2024-01-01T00:00:00Z"), StandardCharsets.UTF_8);
        Loja loja = new Loja(caminho);
        assertTrue(loja.listarMovimentacoes(null, null).isEmpty());
        assertTrue(loja.listarMovimentacoesDoItem(7L).isEmpty());
        assertEquals(1L, loja.registrarMovimentacao(7L, "entrada", 4, "Compra").id());
        assertEquals(5, loja.buscarOuFalhar(7L).estoque());
        assertEquals(8L, loja.criar("Mesa", "Móveis", 40000, 1).id());
    }
}

package br.com.m1000.estoque;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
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
}

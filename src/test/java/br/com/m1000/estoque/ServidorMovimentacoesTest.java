package br.com.m1000.estoque;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.YearMonth;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Testes HTTP das movimentações com servidor em porta efêmera (0), sem rede externa. */
class ServidorMovimentacoesTest {

    @TempDir
    Path tempDir;

    private Loja loja;
    private Servidor servidor;
    private HttpClient client;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        loja = new Loja(tempDir.resolve("itens.txt"));
        servidor = new Servidor(loja, 0);
        servidor.start();
        client = HttpClient.newHttpClient();
        base = "http://127.0.0.1:" + servidor.portaAtual();
    }

    @AfterEach
    void tearDown() {
        servidor.parar();
    }

    private HttpResponse<String> enviar(String metodo, String caminho, String corpo) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + caminho))
                .header("Content-Type", "application/json");
        if ("GET".equals(metodo)) {
            builder.GET();
        } else {
            builder.method(metodo, HttpRequest.BodyPublishers.ofString(corpo == null ? "" : corpo));
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void postEntradaESaidaAtualizaEstoqueEListaEmOrdemDesc() throws Exception {
        HttpResponse<String> criado = enviar("POST", "/itens",
                "{\"nome\":\"Teclado\",\"categoria\":\"Periféricos\",\"precoCentavos\":19990,\"estoque\":10}");
        assertEquals(201, criado.statusCode());
        assertTrue(criado.body().contains("\"id\":1"), criado.body());

        HttpResponse<String> entrada = enviar("POST", "/itens/1/movimentacoes",
                "{\"tipo\":\"entrada\",\"quantidade\":5,\"motivo\":\"Compra\"}");
        assertEquals(201, entrada.statusCode(), entrada.body());
        assertTrue(entrada.body().contains("\"itemId\":1"), entrada.body());
        assertTrue(entrada.body().contains("\"tipo\":\"entrada\""), entrada.body());
        assertTrue(entrada.body().contains("\"quantidade\":5"), entrada.body());
        assertTrue(entrada.body().contains("\"motivo\":\"Compra\""), entrada.body());

        HttpResponse<String> saida = enviar("POST", "/itens/1/movimentacoes",
                "{\"tipo\":\"saida\",\"quantidade\":2}");
        assertEquals(201, saida.statusCode(), saida.body());
        assertTrue(saida.body().contains("\"motivo\":\"\""), saida.body());

        HttpResponse<String> item = enviar("GET", "/itens/1", null);
        assertEquals(200, item.statusCode());
        assertTrue(item.body().contains("\"estoque\":13"), item.body());

        HttpResponse<String> lista = enviar("GET", "/itens/1/movimentacoes", null);
        assertEquals(200, lista.statusCode());
        assertTrue(lista.body().indexOf("\"tipo\":\"saida\"") < lista.body().indexOf("\"tipo\":\"entrada\""),
                lista.body());
    }

    @Test
    void postSaidaSemEstoque422SemAlterarEstoqueNemHistorico() throws Exception {
        loja.criar("Mouse", "Periféricos", 5000, 2);

        HttpResponse<String> r = enviar("POST", "/itens/1/movimentacoes",
                "{\"tipo\":\"saida\",\"quantidade\":3,\"motivo\":\"Venda\"}");
        assertEquals(422, r.statusCode(), r.body());
        assertTrue(r.body().contains("\"erro\":"), r.body());

        HttpResponse<String> item = enviar("GET", "/itens/1", null);
        assertTrue(item.body().contains("\"estoque\":2"), item.body());
        HttpResponse<String> lista = enviar("GET", "/itens/1/movimentacoes", null);
        assertEquals("[]", lista.body());
    }

    @Test
    void postItemInexistente404EValidacoes400() throws Exception {
        loja.criar("Mouse", "Periféricos", 5000, 2);

        assertEquals(404, enviar("POST", "/itens/999/movimentacoes",
                "{\"tipo\":\"entrada\",\"quantidade\":1}").statusCode());
        assertEquals(404, enviar("GET", "/itens/999/movimentacoes", null).statusCode());

        assertEquals(400, enviar("POST", "/itens/1/movimentacoes",
                "{\"tipo\":\"outro\",\"quantidade\":1}").statusCode());
        assertEquals(400, enviar("POST", "/itens/1/movimentacoes",
                "{\"tipo\":\"entrada\",\"quantidade\":0}").statusCode());
        assertEquals(400, enviar("POST", "/itens/1/movimentacoes",
                "{\"tipo\":\"entrada\",\"quantidade\":-1}").statusCode());
        assertEquals(400, enviar("POST", "/itens/1/movimentacoes",
                "{\"tipo\":\"entrada\"}").statusCode());
        assertEquals(400, enviar("POST", "/itens/1/movimentacoes",
                "{\"quantidade\":1}").statusCode());
        assertEquals(400, enviar("POST", "/itens/abc/movimentacoes",
                "{\"tipo\":\"entrada\",\"quantidade\":1}").statusCode());
        assertEquals(405, enviar("DELETE", "/itens/1/movimentacoes", null).statusCode());

        HttpResponse<String> item = enviar("GET", "/itens/1", null);
        assertTrue(item.body().contains("\"estoque\":2"), item.body());
        assertEquals("[]", enviar("GET", "/itens/1/movimentacoes", null).body());
    }

    @Test
    void listarGlobalComFiltrosEResumoMensal() throws Exception {
        Loja.Item teclado = loja.criar("Teclado", "Periféricos", 10000, 10);
        Loja.Item mouse = loja.criar("Mouse", "Periféricos", 5000, 10);
        loja.registrarMovimentacao(teclado.id(), "entrada", 5, "Compra");
        loja.registrarMovimentacao(mouse.id(), "entrada", 2, "Compra");
        loja.registrarMovimentacao(teclado.id(), "saida", 1, "Venda");

        HttpResponse<String> todas = enviar("GET", "/movimentacoes", null);
        assertEquals(200, todas.statusCode());
        assertTrue(todas.body().indexOf("\"id\":3") < todas.body().indexOf("\"id\":1"), todas.body());

        HttpResponse<String> entradas = enviar("GET", "/movimentacoes?tipo=entrada", null);
        assertEquals(200, entradas.statusCode());
        assertTrue(entradas.body().contains("\"tipo\":\"entrada\""), entradas.body());
        assertTrue(!entradas.body().contains("\"tipo\":\"saida\""), entradas.body());

        HttpResponse<String> doMouse = enviar("GET", "/movimentacoes?itemId=" + mouse.id(), null);
        assertEquals(200, doMouse.statusCode());
        assertTrue(doMouse.body().contains("\"itemId\":2"), doMouse.body());
        assertTrue(!doMouse.body().contains("\"itemId\":1"), doMouse.body());

        assertEquals(400, enviar("GET", "/movimentacoes?tipo=outro", null).statusCode());
        assertEquals(400, enviar("GET", "/movimentacoes?itemId=abc", null).statusCode());
        assertEquals(404, enviar("GET", "/movimentacoes?itemId=999", null).statusCode());

        String mesAtual = YearMonth.now(ZoneOffset.UTC).toString();
        HttpResponse<String> resumo = enviar("GET", "/resumo/movimentacoes?mes=" + mesAtual, null);
        assertEquals(200, resumo.statusCode(), resumo.body());
        assertTrue(resumo.body().contains("\"mes\":\"" + mesAtual + "\""), resumo.body());
        assertTrue(resumo.body().contains("\"entradas\":7"), resumo.body());
        assertTrue(resumo.body().contains("\"saidas\":1"), resumo.body());
        assertTrue(resumo.body().contains("\"saldo\":6"), resumo.body());
        assertTrue(resumo.body().contains("\"totalMovimentacoes\":3"), resumo.body());

        // sem ?mes= usa o mês corrente; mês inválido é 400
        HttpResponse<String> resumoSemMes = enviar("GET", "/resumo/movimentacoes", null);
        assertEquals(200, resumoSemMes.statusCode());
        assertTrue(resumoSemMes.body().contains("\"entradas\":7"), resumoSemMes.body());
        assertEquals(400, enviar("GET", "/resumo/movimentacoes?mes=2026-13", null).statusCode());
        assertEquals(400, enviar("GET", "/resumo/movimentacoes?mes=2026/01", null).statusCode());

        // /resumo existente ganha os campos do mês corrente de forma aditiva
        HttpResponse<String> resumoGeral = enviar("GET", "/resumo", null);
        assertEquals(200, resumoGeral.statusCode());
        assertTrue(resumoGeral.body().contains("\"totalItens\":2"), resumoGeral.body());
        assertTrue(resumoGeral.body().contains("\"entradasMesCorrente\":7"), resumoGeral.body());
        assertTrue(resumoGeral.body().contains("\"saidasMesCorrente\":1"), resumoGeral.body());
    }
}

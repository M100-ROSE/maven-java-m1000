package br.com.m1000.estoque;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Servidor HTTP somente com JDK (com.sun.net.httpserver). JSON montado à mão. */
public class Servidor {

    private final Loja loja;
    private final int porta;
    private HttpServer servidor;

    public Servidor(Loja loja, int porta) {
        this.loja = loja;
        this.porta = porta;
    }

    public void start() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress(porta), 0);
        servidor.createContext("/", exchange -> {
            try {
                rotear(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestURI().getRawQuery(), exchange.getRequestBody(),
                        (status, corpo) -> enviar(exchange, status, corpo));
            } catch (RegraException e) {
                enviar(exchange, e.getStatus(), "{\"erro\":" + jsonTexto(e.getMessage()) + "}");
            } catch (Exception e) {
                enviar(exchange, 500, "{\"erro\":\"Erro interno\"}");
            }
        });
        servidor.setExecutor(Executors.newFixedThreadPool(4));
        servidor.start();
    }

    public void parar() {
        if (servidor != null) {
            servidor.stop(0);
            if (servidor.getExecutor() instanceof ExecutorService executor) {
                executor.shutdownNow();
            }
        }
    }

    /** Porta efetiva (com porta 0, a porta efêmera atribuída pelo sistema). */
    public int portaAtual() {
        return servidor != null ? servidor.getAddress().getPort() : porta;
    }

    private interface Responder {
        void responder(int status, String corpo) throws IOException;
    }

    private void rotear(String metodo, String caminho, String queryBruta, InputStream corpoStream,
                        Responder responder) throws IOException {
        Map<String, String> query = parseQuery(queryBruta);
        if ("/saude".equals(caminho)) {
            if (!"GET".equals(metodo)) {
                throw new RegraException("Método não permitido", 405);
            }
            responder.responder(200, "{\"status\":\"ok\"}");
            return;
        }
        if ("/resumo/movimentacoes".equals(caminho)) {
            if (!"GET".equals(metodo)) {
                throw new RegraException("Método não permitido", 405);
            }
            Loja.ResumoMovimentacoes r = loja.resumirMovimentacoes(query.get("mes"));
            responder.responder(200, resumoMovimentacoesJson(r));
            return;
        }
        if ("/resumo".equals(caminho)) {
            if (!"GET".equals(metodo)) {
                throw new RegraException("Método não permitido", 405);
            }
            Loja.Resumo r = loja.resumir();
            Loja.ResumoMovimentacoes mesCorrente = loja.resumirMovimentacoes(null);
            responder.responder(200, "{\"totalItens\":" + r.totalItens()
                    + ",\"totalUnidades\":" + r.totalUnidades()
                    + ",\"valorEstoqueCentavos\":" + r.valorEstoqueCentavos()
                    + ",\"totalCategorias\":" + r.totalCategorias()
                    + ",\"mesCorrente\":" + jsonTexto(mesCorrente.mes())
                    + ",\"entradasMesCorrente\":" + r.entradasMesCorrente()
                    + ",\"saidasMesCorrente\":" + r.saidasMesCorrente() + "}");
            return;
        }
        if ("/movimentacoes".equals(caminho)) {
            if (!"GET".equals(metodo)) {
                throw new RegraException("Método não permitido", 405);
            }
            Long itemId = parseItemIdQuery(query.get("itemId"));
            List<Loja.Movimentacao> movs = loja.listarMovimentacoes(query.get("tipo"), itemId);
            responder.responder(200, movimentacoesJson(movs));
            return;
        }
        if ("/itens".equals(caminho)) {
            if ("GET".equals(metodo)) {
                List<Loja.Item> itens = loja.listar(query.get("categoria"), query.get("busca"));
                StringBuilder sb = new StringBuilder("[");
                for (int i = 0; i < itens.size(); i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(itemJson(itens.get(i)));
                }
                sb.append(']');
                responder.responder(200, sb.toString());
                return;
            }
            if ("POST".equals(metodo)) {
                String corpo = ler(corpoStream);
                Loja.Item item = loja.criar(extrairTexto(corpo, "nome"), extrairTexto(corpo, "categoria"),
                        extrairLong(corpo, "precoCentavos"), extrairInt(corpo, "estoque"));
                responder.responder(201, itemJson(item));
                return;
            }
            throw new RegraException("Método não permitido", 405);
        }
        if (caminho.startsWith("/itens/")) {
            String resto = caminho.substring("/itens/".length());
            String[] partes = resto.split("/", -1);
            if (partes.length == 2 && "movimentacoes".equals(partes[1])) {
                long itemId = parseId(partes[0]);
                if ("GET".equals(metodo)) {
                    responder.responder(200, movimentacoesJson(loja.listarMovimentacoesDoItem(itemId)));
                    return;
                }
                if ("POST".equals(metodo)) {
                    String corpo = ler(corpoStream);
                    Loja.Movimentacao mov = loja.registrarMovimentacao(itemId,
                            extrairTexto(corpo, "tipo"), extrairInt(corpo, "quantidade"),
                            extrairTextoOpcional(corpo, "motivo"));
                    responder.responder(201, movimentacaoJson(mov));
                    return;
                }
                throw new RegraException("Método não permitido", 405);
            }
            if (partes.length != 1) {
                throw new RegraException("Rota não encontrada", 404);
            }
            long id = parseId(partes[0]);
            if ("GET".equals(metodo)) {
                responder.responder(200, itemJson(loja.buscarOuFalhar(id)));
                return;
            }
            if ("PUT".equals(metodo)) {
                String corpo = ler(corpoStream);
                Loja.Item item = loja.atualizar(id, extrairTexto(corpo, "nome"),
                        extrairTexto(corpo, "categoria"), extrairLong(corpo, "precoCentavos"),
                        extrairInt(corpo, "estoque"));
                responder.responder(200, itemJson(item));
                return;
            }
            if ("DELETE".equals(metodo)) {
                loja.remover(id);
                responder.responder(200, "{\"ok\":true}");
                return;
            }
            throw new RegraException("Método não permitido", 405);
        }
        throw new RegraException("Rota não encontrada", 404);
    }

    private static long parseId(String texto) {
        try {
            return Long.parseLong(texto);
        } catch (NumberFormatException e) {
            throw new RegraException("Id inválido", 400);
        }
    }

    private static String itemJson(Loja.Item item) {
        return "{\"id\":" + item.id()
                + ",\"nome\":" + jsonTexto(item.nome())
                + ",\"categoria\":" + jsonTexto(item.categoria())
                + ",\"precoCentavos\":" + item.precoCentavos()
                + ",\"estoque\":" + item.estoque()
                + ",\"criadoEm\":" + jsonTexto(item.criadoEm()) + "}";
    }

    private static String movimentacaoJson(Loja.Movimentacao m) {
        return "{\"id\":" + m.id()
                + ",\"itemId\":" + m.itemId()
                + ",\"tipo\":" + jsonTexto(m.tipo())
                + ",\"quantidade\":" + m.quantidade()
                + ",\"motivo\":" + jsonTexto(m.motivo())
                + ",\"criadoEm\":" + jsonTexto(m.criadoEm()) + "}";
    }

    private static String movimentacoesJson(List<Loja.Movimentacao> movs) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < movs.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(movimentacaoJson(movs.get(i)));
        }
        sb.append(']');
        return sb.toString();
    }

    private static String resumoMovimentacoesJson(Loja.ResumoMovimentacoes r) {
        return "{\"mes\":" + jsonTexto(r.mes())
                + ",\"entradas\":" + r.entradas()
                + ",\"saidas\":" + r.saidas()
                + ",\"saldo\":" + r.saldo()
                + ",\"totalMovimentacoes\":" + r.totalMovimentacoes() + "}";
    }

    private static Long parseItemIdQuery(String valor) {
        if (valor == null || valor.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(valor.trim());
        } catch (NumberFormatException e) {
            throw new RegraException("itemId inválido", 400);
        }
    }

    static String jsonTexto(String valor) {
        if (valor == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append('"');
        for (int i = 0; i < valor.length(); i++) {
            char c = valor.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String ler(InputStream in) throws IOException {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseQuery(String queryBruta) {
        Map<String, String> mapa = new HashMap<>();
        if (queryBruta == null || queryBruta.isBlank()) {
            return mapa;
        }
        for (String par : queryBruta.split("&")) {
            int eq = par.indexOf('=');
            if (eq >= 0) {
                mapa.put(URLDecoder.decode(par.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(par.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return mapa;
    }

    // Parser JSON mínimo, suficiente para os corpos desta API.
    static String extrairTexto(String corpo, String campo) {
        int idx = corpo.indexOf("\"" + campo + "\"");
        if (idx < 0) {
            throw new RegraException("Campo obrigatório ausente: " + campo, 400);
        }
        int doisPontos = corpo.indexOf(':', idx);
        if (doisPontos < 0) {
            throw new RegraException("JSON inválido", 400);
        }
        int i = doisPontos + 1;
        while (i < corpo.length() && Character.isWhitespace(corpo.charAt(i))) {
            i++;
        }
        if (i >= corpo.length() || corpo.charAt(i) != '"') {
            throw new RegraException("Campo deve ser texto: " + campo, 400);
        }
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < corpo.length()) {
            char c = corpo.charAt(i);
            if (c == '\\' && i + 1 < corpo.length()) {
                char n = corpo.charAt(i + 1);
                switch (n) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (i + 5 < corpo.length()) {
                            sb.append((char) Integer.parseInt(corpo.substring(i + 2, i + 6), 16));
                            i += 4;
                        } else {
                            sb.append(n);
                        }
                    }
                    default -> sb.append(n);
                }
                i += 2;
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
                i++;
            }
        }
        throw new RegraException("JSON inválido", 400);
    }

    /** Campo texto opcional: ausente vira null; presente inválido continua 400. */
    static String extrairTextoOpcional(String corpo, String campo) {
        if (corpo == null || corpo.indexOf("\"" + campo + "\"") < 0) {
            return null;
        }
        return extrairTexto(corpo, campo);
    }

    static long extrairLong(String corpo, String campo) {
        int idx = corpo.indexOf("\"" + campo + "\"");
        if (idx < 0) {
            throw new RegraException("Campo obrigatório ausente: " + campo, 400);
        }
        int doisPontos = corpo.indexOf(':', idx);
        int i = doisPontos + 1;
        while (i < corpo.length() && Character.isWhitespace(corpo.charAt(i))) {
            i++;
        }
        int inicio = i;
        if (i < corpo.length() && corpo.charAt(i) == '-') {
            i++;
        }
        while (i < corpo.length() && Character.isDigit(corpo.charAt(i))) {
            i++;
        }
        if (inicio == i) {
            throw new RegraException("Campo deve ser número inteiro: " + campo, 400);
        }
        if (i < corpo.length()) {
            char proximo = corpo.charAt(i);
            if (proximo == '.' || proximo == 'e' || proximo == 'E') {
                throw new RegraException("Campo deve ser número inteiro: " + campo, 400);
            }
        }
        try {
            return Long.parseLong(corpo.substring(inicio, i));
        } catch (NumberFormatException e) {
            throw new RegraException("Campo deve ser número inteiro: " + campo, 400);
        }
    }

    static int extrairInt(String corpo, String campo) {
        long valor = extrairLong(corpo, campo);
        if (valor > Integer.MAX_VALUE || valor < Integer.MIN_VALUE) {
            throw new RegraException("Campo fora do intervalo: " + campo, 400);
        }
        return (int) valor;
    }

    private static void enviar(com.sun.net.httpserver.HttpExchange exchange, int status, String corpo)
            throws IOException {
        byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}

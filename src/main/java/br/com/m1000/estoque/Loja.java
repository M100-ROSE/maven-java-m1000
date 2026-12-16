package br.com.m1000.estoque;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Regras de negócio e persistência da loja de estoque.
 * Persistência em arquivo texto: id|nome|categoria|precoCentavos|estoque|criadoEm
 * com escape de '\' e '|' nos campos textuais. Dinheiro sempre em centavos inteiros.
 */
public class Loja {

    public record Item(long id, String nome, String categoria, long precoCentavos, int estoque, String criadoEm) {
    }

    public record Resumo(long totalItens, long totalUnidades, long valorEstoqueCentavos, long totalCategorias) {
    }

    private final Path caminho;
    private final List<Item> itens = new ArrayList<>();
    private long proximoId = 1;

    public Loja(Path caminho) {
        this.caminho = caminho;
        carregar();
    }

    public synchronized List<Item> listar(String categoria, String busca) {
        String cat = categoria == null ? "" : categoria.trim().toLowerCase();
        String texto = busca == null ? "" : busca.trim().toLowerCase();
        List<Item> resultado = new ArrayList<>();
        for (Item item : itens) {
            if (!cat.isEmpty() && !item.categoria().toLowerCase().equals(cat)) {
                continue;
            }
            if (!texto.isEmpty()
                    && !item.nome().toLowerCase().contains(texto)
                    && !item.categoria().toLowerCase().contains(texto)) {
                continue;
            }
            resultado.add(item);
        }
        return resultado;
    }

    public synchronized Optional<Item> buscar(long id) {
        return itens.stream().filter(i -> i.id() == id).findFirst();
    }

    public synchronized Item buscarOuFalhar(long id) {
        return buscar(id).orElseThrow(() -> new RegraException("Item não encontrado", 404));
    }

    public synchronized Item criar(String nome, String categoria, long precoCentavos, int estoque) {
        validar(nome, categoria, precoCentavos, estoque);
        Item item = new Item(proximoId++, nome.trim(), categoria.trim(), precoCentavos, estoque,
                Instant.now().toString());
        itens.add(item);
        salvar();
        return item;
    }

    public synchronized Item atualizar(long id, String nome, String categoria, long precoCentavos, int estoque) {
        validar(nome, categoria, precoCentavos, estoque);
        Item atual = buscarOuFalhar(id);
        Item atualizado = new Item(atual.id(), nome.trim(), categoria.trim(), precoCentavos, estoque,
                atual.criadoEm());
        int indice = itens.indexOf(atual);
        itens.set(indice, atualizado);
        salvar();
        return atualizado;
    }

    public synchronized void remover(long id) {
        Item atual = buscarOuFalhar(id);
        itens.remove(atual);
        salvar();
    }

    public synchronized Resumo resumir() {
        long totalUnidades = 0;
        long valor = 0;
        Set<String> categorias = new HashSet<>();
        for (Item item : itens) {
            totalUnidades += item.estoque();
            valor += item.precoCentavos() * (long) item.estoque();
            categorias.add(item.categoria().toLowerCase());
        }
        return new Resumo(itens.size(), totalUnidades, valor, categorias.size());
    }

    private static void validar(String nome, String categoria, long precoCentavos, int estoque) {
        if (nome == null || nome.trim().isEmpty()) {
            throw new RegraException("Nome é obrigatório", 400);
        }
        if (nome.trim().length() > 100) {
            throw new RegraException("Nome deve ter no máximo 100 caracteres", 400);
        }
        if (categoria == null || categoria.trim().isEmpty()) {
            throw new RegraException("Categoria é obrigatória", 400);
        }
        if (categoria.trim().length() > 50) {
            throw new RegraException("Categoria deve ter no máximo 50 caracteres", 400);
        }
        if (precoCentavos < 0) {
            throw new RegraException("Preço não pode ser negativo", 400);
        }
        if (estoque < 0) {
            throw new RegraException("Estoque não pode ser negativo", 400);
        }
        if (estoque > 1_000_000) {
            throw new RegraException("Estoque máximo é 1000000", 400);
        }
    }

    public synchronized void salvar() {
        try {
            if (caminho.getParent() != null) {
                Files.createDirectories(caminho.getParent());
            }
            List<String> linhas = new ArrayList<>();
            for (Item item : itens) {
                linhas.add(item.id() + "|" + escapar(item.nome()) + "|" + escapar(item.categoria())
                        + "|" + item.precoCentavos() + "|" + item.estoque() + "|" + escapar(item.criadoEm()));
            }
            Files.write(caminho, linhas, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RegraException("Erro ao salvar dados: " + e.getMessage(), 500);
        }
    }

    public synchronized void carregar() {
        itens.clear();
        proximoId = 1;
        if (caminho == null || !Files.exists(caminho)) {
            return;
        }
        try {
            List<String> linhas = Files.readAllLines(caminho, StandardCharsets.UTF_8);
            for (String linha : linhas) {
                if (linha.isBlank()) {
                    continue;
                }
                List<String> p = dividirEscapado(linha);
                if (p.size() != 6) {
                    throw new RegraException("Linha inválida no arquivo de dados", 500);
                }
                Item item = new Item(Long.parseLong(p.get(0)), p.get(1), p.get(2),
                        Long.parseLong(p.get(3)), Integer.parseInt(p.get(4)), p.get(5));
                itens.add(item);
                proximoId = Math.max(proximoId, item.id() + 1);
            }
        } catch (IOException | NumberFormatException e) {
            throw new RegraException("Erro ao carregar dados: " + e.getMessage(), 500);
        }
    }

    static String escapar(String valor) {
        return valor.replace("\\", "\\\\").replace("|", "\\|");
    }

    static List<String> dividirEscapado(String linha) {
        List<String> partes = new ArrayList<>();
        StringBuilder atual = new StringBuilder();
        boolean escapado = false;
        for (int i = 0; i < linha.length(); i++) {
            char c = linha.charAt(i);
            if (escapado) {
                atual.append(c);
                escapado = false;
            } else if (c == '\\') {
                escapado = true;
            } else if (c == '|') {
                partes.add(atual.toString());
                atual.setLength(0);
            } else {
                atual.append(c);
            }
        }
        if (escapado) {
            atual.append('\\');
        }
        partes.add(atual.toString());
        return partes;
    }
}

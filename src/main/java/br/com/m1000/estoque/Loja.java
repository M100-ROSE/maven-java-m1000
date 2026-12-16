package br.com.m1000.estoque;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Regras de negócio e persistência da loja de estoque.
 * Persistência em arquivo texto, uma linha por registro, no mesmo arquivo:
 * item: id|nome|categoria|precoCentavos|estoque|criadoEm
 * movimentação: MOV|id|itemId|tipo|quantidade|motivo|criadoEm
 * com escape de '\' e '|' nos campos textuais. Dinheiro sempre em centavos inteiros.
 * Arquivos antigos contendo só linhas de item carregam normalmente (sem movimentações).
 */
public class Loja {

    public record Item(long id, String nome, String categoria, long precoCentavos, int estoque, String criadoEm) {
    }

    public record Resumo(long totalItens, long totalUnidades, long valorEstoqueCentavos, long totalCategorias,
                         long entradasMesCorrente, long saidasMesCorrente) {
    }

    /** tipo: "entrada" ou "saida". quantidade sempre > 0. criadoEm em ISO-8601 (Instant). */
    public record Movimentacao(long id, long itemId, String tipo, int quantidade, String motivo, String criadoEm) {
    }

    /** entradas/saidas: soma das quantidades no mês. saldo = entradas - saidas. */
    public record ResumoMovimentacoes(String mes, long entradas, long saidas, long saldo, long totalMovimentacoes) {
    }

    private final Path caminho;
    private final List<Item> itens = new ArrayList<>();
    private final List<Movimentacao> movimentacoes = new ArrayList<>();
    private long proximoId = 1;
    private long proximaMovimentacaoId = 1;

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
        // Exclusão do item remove também o histórico dele, na mesma persistência.
        movimentacoes.removeIf(m -> m.itemId() == id);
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
        ResumoMovimentacoes mes = calcularResumoMovimentacoes(mesAtual());
        return new Resumo(itens.size(), totalUnidades, valor, categorias.size(),
                mes.entradas(), mes.saidas());
    }

    /**
     * Registra entrada/saída de forma validada antes de mutar qualquer estado:
     * se a validação falhar (400/404/422), estoque, histórico e próximo id
     * permanecem intactos. Se a gravação em arquivo falhar após a mutação em
     * memória, a operação é revertida antes de propagar o erro 500.
     * Observação: a persistência é um arquivo texto único, sem transação de
     * banco; não há rollback de uma escrita já concluída em disco.
     */
    public synchronized Movimentacao registrarMovimentacao(long itemId, String tipo, int quantidade, String motivo) {
        String tipoNormalizado = validarTipo(tipo);
        if (quantidade <= 0) {
            throw new RegraException("Quantidade deve ser maior que zero", 400);
        }
        String motivoLimpo = motivo == null ? "" : motivo.trim();
        if (motivoLimpo.length() > 200) {
            throw new RegraException("Motivo deve ter no máximo 200 caracteres", 400);
        }
        Item atual = buscarOuFalhar(itemId);
        int novoEstoque;
        if ("entrada".equals(tipoNormalizado)) {
            long soma = (long) atual.estoque() + (long) quantidade;
            if (soma > Integer.MAX_VALUE) {
                throw new RegraException("Quantidade fora do intervalo", 400);
            }
            novoEstoque = (int) soma;
        } else {
            if (quantidade > atual.estoque()) {
                throw new RegraException("Estoque insuficiente para a saída", 422);
            }
            novoEstoque = atual.estoque() - quantidade;
        }
        Movimentacao movimentacao = new Movimentacao(proximaMovimentacaoId, itemId, tipoNormalizado,
                quantidade, motivoLimpo, Instant.now().toString());
        Item atualizado = new Item(atual.id(), atual.nome(), atual.categoria(), atual.precoCentavos(),
                novoEstoque, atual.criadoEm());
        int indice = itens.indexOf(atual);
        itens.set(indice, atualizado);
        movimentacoes.add(movimentacao);
        proximaMovimentacaoId++;
        try {
            salvar();
        } catch (RuntimeException e) {
            itens.set(indice, atual);
            movimentacoes.remove(movimentacao);
            proximaMovimentacaoId--;
            throw e;
        }
        return movimentacao;
    }

    /** Histórico do item, da mais recente para a mais antiga. Item inexistente: 404. */
    public synchronized List<Movimentacao> listarMovimentacoesDoItem(long itemId) {
        buscarOuFalhar(itemId);
        List<Movimentacao> resultado = new ArrayList<>();
        for (int i = movimentacoes.size() - 1; i >= 0; i--) {
            Movimentacao m = movimentacoes.get(i);
            if (m.itemId() == itemId) {
                resultado.add(m);
            }
        }
        return resultado;
    }

    /**
     * Lista global, da mais recente para a mais antiga.
     * tipo vazio/nulo lista todos; tipo inválido: 400. itemId informado de item
     * inexistente: 404.
     */
    public synchronized List<Movimentacao> listarMovimentacoes(String tipo, Long itemId) {
        String tipoNormalizado = null;
        if (tipo != null && !tipo.trim().isEmpty()) {
            tipoNormalizado = validarTipo(tipo);
        }
        if (itemId != null) {
            buscarOuFalhar(itemId.longValue());
        }
        List<Movimentacao> resultado = new ArrayList<>();
        for (int i = movimentacoes.size() - 1; i >= 0; i--) {
            Movimentacao m = movimentacoes.get(i);
            if (tipoNormalizado != null && !tipoNormalizado.equals(m.tipo())) {
                continue;
            }
            if (itemId != null && m.itemId() != itemId.longValue()) {
                continue;
            }
            resultado.add(m);
        }
        return resultado;
    }

    /** Resumo do mês AAAA-MM (nulo/vazio = mês corrente em UTC). Formato inválido: 400. */
    public synchronized ResumoMovimentacoes resumirMovimentacoes(String mes) {
        return calcularResumoMovimentacoes(parseMes(mes));
    }

    private static String validarTipo(String tipo) {
        if (tipo == null || tipo.trim().isEmpty()) {
            throw new RegraException("Tipo é obrigatório", 400);
        }
        String normalizado = tipo.trim().toLowerCase();
        if (!"entrada".equals(normalizado) && !"saida".equals(normalizado)) {
            throw new RegraException("Tipo deve ser entrada ou saida", 400);
        }
        return normalizado;
    }

    private static YearMonth mesAtual() {
        return YearMonth.now(ZoneOffset.UTC);
    }

    private static YearMonth parseMes(String mes) {
        if (mes == null || mes.trim().isEmpty()) {
            return mesAtual();
        }
        String texto = mes.trim();
        if (texto.length() != 7) {
            throw new RegraException("Mês deve estar no formato AAAA-MM", 400);
        }
        try {
            return YearMonth.parse(texto);
        } catch (DateTimeParseException e) {
            throw new RegraException("Mês deve estar no formato AAAA-MM", 400);
        }
    }

    private ResumoMovimentacoes calcularResumoMovimentacoes(YearMonth alvo) {
        long entradas = 0;
        long saidas = 0;
        long total = 0;
        for (Movimentacao m : movimentacoes) {
            YearMonth mesMov;
            try {
                mesMov = YearMonth.from(Instant.parse(m.criadoEm()).atZone(ZoneOffset.UTC));
            } catch (RuntimeException e) {
                continue;
            }
            if (!alvo.equals(mesMov)) {
                continue;
            }
            total++;
            if ("entrada".equals(m.tipo())) {
                entradas += m.quantidade();
            } else if ("saida".equals(m.tipo())) {
                saidas += m.quantidade();
            }
        }
        return new ResumoMovimentacoes(alvo.toString(), entradas, saidas, entradas - saidas, total);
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
            // Linhas de movimentação no mesmo arquivo, após os itens:
            // MOV|id|itemId|tipo|quantidade|motivo|criadoEm
            // Arquivos antigos (só itens) continuam válidos: nenhuma linha MOV é exigida.
            for (Movimentacao m : movimentacoes) {
                linhas.add("MOV|" + m.id() + "|" + m.itemId() + "|" + escapar(m.tipo())
                        + "|" + m.quantidade() + "|" + escapar(m.motivo()) + "|" + escapar(m.criadoEm()));
            }
            Files.write(caminho, linhas, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RegraException("Erro ao salvar dados: " + e.getMessage(), 500);
        }
    }

    public synchronized void carregar() {
        itens.clear();
        movimentacoes.clear();
        proximoId = 1;
        proximaMovimentacaoId = 1;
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
                if (!p.isEmpty() && "MOV".equals(p.get(0))) {
                    if (p.size() != 7) {
                        throw new RegraException("Linha inválida no arquivo de dados", 500);
                    }
                    Movimentacao m = new Movimentacao(Long.parseLong(p.get(1)), Long.parseLong(p.get(2)),
                            p.get(3), Integer.parseInt(p.get(4)), p.get(5), p.get(6));
                    movimentacoes.add(m);
                    proximaMovimentacaoId = Math.max(proximaMovimentacaoId, m.id() + 1);
                    continue;
                }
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

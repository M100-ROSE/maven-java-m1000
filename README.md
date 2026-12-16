# Estoque API — Java + Maven (JDK puro)

API de estoque em Java 21 usando **somente o JDK** (`com.sun.net.httpserver`), sem bibliotecas de JSON externas. Dinheiro é sempre tratado em **centavos inteiros** (`precoCentavos`).

## Novidades

### Movimentações de estoque

Nova funcionalidade: cada entrada ou saída de um item pode ser registrada como movimentação, ajustando o estoque e gravando o histórico na mesma operação.

- Modelo `Movimentacao`: `{id, itemId, tipo, quantidade, motivo, criadoEm}` — `tipo` é `"entrada"` ou `"saida"`, `quantidade` é inteiro `> 0`, `motivo` é opcional (máx. 200 caracteres, padrão `""`) e `criadoEm` é ISO-8601 (`Instant`).
- Registrar movimentação valida **tudo antes de mutar**: payload inválido → `400`, item inexistente → `404`, saída maior que o estoque → `422`. Nesses casos estoque, histórico e próximo id ficam intactos. Se a gravação em arquivo falhar após a mutação em memória, a operação é revertida. A persistência continua sendo um único arquivo texto (sem transação de banco), então não há rollback de uma escrita já concluída em disco.
- Listagens retornam da movimentação **mais recente para a mais antiga**.
- Excluir um item (`DELETE /itens/{id}`) também remove as movimentações dele, na mesma persistência.
- `PUT /itens/{id}` continua sendo ajuste direto de cadastro/estoque e **não** gera movimentação; para auditar entradas/saídas use os endpoints de movimentação.
- Resumo mensal em `GET /resumo/movimentacoes?mes=AAAA-MM` (sem `mes`, usa o mês corrente em UTC): `{mes, entradas, saidas, saldo, totalMovimentacoes}`, onde `entradas`/`saidas` são as **somas das quantidades** do mês e `saldo = entradas - saidas`.
- `GET /resumo` existente ganhou, de forma aditiva, `mesCorrente`, `entradasMesCorrente` e `saidasMesCorrente`.

## Como rodar

### Com Docker (recomendado)

```bash
docker build -t estoque-api .
docker run --rm -p 8080:8080 -v dados-maven:/dados estoque-api
```

Os testes JUnit 5 rodam **durante o build** da imagem (`mvn test` na etapa builder). Se um teste falhar, a imagem não é gerada.

### Com Docker Compose

```bash
docker compose up --build
```

### Local (requer JDK 21 + Maven)

```bash
mvn test
mvn exec:java
# ou
java -cp target/classes br.com.m1000.estoque.Main
```

## Variáveis de ambiente

| Variável | Padrão | Descrição |
|---|---|---|
| `PORTA` | `8080` | Porta HTTP |
| `DADOS_CAMINHO` | `dados/itens.txt` | Arquivo de persistência |

## Persistência

Arquivo texto com uma linha por item, seguida das linhas de movimentação (na mesma escrita):

```
id|nome|categoria|precoCentavos|estoque|criadoEm
MOV|id|itemId|tipo|quantidade|motivo|criadoEm
```

Os campos textuais escapam `\` e `|` (ex.: `Mouse \| com \\ barra`). Arquivos antigos contendo somente linhas de item continuam válidos e carregam normalmente, sem movimentações.

## Endpoints

| Método | Rota | Descrição |
|---|---|---|
| GET | `/saude` | `{"status":"ok"}` |
| GET | `/resumo` | Totais: itens, unidades, valor em centavos, categorias |
| GET | `/itens?categoria=&busca=` | Lista (filtros opcionais) |
| GET | `/itens/{id}` | Um item |
| POST | `/itens` | Cria item — corpo `{"nome","categoria","precoCentavos","estoque"}` → 201 |
| PUT | `/itens/{id}` | Atualiza item (mesmo corpo) |
| DELETE | `/itens/{id}` | Remove item e suas movimentações → `{"ok":true}` |
| POST | `/itens/{id}/movimentacoes` | Registra entrada/saída — corpo `{"tipo":"entrada"\|"saida","quantidade":inteiro > 0,"motivo":"opcional"}` → 201 com a movimentação criada |
| GET | `/itens/{id}/movimentacoes` | Histórico do item, mais recente primeiro (404 se o item não existir) |
| GET | `/movimentacoes?tipo=&itemId=` | Lista global (filtros opcionais; tipo inválido → 400, itemId inexistente → 404) |
| GET | `/resumo/movimentacoes?mes=AAAA-MM` | Resumo mensal `{mes,entradas,saidas,saldo,totalMovimentacoes}` (sem `mes`, mês corrente UTC; inválido → 400) |

Erros retornam `{"erro":"mensagem"}` com status 400 (validação), 404 (não encontrado), 405 (método não permitido), 422 (saída maior que o estoque) ou 500.

### Exemplo

```bash
curl -X POST http://localhost:8080/itens -H 'Content-Type: application/json' \
  -d '{"nome":"Teclado","categoria":"Periféricos","precoCentavos":19990,"estoque":10}'
curl http://localhost:8080/resumo
```

### Exemplo — movimentações

```bash
# Cria um item com estoque 10 (guarde o "id" retornado, ex.: 1)
curl -X POST http://localhost:8080/itens -H 'Content-Type: application/json' \
  -d '{"nome":"Teclado","categoria":"Periféricos","precoCentavos":19990,"estoque":10}'

# Entrada de 5 unidades → 201 {"id":1,"itemId":1,"tipo":"entrada","quantidade":5,"motivo":"Compra","criadoEm":"..."}
curl -X POST http://localhost:8080/itens/1/movimentacoes -H 'Content-Type: application/json' \
  -d '{"tipo":"entrada","quantidade":5,"motivo":"Compra"}'

# Saída de 2 unidades (estoque vai para 13)
curl -X POST http://localhost:8080/itens/1/movimentacoes -H 'Content-Type: application/json' \
  -d '{"tipo":"saida","quantidade":2,"motivo":"Venda"}'

# Saída maior que o estoque → 422 {"erro":"Estoque insuficiente para a saída"} (nada é alterado)
curl -i -X POST http://localhost:8080/itens/1/movimentacoes -H 'Content-Type: application/json' \
  -d '{"tipo":"saida","quantidade":99}'

# Item inexistente → 404; validações (tipo inválido, quantidade <= 0 etc.) → 400
curl -i -X POST http://localhost:8080/itens/999/movimentacoes -H 'Content-Type: application/json' \
  -d '{"tipo":"entrada","quantidade":1}'

# Histórico do item (mais recente primeiro) e lista global com filtros
curl http://localhost:8080/itens/1/movimentacoes
curl 'http://localhost:8080/movimentacoes?tipo=entrada&itemId=1'
curl 'http://localhost:8080/movimentacoes?tipo=saida'

# Resumo mensal (AAAA-MM) e resumo geral com entradas/saídas do mês corrente
curl 'http://localhost:8080/resumo/movimentacoes?mes=2026-12'
curl http://localhost:8080/resumo
```

Contrato do resumo mensal: `GET /resumo/movimentacoes?mes=AAAA-MM` → `200 {"mes":"2026-12","entradas":5,"saidas":2,"saldo":3,"totalMovimentacoes":2}`. `entradas`/`saidas` são somas de `quantidade` no mês; `saldo = entradas - saidas`. Sem `mes`, usa o mês corrente (UTC). Mês fora do formato `AAAA-MM` → `400`.

## Estrutura

- `src/main/java/br/com/m1000/estoque/Loja.java` — regras de negócio, records `Item`/`Resumo`/`Movimentacao`/`ResumoMovimentacoes`, persistência escapada.
- `RegraException.java` — erro com mensagem + status HTTP.
- `Servidor.java` — rotas HTTP e JSON montado à mão (com escape de aspas/controles).
- `Main.java` — lê `PORTA`/`DADOS_CAMINHO` e sobe o servidor.
- `src/test/java/.../LojaTest.java` — testes JUnit 5 da `Loja` (regras, persistência e compatibilidade com arquivo legado).
- `src/test/java/.../ServidorMovimentacoesTest.java` — testes HTTP das movimentações com servidor em porta efêmera (`new Servidor(loja, 0)`), sem rede externa.

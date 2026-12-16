# Estoque API — Java + Maven (JDK puro)

API de estoque em Java 21 usando **somente o JDK** (`com.sun.net.httpserver`), sem bibliotecas de JSON externas. Dinheiro é sempre tratado em **centavos inteiros** (`precoCentavos`).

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

Arquivo texto com uma linha por item:

```
id|nome|categoria|precoCentavos|estoque|criadoEm
```

Os campos textuais escapam `\` e `|` (ex.: `Mouse \| com \\ barra`).

## Endpoints

| Método | Rota | Descrição |
|---|---|---|
| GET | `/saude` | `{"status":"ok"}` |
| GET | `/resumo` | Totais: itens, unidades, valor em centavos, categorias |
| GET | `/itens?categoria=&busca=` | Lista (filtros opcionais) |
| GET | `/itens/{id}` | Um item |
| POST | `/itens` | Cria item — corpo `{"nome","categoria","precoCentavos","estoque"}` → 201 |
| PUT | `/itens/{id}` | Atualiza item (mesmo corpo) |
| DELETE | `/itens/{id}` | Remove → `{"ok":true}` |

Erros retornam `{"erro":"mensagem"}` com status 400 (validação), 404 (não encontrado) ou 500.

### Exemplo

```bash
curl -X POST http://localhost:8080/itens -H 'Content-Type: application/json' \
  -d '{"nome":"Teclado","categoria":"Periféricos","precoCentavos":19990,"estoque":10}'
curl http://localhost:8080/resumo
```

## Estrutura

- `src/main/java/br/com/m1000/estoque/Loja.java` — regras de negócio, records `Item`/`Resumo`, persistência escapada.
- `RegraException.java` — erro com mensagem + status HTTP.
- `Servidor.java` — rotas HTTP e JSON montado à mão (com escape de aspas/controles).
- `Main.java` — lê `PORTA`/`DADOS_CAMINHO` e sobe o servidor.
- `src/test/java/.../LojaTest.java` — testes JUnit 5 apenas da `Loja` (não sobem servidor).

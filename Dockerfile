FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /app
COPY . .
RUN mvn -q test && mvn -q package -DskipTests

FROM eclipse-temurin:21-jre-alpine
COPY --from=builder /app/target/estoque-api-1.0.0.jar /app.jar
ENV PORTA=8080 DADOS_CAMINHO=/dados/itens.txt
EXPOSE 8080
CMD ["java", "-cp", "/app.jar", "br.com.m1000.estoque.Main"]

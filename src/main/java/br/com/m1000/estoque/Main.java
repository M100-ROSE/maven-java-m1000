package br.com.m1000.estoque;

import java.nio.file.Path;

public class Main {
    public static void main(String[] args) throws Exception {
        int porta = 8080;
        String portaEnv = System.getenv("PORTA");
        if (portaEnv != null && !portaEnv.isBlank()) {
            porta = Integer.parseInt(portaEnv.trim());
        }
        String dadosEnv = System.getenv("DADOS_CAMINHO");
        Path caminho = (dadosEnv == null || dadosEnv.isBlank())
                ? Path.of("dados", "itens.txt")
                : Path.of(dadosEnv);

        Loja loja = new Loja(caminho);
        Servidor servidor = new Servidor(loja, porta);
        servidor.start();
        Runtime.getRuntime().addShutdownHook(new Thread(servidor::parar));
        System.out.println("Estoque API ouvindo na porta " + porta + " dados=" + caminho);
        Object trava = new Object();
        synchronized (trava) {
            trava.wait();
        }
    }
}
